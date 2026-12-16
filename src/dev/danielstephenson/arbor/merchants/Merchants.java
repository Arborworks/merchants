package dev.danielstephenson.arbor.merchants;

import dev.danielstephenson.arbor.api.ArborMod;
import dev.danielstephenson.arbor.api.ArgType;
import dev.danielstephenson.arbor.api.CommandBuilder;
import dev.danielstephenson.arbor.api.CommandSender;
import dev.danielstephenson.arbor.api.DialogAnswer;
import dev.danielstephenson.arbor.api.DialogSpec;
import dev.danielstephenson.arbor.api.EntityHandle;
import dev.danielstephenson.arbor.api.Hand;
import dev.danielstephenson.arbor.api.ItemView;
import dev.danielstephenson.arbor.api.Location;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.api.Text;
import dev.danielstephenson.arbor.economy.api.EconomyApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Merchants: villagers that buy and sell plain items for the coins of the economy mod (a port of the DPC plugin
 * Merchants). Operators manage them with {@code /merchants}; players right-click one, or use the commands, to trade.
 * See the README for the design and its limits.
 */
public final class Merchants implements ArborMod {
    static final String MARKER = "merchant";

    private ModContext ctx;
    private ModLogger log;
    private Catalog catalog;
    private Reconciler reconciler;
    private Trade trade;
    private EconomyApi wallet;
    private double range;
    private int maxQuantity;
    private int sellCap;

    @Override
    public String id() {
        return "merchants";
    }

    @Override
    public void onLoad(ModContext context) {
        ctx = context;
        log = context.logger();
        Optional<EconomyApi> eco = context.services().lookup(EconomyApi.class);
        if (eco.isEmpty()) {
            log.info("the economy mod provides no EconomyApi; merchants stays off (depends=economy needs an economy build that offers EconomyApi)");
            return;
        }
        wallet = eco.get();
        range = Math.max(2, context.config().getInt("interact-range", 6));
        maxQuantity = Math.max(2, Math.min(2304, context.config().getInt("max-quantity", 64)));
        sellCap = Math.max(1, Math.min(1_000_000, context.config().getInt("sell-cap", 256)));
        catalog = new Catalog(context.serverData(), log::info);
        reconciler = new Reconciler(catalog, new GameWorld(), log::info);
        trade = new Trade(catalog, wallet, m -> m.entity != null && alive(m.entity), log::info, maxQuantity, sellCap);

        context.events().onBeforeEntityInteract(e -> {
            Optional<Merchant> m = catalog.byEntity(e.target().uuid());
            if (m.isEmpty()) {
                return;
            }
            e.cancel();                                   // never the vanilla trading screen; fires once per hand
            if (e.handType() == Hand.MAIN_HAND && !m.get().damaged && !m.get().deleting) {
                shop(e.player(), m.get(), "");
            }
        });
        context.events().onEntityLoad(h -> {
            if (!h.typeId().equals("minecraft:villager")) {
                return;
            }
            Optional<String> mark = ctx.entityData(h.uuid()).get(MARKER);
            if (mark.isEmpty()) {
                return;
            }
            UUID id = h.uuid();
            ctx.scheduler().runLater(1, () -> {
                try {
                    reconciler.loaded(id, Integer.parseInt(mark.get().trim()));
                } catch (NumberFormatException e) {
                    log.info("villager " + id + " has an unreadable merchant marker '" + mark.get() + "'; left alone");
                }
            });
        });
        context.scheduler().runEvery(200, reconciler::pass);
        context.scheduler().runEvery(1200, this::restockAll);
        context.scheduler().runLater(100, this::restockAll);
        registerCommands(context);
        log.info("loaded: /merchants (" + catalog.list().size() + " merchant(s), game " + context.gameVersion() + ")");
    }

    // ---- the game side ----

    private boolean alive(UUID villager) {
        return ctx.server().entity(villager).filter(EntityHandle::alive).isPresent();
    }

