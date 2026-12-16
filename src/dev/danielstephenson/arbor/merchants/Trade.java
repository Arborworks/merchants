package dev.danielstephenson.arbor.merchants;

import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.economy.api.EconomyApi;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Buying from and selling to a merchant. Every trade goes through the economy's {@code buy} or {@code sell}, with ALL item moves inside
 * the callback it runs together with the coin change; this class never touches a purse. Everything is checked twice: before the call (to
 * give a good message) and again inside the callback (the request may be seconds old).
 *
 * <p>Order, chosen so that a kill never creates goods or coins:
 * <ul>
 *   <li>buy: the stock counter goes down and is SAVED first; then {@code economy.buy}: coins are taken and the callback gives the goods
 *       (only if the whole quantity fits without dropping any). Refused or thrown: the counter is put back. A kill before the call or
 *       between the save and the economy's commit loses a little stock at worst.</li>
 *   <li>sell: the "bought since restock" counter goes up and is SAVED first (stock is never raised); then {@code economy.sell}: the callback
 *       takes the items (undoing a short take into the space it freed), the coins are added. Refused or thrown: the counter is put back.</li>
 * </ul>
 */
final class Trade {
    /** The player: where they stand and their inventory (plain vanilla items only, never an Arbor virtual item). */
    interface Customer {
        /** The player stands within reach of the merchant. */
        boolean near(Merchant m);

        /** How many plain items of the id are held. */
        int count(String item);

        /** Removes up to {@code n} plain items; returns how many were removed. */
        int take(String item, int n);

        /** Gives {@code n} items. Callers have checked {@link #fits}; throws IllegalArgumentException for an unknown id. */
        void give(String item, int n);

        /** Whether {@code n} items fit without anything dropping on the ground (conservative, see {@link Stacks}). */
        boolean fits(String item, int n);
    }

    /** The world around a trade. */
    interface Scene {
        /** The merchant's villager is in the world. */
        boolean present(Merchant m);
    }

    record Outcome(boolean ok, String message) {
        static Outcome no(String m) {
            return new Outcome(false, m);
        }

        static Outcome yes(String m) {
            return new Outcome(true, m);
        }
    }

    private final Catalog catalog;
    private final EconomyApi wallet;
    private final Scene scene;
    private final Consumer<String> log;
    private final int maxQuantity;
    private final int sellCap;

    Trade(Catalog catalog, EconomyApi wallet, Scene scene, Consumer<String> log, int maxQuantity, int sellCap) {
        this.catalog = catalog;
        this.wallet = wallet;
        this.scene = scene;
        this.log = log;
        this.maxQuantity = maxQuantity;
        this.sellCap = sellCap;
    }

    private static String coins(long n) {
        return String.format(java.util.Locale.ROOT, "%,d", n) + (n == 1 ? " coin" : " coins");
    }

    /** Null if the merchant, villager, distance, quantity and item are all fine. */
    private Outcome pre(Customer who, Merchant m, int qty, String item) {
        if (qty < 1 || qty > maxQuantity) {
            return Outcome.no("The quantity is 1 to " + maxQuantity + ".");
        }
        if (m == null || catalog.byId(m.id).orElse(null) != m || m.damaged || m.deleting) {
            return Outcome.no("That merchant is gone.");
        }
        if (!scene.present(m)) {
            return Outcome.no(m.name + " is not here right now.");
        }
        if (!who.near(m)) {
            return Outcome.no("You are too far from " + m.name + ".");
        }
        if (PlainItems.normalize(item).filter(item::equals).isEmpty()) {
            return Outcome.no("Only plain vanilla items can be traded.");
        }
        return null;
    }

    private static String why(EconomyApi.Outcome o) {
        return switch (o.result()) {
            case NO_PURSE -> "You have no coinpurse yet.";
            case UNREADABLE -> "Your coinpurse record could not be read, so nothing was changed. Ask an admin.";
            case WRITE_FAILED -> "The coinpurse could not be saved. Check your coins and items before trying again.";
            case INSUFFICIENT -> "You do not have enough coins.";
            case OVER_CAP -> "Your coinpurse cannot hold that many coins.";
            case INVALID_AMOUNT, SELF, PAYEE_UNAVAILABLE -> "That amount is not valid.";
            case REFUSED -> "The trade could not be completed, so nothing was changed.";
            case OK -> "";
        };
    }