    private static Location where(Merchant.Spot s) {
        return new Location(s.dimension(), s.x(), s.y(), s.z(), s.yaw(), 0);
    }

    private final class GameWorld implements Reconciler.World {
        @Override
        public boolean alive(UUID villager) {
            return Merchants.this.alive(villager);
        }

        @Override
        public boolean surroundingsLoaded(Merchant.Spot s) {
            try {
                for (int dx = -16; dx <= 16; dx += 16) {
                    for (int dz = -16; dz <= 16; dz += 16) {
                        if (!ctx.server().isLoaded(new Location(s.dimension(), s.x() + dx, s.y(), s.z() + dz, 0, 0))) {
                            return false;
                        }
                    }
                }
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }

        @Override
        public Optional<UUID> spawn(Merchant m) {
            Optional<EntityHandle> h = ctx.server().spawn("minecraft:villager", where(m.spot));
            if (h.isEmpty()) {
                return Optional.empty();
            }
            UUID id = h.get().uuid();
            try {
                ctx.entityData(id).set(MARKER, Integer.toString(m.id));
                configure(h.get(), m);
            } catch (RuntimeException e) {
                log.info("could not set up the villager of " + m.name + ": " + e.getMessage());
                h.get().remove();
                return Optional.empty();
            }
            return Optional.of(id);
        }

        @Override
        public void remove(UUID villager) {
            ctx.server().entity(villager).ifPresent(h -> {
                try {
                    h.setInvulnerable(false);
                    h.setAiEnabled(true);
                } catch (RuntimeException e) {
                    log.info("could not undo the flags of " + villager + ": " + e.getMessage());
                }
                h.remove();
            });
        }

        @Override
        public void tidy(Merchant m, UUID villager) {
            ctx.server().entity(villager).ifPresent(h -> {
                try {
                    configure(h, m);
                } catch (RuntimeException e) {
                    log.info("could not tidy the villager of " + m.name + ": " + e.getMessage());
                }
            });
        }
    }

    /** Idempotent: writes only what differs. */
    private void configure(EntityHandle h, Merchant m) {
        String shown = Names.display(m.name);
        if (!h.customName().filter(shown::equals).isPresent()) {
            h.setCustomName(shown);
        }
        if (!h.customNameVisible()) {
            h.setCustomNameVisible(true);
        }
        if (h.aiEnabled()) {
            h.setAiEnabled(false);
        }
        if (!h.invulnerable()) {
            h.setInvulnerable(true);
        }
        if (!h.persistent()) {
            h.setPersistent(true);
        }
        Location at = h.location();
        Merchant.Spot s = m.spot;
        double dx = at.x() - s.x();
        double dy = at.y() - s.y();
        double dz = at.z() - s.z();
        if (!at.dimension().equals(s.dimension()) || dx * dx + dy * dy + dz * dz > 2.25) {
            h.teleport(where(s));
        }
    }

    // ---- the customer ----

    private final class Customer implements Trade.Customer {
        private final Player p;

        Customer(Player p) {
            this.p = p;
        }

        @Override
        public boolean near(Merchant m) {
            Optional<EntityHandle> h = m.entity == null ? Optional.empty() : ctx.server().entity(m.entity);
            if (h.isEmpty()) {
                return false;
            }
            Location a = p.location();
            Location b = h.get().location();
            if (!a.dimension().equals(b.dimension())) {
                return false;
            }
            double dx = a.x() - b.x();
            double dy = a.y() - b.y();
            double dz = a.z() - b.z();
            return dx * dx + dy * dy + dz * dz <= range * range;
        }

        private boolean plain(ItemView v, String item) {
            return !v.isEmpty() && v.id().equals(item) && v.arborId().isEmpty();
        }

        @Override
        public int count(String item) {
            int n = 0;
            for (ItemView v : p.inventory()) {
                if (plain(v, item)) {
                    n += v.count();
                }
            }
            return n;
        }