    /** A player buys {@code qty} of {@code item} at {@code expectedPrice} each. */
    Outcome buy(Player p, Customer who, Merchant m, String item, int qty, long expectedPrice) {
        Outcome bad = pre(who, m, qty, item);
        if (bad != null) {
            return bad;
        }
        Optional<Entry> found = m.entry(item);
        if (found.isEmpty() || found.get().buy() == 0) {
            return Outcome.no(m.name + " does not sell " + PlainItems.shortName(item) + ".");
        }
        Entry e = found.get();
        if (e.buy() != expectedPrice) {
            return Outcome.no("The price changed: " + PlainItems.shortName(item) + " now costs " + coins(e.buy()) + " each. Nothing was bought.");
        }
        if (qty > e.available()) {
            return Outcome.no(m.name + " has only " + e.available() + " " + PlainItems.shortName(item) + " in stock.");
        }
        long total;
        try {
            total = Math.multiplyExact(e.buy(), (long) qty);
        } catch (ArithmeticException ex) {
            return Outcome.no("That is too much to buy at once.");
        }
        EconomyApi.Outcome bal = wallet.balance(p);
        if (!bal.ok()) {
            return Outcome.no(why(bal));
        }
        if (bal.coins() < total) {
            return Outcome.no("That costs " + coins(total) + " and you have " + coins(bal.coins()) + ".");
        }
        if (!who.fits(item, qty)) {
            return Outcome.no("There is not room in your inventory for " + qty + " " + PlainItems.shortName(item)
                    + " (nothing is ever dropped on the ground). Make room first; nothing was bought.");
        }
        Entry reserved = e.unlimited() ? e : e.withStock(e.stock() - qty);
        if (!e.unlimited() && !saveCounter(m, reserved)) {
            return Outcome.no("The shop's stock could not be saved, so nothing was bought.");
        }
        EconomyApi.Outcome done;
        try {
            done = wallet.buy(p, total, () -> {
                try {
                    Entry now = m.entries.get(item);
                    if (now == null || now.buy() != expectedPrice || catalog.byId(m.id).orElse(null) != m || m.deleting
                            || !scene.present(m) || !who.near(m) || !who.fits(item, qty)) {
                        return false;
                    }
                    who.give(item, qty);               // throws before anything is given for an unknown id
                    return true;
                } catch (Throwable ex) {               // a throw is a refusal; nothing was given when give itself threw
                    log.accept("could not give " + qty + " " + item + " (" + ex + ")");
                    return false;
                }
            });
        } catch (RuntimeException ex) {
            log.accept("economy.buy threw: " + ex);
            done = new EconomyApi.Outcome(EconomyApi.Result.WRITE_FAILED, -1);   // unknown what happened: keep the counter
        }
        if (!done.ok()) {
            keepOrRestore(m, e, done);
            return Outcome.no(why(done));
        }
        log.accept(p.uuid() + " bought " + qty + " " + item + " from " + m.name + " for " + total + " (coins now " + done.coins() + ")");
        return Outcome.yes("Bought " + qty + " " + PlainItems.shortName(item) + " for " + coins(total) + ". You have " + coins(done.coins()) + " left.");
    }