        @Override
        public int take(String item, int n) {
            int left = n;
            for (ItemView v : p.inventory()) {
                if (left > 0 && plain(v, item)) {
                    left -= p.shrinkSlot(v.slot(), Math.min(left, v.count()));
                }
            }
            return n - left;
        }

        @Override
        public void give(String item, int n) {
            p.give(item, n);
        }

        @Override
        public boolean fits(String item, int n) {
            return Stacks.fits(p.inventory(), item, n);
        }
    }

    // ---- restock ----

    private void restockAll() {
        long now = System.currentTimeMillis();
        for (Merchant m : catalog.list()) {
            if (m.damaged) {
                continue;
            }
            for (Entry e : new ArrayList<>(m.entries.values())) {
                Entry r = e.restocked(now);
                if (!r.equals(e)) {
                    try {
                        catalog.saveStock(m, r);
                    } catch (RuntimeException ex) {
                        log.info("restock of " + e.item() + " at " + m.name + " not saved: " + ex.getMessage());
                    }
                }
            }
        }
    }

    // ---- commands ----

    private interface Body {
        void run(CommandSender s, Merchant m);
    }

    private void registerCommands(ModContext c) {
        c.commands().command("merchants")
                .literal("create", b -> b.permission("merchants.create", 2).argument("name", ArgType.WORD)
                        .executes(s -> withPlayer(s, p -> create(s, p, s.args().string("name")))))
                .literal("list", b -> b.permission("merchants.list", 2).executes(this::list))
                .literal("rename", b -> b.permission("merchants.rename", 2).argument("name", ArgType.WORD).suggests(this::names)
                        .argument("new", ArgType.WORD).executes(s -> withMerchant(s, (x, m) -> rename(x, m, x.args().string("new")))))
                .literal("move", b -> b.permission("merchants.move", 2).argument("name", ArgType.WORD).suggests(this::names)
                        .executes(s -> withPlayer(s, p -> withMerchant(s, (x, m) -> move(x, p, m)))))
                .literal("delete", b -> b.permission("merchants.delete", 2).argument("name", ArgType.WORD).suggests(this::names)
                        .executes(s -> withMerchant(s, this::delete)))
                .literal("clear", b -> b.permission("merchants.delete", 2).optionalArgument("confirm", ArgType.WORD)
                        .executes(this::clear))
                .literal("set", b -> b.permission("merchants.edit", 2).argument("name", ArgType.WORD).suggests(this::names)
                        .argument("item", ArgType.WORD).argument("buy", ArgType.INTEGER).argument("sell", ArgType.INTEGER)
                        .argument("limit", ArgType.INTEGER).argument("minutes", ArgType.INTEGER)
                        .executes(s -> withMerchant(s, (x, m) -> set(x, m, x.args().string("item"), x.args().integer("buy"),
                                x.args().integer("sell"), x.args().integer("limit"), x.args().integer("minutes")))))
                .literal("unset", b -> b.permission("merchants.edit", 2).argument("name", ArgType.WORD).suggests(this::names)
                        .argument("item", ArgType.WORD).executes(s -> withMerchant(s, (x, m) -> unset(x, m, x.args().string("item")))))
                .literal("restock", b -> b.permission("merchants.edit", 2).argument("name", ArgType.WORD).suggests(this::names)
                        .executes(s -> withMerchant(s, this::restockNow)))
                .literal("edit", b -> b.permission("merchants.edit", 2).argument("name", ArgType.WORD).suggests(this::names)
                        .executes(s -> withPlayer(s, p -> withMerchant(s, (x, m) -> editDialog(p, m, "")))))
                .literal("stock", b -> b.argument("name", ArgType.WORD).suggests(this::names)
                        .executes(s -> withMerchant(s, this::stock)))
                .literal("shop", b -> b.argument("name", ArgType.WORD).suggests(this::names)
                        .executes(s -> withPlayer(s, p -> withMerchant(s, (x, m) -> shop(p, m, "")))))
                .literal("buy", b -> b.argument("name", ArgType.WORD).suggests(this::names).argument("item", ArgType.WORD)
                        .argument("quantity", ArgType.INTEGER).executes(s -> withPlayer(s, p -> withMerchant(s,
                                (x, m) -> command(p, m, true, x.args().string("item"), x.args().integer("quantity"))))))
                .literal("sell", b -> b.argument("name", ArgType.WORD).suggests(this::names).argument("item", ArgType.WORD)
                        .argument("quantity", ArgType.INTEGER).executes(s -> withPlayer(s, p -> withMerchant(s,
                                (x, m) -> command(p, m, false, x.args().string("item"), x.args().integer("quantity"))))))
                .executes(this::help);
    }

    private List<String> names(CommandSender s, String partial) {
        String q = partial == null ? "" : partial.toLowerCase(java.util.Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Merchant m : catalog.sortedByName()) {
            if (!m.damaged && m.name.toLowerCase(java.util.Locale.ROOT).startsWith(q)) {
                out.add(m.name);
            }
        }
        return out;
    }

    private void say(CommandSender s, String message) {
        s.reply(message);
        log.info("reply to " + s.name() + ": " + message);
    }

    private void withPlayer(CommandSender s, Consumer<Player> then) {
        Optional<Player> p = s.player();
        if (p.isEmpty()) {
            say(s, "Only a player can use this command.");
            return;
        }
        then.accept(p.get());
    }

    private void withMerchant(CommandSender s, Body then) {
        String name = s.args().string("name");
        Optional<Merchant> m = catalog.byName(name);
        if (m.isEmpty()) {
            say(s, "No merchant is named '" + Names.clean(name, 24) + "'. /merchants list shows them.");
            return;
        }
        if (m.get().damaged) {
            say(s, "That merchant's data cannot be read; it is kept as it is. Ask an admin.");
            return;
        }
        then.run(s, m.get());
    }

    private void help(CommandSender s) {
        say(s, "/merchants shop <name> - open a merchant's shop (stand next to it; right-click works too)");
        say(s, "/merchants stock <name> - list what it sells and buys");
        say(s, "/merchants buy|sell <name> <item> <quantity> - trade by command");
        if (s.hasPermission(2)) {
            say(s, "/merchants create|rename|move|delete|list|set|unset|restock|edit|clear (operators)");
        }
    }

    private static String coin(long n) {
        return n + (n == 1 ? " coin" : " coins");
    }

    private void create(CommandSender s, Player p, String name) {
        Location l = p.location();
        Catalog.Result<Merchant> r = reconciler.create(name, new Merchant.Spot(l.dimension(), l.x(), l.y(), l.z(), l.yaw()));
        say(s, r.ok() ? "Merchant " + r.value().name + " placed where you stand. Add goods with /merchants edit " + r.value().name
                : "Could not create it: " + r.why() + ".");
    }

    private void list(CommandSender s) {
        List<Merchant> all = catalog.sortedByName();
        if (all.isEmpty()) {
            say(s, "There are no merchants.");
            return;
        }
        for (Merchant m : all) {
            String state = m.damaged ? "UNREADABLE, kept as is" : m.deleting ? "being deleted" : m.entity == null ? "no villager"
                    : alive(m.entity) ? "here" : "villager not loaded";
            say(s, m.name + ": " + m.spot.dimension() + " " + Math.round(m.spot.x()) + " " + Math.round(m.spot.y()) + " "
                    + Math.round(m.spot.z()) + ", " + m.entries.size() + " item(s), " + state);
        }
    }

    private void rename(CommandSender s, Merchant m, String newName) {
        String old = m.name;
        String why = catalog.rename(m, newName);
        if (why != null) {
            say(s, "Could not rename: " + why + ".");
            return;
        }
        if (m.entity != null) {
            ctx.server().entity(m.entity).ifPresent(h -> configure(h, m));
        }
        say(s, "Renamed " + old + " to " + newName + ".");
    }