    /** A player sells {@code qty} of {@code item} at {@code expectedPrice} each. */
    Outcome sell(Player p, Customer who, Merchant m, String item, int qty, long expectedPrice) {
        Outcome bad = pre(who, m, qty, item);
        if (bad != null) {
            return bad;
        }
        Optional<Entry> found = m.entry(item);
        if (found.isEmpty() || found.get().sell() == 0) {
            return Outcome.no(m.name + " does not buy " + PlainItems.shortName(item) + ".");
        }
        Entry e = found.get();
        String denied = PlainItems.buyable(item);
        if (denied != null) {
            return Outcome.no(m.name + " cannot buy that: " + denied + ".");
        }
        if (e.sell() != expectedPrice) {
            return Outcome.no("The price changed: " + PlainItems.shortName(item) + " now pays " + coins(e.sell()) + " each. Nothing was sold.");
        }
        if (qty > e.room(sellCap)) {
            return Outcome.no(m.name + " will take only " + e.room(sellCap) + " more " + PlainItems.shortName(item)
                    + " until its next restock.");
        }
        int held = who.count(item);
        if (held < qty) {
            return Outcome.no("You hold only " + held + " plain " + PlainItems.shortName(item)
                    + " (items with a custom name or other data, and Arbor items, do not count).");
        }
        long total;
        try {
            total = Math.multiplyExact(e.sell(), (long) qty);
        } catch (ArithmeticException ex) {
            return Outcome.no("That is too much to sell at once.");
        }
        EconomyApi.Outcome bal = wallet.balance(p);
        if (!bal.ok()) {
            return Outcome.no(why(bal));
        }
        Entry reserved = e.withBought(e.bought() + qty);
        if (!saveCounter(m, reserved)) {
            return Outcome.no("The shop's counter could not be saved, so nothing was sold.");
        }
        EconomyApi.Outcome done;
        try {
            done = wallet.sell(p, total, () -> {
                int[] before = {-1};
                try {
                    Entry now = m.entries.get(item);
                    if (now == null || now.sell() != expectedPrice || catalog.byId(m.id).orElse(null) != m || m.deleting
                            || !scene.present(m) || !who.near(m) || who.count(item) < qty) {
                        return false;
                    }
                    before[0] = who.count(item);
                    int taken = who.take(item, qty);
                    if (taken != qty) {
                        giveBack(who, item, taken);
                        return false;
                    }
                    return true;
                } catch (Throwable ex) {               // a throw is a refusal: what was already taken must go back
                    log.accept("sale of " + qty + " " + item + " failed (" + ex + ")");
                    giveBack(who, item, goneSince(who, item, before[0]));
                    return false;
                }
            });
        } catch (RuntimeException ex) {
            log.accept("economy.sell threw: " + ex);
            done = new EconomyApi.Outcome(EconomyApi.Result.WRITE_FAILED, -1);   // unknown what happened: keep the counter
        }
        if (!done.ok()) {
            keepOrRestore(m, e, done);
            return Outcome.no(why(done));
        }
        log.accept(p.uuid() + " sold " + qty + " " + item + " to " + m.name + " for " + total + " (coins now " + done.coins() + ")");
        return Outcome.yes("Sold " + qty + " " + PlainItems.shortName(item) + " for " + coins(total) + ". You have " + coins(done.coins()) + ".");
    }

    private boolean saveCounter(Merchant m, Entry e) {
        try {
            return catalog.saveStock(m, e) == null;
        } catch (RuntimeException ex) {
            log.accept("counter of " + m.name + " not saved: " + ex.getMessage());
            return false;
        }
    }

    /**
     * A clear refusal puts the counters back. After WRITE_FAILED (the economy could not say whether the coins moved) or an exception from
     * the economy itself, the counter stays as saved: a lower stock or a used-up sell cap costs the shop a little until the next restock,
     * while a put-back could raise the stock above what the player really got.
     */
    private void keepOrRestore(Merchant m, Entry old, EconomyApi.Outcome done) {
        if (done.result() == EconomyApi.Result.WRITE_FAILED) {
            log.accept("the economy could not confirm the trade; the counters of " + old.item() + " at " + m.name + " are left as saved");
            return;
        }
        restore(m, old);
    }

    /** Puts the counters of the entry back to what they were (only those the trade changed: it changes one counter). */
    private void restore(Merchant m, Entry old) {
        Entry now = m.entries.get(old.item());
        if (now == null) {
            return;
        }
        Entry back = now.withStock(old.stock()).withBought(old.bought());
        if (!saveCounter(m, back)) {
            log.accept("could not put the counters of " + old.item() + " at " + m.name + " back (stock " + old.stock() + ", bought " + old.bought() + ")");
        }
    }

    /** How many plain items of the id left the inventory since {@code before} was counted (0 when that is unknown). */
    private int goneSince(Customer who, String item, int before) {
        try {
            return before < 0 ? 0 : Math.max(0, before - who.count(item));
        } catch (RuntimeException ex) {
            log.accept("could not count what a failed sale took of " + item + ": " + ex);
            return 0;
        }
    }

    /** Gives items back only into the space the sale itself freed (so nothing can drop). */
    private void giveBack(Customer who, String item, int n) {
        if (n < 1) {
            return;
        }
        try {
            if (who.fits(item, n)) {
                who.give(item, n);
            } else {
                log.accept("no room to put back " + n + " " + item + " after a short take; not given (nothing is dropped)");
            }
        } catch (RuntimeException ex) {
            log.accept("could not give back " + n + " " + item + ": " + ex.getMessage());
        }
    }
}