    private void move(CommandSender s, Player p, Merchant m) {
        Location l = p.location();
        Merchant.Spot old = m.spot;
        m.spot = new Merchant.Spot(l.dimension(), l.x(), l.y(), l.z(), l.yaw());
        String why;
        try {
            why = catalog.save(m);
        } catch (RuntimeException e) {
            why = e.getMessage();
        }
        if (why != null) {
            m.spot = old;
            say(s, "Could not move it: " + why + ".");
            return;
        }
        boolean here = m.entity != null && alive(m.entity);
        if (here) {
            ctx.server().entity(m.entity).ifPresent(h -> configure(h, m));
        }
        say(s, here ? m.name + " moved to where you stand."
                : m.name + " will move to where you stand when its villager is next loaded.");
    }

    private void delete(CommandSender s, Merchant m) {
        switch (reconciler.delete(m)) {
            case DONE -> say(s, "Deleted " + m.name + " and its villager.");
            case PENDING -> say(s, m.name + " is marked as deleted; its villager is in an unloaded area and goes when that loads."
                    + " Go there to finish it before removing the mod.");
            default -> say(s, "Could not delete " + m.name + "; nothing was changed.");
        }
    }

    private void clear(CommandSender s) {
        if (!s.args().has("confirm") || !s.args().string("confirm").equals("confirm")) {
            say(s, "This deletes EVERY merchant and its villager. Run /merchants clear confirm to do it.");
            return;
        }
        int done = 0;
        int pending = 0;
        int refused = 0;
        for (Merchant m : catalog.list()) {
            switch (reconciler.delete(m)) {
                case DONE -> done++;
                case PENDING -> pending++;
                default -> refused++;
            }
        }
        say(s, "Deleted " + done + " merchant(s)." + (pending > 0 ? " " + pending + " villager(s) are in unloaded areas and are removed"
                + " when those load: visit them, or keep the mod until /merchants list is empty." : "")
                + (refused > 0 ? " " + refused + " could not be deleted (unreadable data, kept as it is)." : ""));
    }

    private void set(CommandSender s, Merchant m, String itemText, long buy, long sell, int limit, int minutes) {
        Optional<String> item = PlainItems.normalize(itemText);
        if (item.isEmpty()) {
            say(s, "'" + Names.clean(itemText, 30) + "' is not a plain vanilla item name (like bread or oak_log).");
            return;
        }
        say(s, putEntry(m, item.get(), buy, sell, limit, minutes));
    }

    /** Adds or changes a stock line; returns the sentence to show. */
    private String putEntry(Merchant m, String item, long buy, long sell, int limit, int minutes) {
        Optional<Entry> old = m.entry(item);
        int stock = limit == 0 ? 0 : old.map(o -> Math.min(o.stock(), limit)).orElse(limit);
        long last = old.map(Entry::lastRestock).orElse(System.currentTimeMillis());
        Entry e = new Entry(item, buy, sell, limit, minutes, stock, last, old.map(Entry::bought).orElse(0));
        String why;
        try {
            why = catalog.putEntry(m, e);
        } catch (RuntimeException ex) {
            why = "the data could not be saved (" + ex.getMessage() + ")";
        }
        return why != null ? "Not changed: " + why + "."
                : m.name + ": " + PlainItems.shortName(item) + " buy " + buy + ", sell " + sell + ", limit " + limit + ", restock "
                + minutes + " min.";
    }

    private void unset(CommandSender s, Merchant m, String itemText) {
        Optional<String> item = PlainItems.normalize(itemText);
        say(s, item.isPresent() && catalog.removeEntry(m, item.get()) ? "Removed " + PlainItems.shortName(item.get()) + " from " + m.name + "."
                : m.name + " has no such item.");
    }

    private void restockNow(CommandSender s, Merchant m) {
        for (Entry e : new ArrayList<>(m.entries.values())) {
            catalog.saveStock(m, new Entry(e.item(), e.buy(), e.sell(), e.limit(), e.minutes(), e.limit(), System.currentTimeMillis(), 0));
        }
        say(s, m.name + " is restocked.");
    }

    private String line(Entry e) {
        StringBuilder sb = new StringBuilder(PlainItems.shortName(e.item())).append(": ");
        sb.append(e.buy() > 0 ? "buy " + coin(e.buy()) : "not for sale");
        sb.append(", ").append(e.sell() > 0 ? "sell " + coin(e.sell()) : "not wanted");
        if (e.sell() > 0) {
            sb.append(" (takes ").append(e.room(sellCap)).append(" more)");
        }
        if (!e.unlimited()) {
            sb.append(" (stock ").append(e.stock()).append("/").append(e.limit()).append(")");
        }
        return sb.toString();
    }

    private void stock(CommandSender s, Merchant m) {
        if (m.entries.isEmpty()) {
            say(s, m.name + " has nothing to trade yet.");
            return;
        }
        say(s, m.name + " (prices are per item; 'buy' is what you pay, 'sell' is what you get):");
        for (Entry e : m.entries.values()) {
            say(s, "  " + line(e));
        }
    }

    private void command(Player p, Merchant m, boolean buy, String itemText, int qty) {
        Optional<String> item = PlainItems.normalize(itemText);
        if (item.isEmpty() || m.entry(item.get()).isEmpty()) {
            p.sendMessage(m.name + " does not trade '" + Names.clean(itemText, 30) + "'. /merchants stock " + m.name + " lists its goods.");
            return;
        }
        Entry e = m.entry(item.get()).get();
        Trade.Outcome o = buy ? trade.buy(p, new Customer(p), m, item.get(), qty, e.buy())
                : trade.sell(p, new Customer(p), m, item.get(), qty, e.sell());
        p.sendMessage(o.message());
    }

    // ---- the shop dialog (an unmodified client) ----

    private void shop(Player p, Merchant m, String status) {
        Customer who = new Customer(p);
        if (!who.near(m)) {
            p.sendMessage("Stand next to " + m.name + " to trade.");
            return;
        }
        List<Entry> snap = new ArrayList<>(m.entries.values());
        String coins;
        EconomyApi.Outcome bal = wallet.balance(p);
        coins = bal.ok() ? coin(bal.coins()) : "not available";
        DialogSpec.Builder b = DialogSpec.builder(Names.display(m.name));
        if (!status.isEmpty()) {
            b.body(status);
        }
        b.body("Your coinpurse: " + coins);
        if (snap.isEmpty()) {
            b.body("Nothing to trade yet.");
            b.button("close", "Close");
        } else {
            StringBuilder body = new StringBuilder("Prices are per item. Buy: what you pay. Sell: what you get.");
            DialogSpec.Option[] opts = new DialogSpec.Option[snap.size()];
            for (int i = 0; i < snap.size(); i++) {
                Entry e = snap.get(i);
                body.append('\n').append(line(e));
                opts[i] = new DialogSpec.Option("e" + i, PlainItems.shortName(e.item()));
            }
            b.body(body.toString());
            b.options("item", "Item", null, opts);
            b.options("action", "Action", "buy", new DialogSpec.Option("buy", "Buy from the merchant"),
                    new DialogSpec.Option("sell", "Sell to the merchant"));
            b.number("qty", "Quantity", 1, maxQuantity, 1, 1);
            b.button("go", "Trade").button("close", "Close");
        }
        int id = m.id;
        try {
            p.showDialog(b.build(), a -> answer(p, id, snap, a));
        } catch (UnsupportedOperationException e) {
            stock(new ChatSender(p), m);
        }
    }

    private void answer(Player p, int merchantId, List<Entry> snap, DialogAnswer a) {
        if (!a.button().equals("go")) {
            return;
        }
        Optional<Merchant> m = catalog.byId(merchantId);
        if (m.isEmpty() || m.get().damaged) {
            p.sendMessage("That merchant is gone.");
            return;
        }
        int idx;
        int qty;
        try {
            String id = a.text("item");
            idx = Integer.parseInt(id.substring(1));
            qty = (int) Math.round(a.number("qty"));
        } catch (RuntimeException e) {
            shop(p, m.get(), "That was not understood; nothing was traded.");
            return;
        }
        if (idx < 0 || idx >= snap.size()) {
            shop(p, m.get(), "That item is not on offer; nothing was traded.");
            return;
        }
        boolean buy = a.text("action").equals("buy");
        if (!buy && !a.text("action").equals("sell")) {
            shop(p, m.get(), "That was not understood; nothing was traded.");
            return;
        }
        Entry shown = snap.get(idx);
        Trade.Outcome o = buy ? trade.buy(p, new Customer(p), m.get(), shown.item(), qty, shown.buy())
                : trade.sell(p, new Customer(p), m.get(), shown.item(), qty, shown.sell());
        log.info(p.name() + " " + (buy ? "buy" : "sell") + " " + qty + " " + shown.item() + " at " + m.get().name + ": " + o.message());
        if (catalog.byId(merchantId).isPresent()) {
            shop(p, m.get(), o.message());
        } else {
            p.sendMessage(o.message());
        }
    }

    /** Lets the chat fallback reuse the command printer. */
    private final class ChatSender implements CommandSender {
        private final Player p;

        ChatSender(Player p) {
            this.p = p;
        }

        @Override public String name() { return p.name(); }
        @Override public void reply(String message) { p.sendMessage(message); }
        @Override public dev.danielstephenson.arbor.api.CommandArgs args() { throw new UnsupportedOperationException(); }
        @Override public Optional<Player> player() { return Optional.of(p); }
        @Override public boolean hasPermission(int level) { return p.hasPermission(level); }
        @Override public Object handle() { return p; }
    }

    // ---- the operator's edit dialog ----

    private void editDialog(Player p, Merchant m, String status) {
        DialogSpec.Builder b = DialogSpec.builder("Edit " + Names.display(m.name));
        if (!status.isEmpty()) {
            b.body(status);
        }
        StringBuilder body = new StringBuilder("Prices are per item in coins; 0 means not offered. Sell cannot be above buy.\n"
                + "Limit: stock held (0 = unlimited). Restock: minutes until the stock is full again (0 = never).");
        for (Entry e : m.entries.values()) {
            body.append('\n').append(line(e)).append(", limit ").append(e.limit()).append(", restock ").append(e.minutes()).append(" min");
        }
        b.body(body.toString());
        b.text("item", "Item (like bread)", "", 40).text("buy", "Buy price", "0", 8).text("sell", "Sell price", "0", 8)
                .text("limit", "Stock limit", "0", 8).text("minutes", "Restock minutes", "0", 8)
                .button("save", "Save item").button("remove", "Remove item").button("done", "Done");
        int id = m.id;
        p.showDialog(b.build(), a -> {
            Optional<Merchant> cur = catalog.byId(id);
            if (a.button().equals("done") || cur.isEmpty() || !p.hasPermission("merchants.edit", 2)) {
                return;
            }
            Optional<String> item = PlainItems.normalize(Names.clean(a.text("item"), 40));
            if (item.isEmpty()) {
                editDialog(p, cur.get(), "Type a plain vanilla item name, like bread or oak_log.");
                return;
            }
            if (a.button().equals("remove")) {
                editDialog(p, cur.get(), catalog.removeEntry(cur.get(), item.get()) ? "Removed." : "That item is not stocked.");
                return;
            }
            try {
                long buy = Long.parseLong(Names.clean(a.text("buy"), 8));
                long sell = Long.parseLong(Names.clean(a.text("sell"), 8));
                int limit = Integer.parseInt(Names.clean(a.text("limit"), 8));
                int minutes = Integer.parseInt(Names.clean(a.text("minutes"), 8));
                editDialog(p, cur.get(), putEntry(cur.get(), item.get(), buy, sell, limit, minutes));
            } catch (NumberFormatException e) {
                editDialog(p, cur.get(), "Prices, limit and minutes are whole numbers.");
            }
        });
    }
}
