package dev.danielstephenson.arbor.merchants;

import dev.danielstephenson.arbor.api.ItemView;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.economy.api.EconomyApi;
import dev.danielstephenson.arbor.fakes.Fakes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * A small world for the trade tests: one player with a 36-slot inventory (live in memory, and the copy the game last saved), a coin
 * purse file, and an economy that follows the contract of the crash-safe ledger: the coins and the callback's item moves are saved together
 * ({@code flush}); a kill before that save puts the purse back to the player's save. {@link #killAt} makes the process "die" at a step.
 */
final class SimGame {
    /** The process died here. An Error, so nothing in the code under test can catch it. */
    static final class Kill extends Error {
        private static final long serialVersionUID = 1L;
    }

    static final class Slot {
        String item;
        int count;
        boolean plain = true;

        Slot copy() {
            Slot s = new Slot();
            s.item = item;
            s.count = count;
            s.plain = plain;
            return s;
        }
    }

    final UUID id = UUID.randomUUID();
    final Player player = Fakes.proxy(Player.class, Map.of("uuid", a -> id, "name", a -> "Bob"));
    List<Slot> live = empty();
    List<Slot> file = empty();
    long purseFile = 100;       // the purse file: written at once
    long receipt = 100;         // what the player's own save says the purse holds
    int dropped;                // items that hit the ground (must stay 0)
    boolean near = true;
    boolean present = true;
    boolean ledger = true;      // false: the plain purse (no player save with it)
    boolean flushWorks = true;
    int killAt;                 // 1 after the coins are written, 2 after the items moved, 3 after the save
    EconomyApi.Result forced;   // when set, buy/sell answer this without doing anything
    boolean unreadable;
    int leaks;                  // refusals after which the callback had NOT put the items back by itself (must stay 0)
    int takeThrowsAfter = -1;   // when 0 or more: take() removes this many items, then throws
    boolean economyThrows;      // buy/sell throw instead of answering
    boolean callbackThrowsError;   // the callback itself is made to throw an Error (a mod built against another API version)

    static List<Slot> empty() {
        List<Slot> l = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            l.add(new Slot());
        }
        return l;
    }

    static int real(String item) {
        return switch (item) {
            case "minecraft:ender_pearl", "minecraft:egg" -> 16;
            case "minecraft:bucket" -> 1;
            default -> 64;
        };
    }

    void fill(int slot, String item, int count) {
        live.get(slot).item = item;
        live.get(slot).count = count;
    }

    int goods(String item) {
        int n = 0;
        for (Slot s : live) {
            if (item.equals(s.item)) {
                n += s.count;
            }
        }
        return n;
    }

    static int count(List<Slot> l, String item) {
        int n = 0;
        for (Slot s : l) {
            if (item.equals(s.item)) {
                n += s.count;
            }
        }
        return n;
    }

    /** The game saves the player. */
    void save() {
        file = copy(live);
        receipt = purseFile;
    }

    /** The process died; restart: memory is rebuilt from disk, the ledger lets the player's save decide the purse. */
    void restart() {
        live = copy(file);
        if (ledger) {
            purseFile = receipt;
        }
    }

    static List<Slot> copy(List<Slot> l) {
        List<Slot> out = new ArrayList<>();
        for (Slot s : l) {
            out.add(s.copy());
        }
        return out;
    }

    private void kill(int step) {
        if (killAt == step) {
            throw new Kill();
        }
    }

    final EconomyApi economy = new EconomyApi() {
        @Override public Outcome balance(Player p) {
            return unreadable ? new Outcome(Result.UNREADABLE, -1) : new Outcome(Result.OK, purseFile);
        }

        private Outcome run(long price, BooleanSupplier cb, boolean buying) {
            if (economyThrows) {
                throw new IllegalStateException("injected economy failure");
            }
            if (forced != null) {
                return new Outcome(forced, purseFile);
            }
            if (unreadable) {
                return new Outcome(Result.UNREADABLE, -1);
            }
            if (price < 1) {
                return new Outcome(Result.INVALID_AMOUNT, -1);
            }
            if (buying && purseFile < price) {
                return new Outcome(Result.INSUFFICIENT, purseFile);
            }
            if (!buying && price > Long.MAX_VALUE - purseFile) {
                return new Outcome(Result.OVER_CAP, purseFile);
            }
            long before = purseFile;
            List<Slot> liveBefore = copy(live);
            purseFile = buying ? before - price : before + price;
            kill(1);
            boolean ok;
            try {
                ok = cb.getAsBoolean();
            } catch (Throwable e) {     // like the real economy: any throw is a refusal
                ok = false;
            }
            if (!ok) {
                purseFile = before;
                for (String item : new String[] {"minecraft:bread", "minecraft:cobblestone"}) {
                    if (count(live, item) != count(liveBefore, item)) {
                        leaks++;        // the callback did not undo its own partial work
                    }
                }
                live = liveBefore;
                return new Outcome(Result.REFUSED, before);
            }
            kill(2);
            if (ledger && flushWorks) {
                save();
            }
            kill(3);
            return new Outcome(Result.OK, purseFile);
        }

        @Override public Outcome buy(Player p, long price, BooleanSupplier giveItems) {
            return run(price, giveItems, true);
        }

        @Override public Outcome sell(Player p, long price, BooleanSupplier takeItems) {
            return run(price, takeItems, false);
        }

        @Override public Outcome transfer(Player from, UUID to, long amount) {
            return new Outcome(Result.NO_PURSE, -1);
        }
    };

    final Trade.Customer customer = new Trade.Customer() {
        @Override public boolean near(Merchant m) { return near; }

        @Override public int count(String item) {
            int n = 0;
            for (Slot s : live) {
                if (item.equals(s.item) && s.plain) {
                    n += s.count;
                }
            }
            return n;
        }

        @Override public int take(String item, int n) {
            if (takeThrowsAfter >= 0) {
                int t = takeThrowsAfter;
                for (Slot s : live) {
                    if (t > 0 && item.equals(s.item)) {
                        int d = Math.min(t, s.count);
                        s.count -= d;
                        t -= d;
                        if (s.count == 0) {
                            s.item = null;
                        }
                    }
                }
                throw new IllegalStateException("injected take failure");
            }
            int left = n;
            for (Slot s : live) {
                if (left > 0 && item.equals(s.item) && s.plain) {
                    int t = Math.min(left, s.count);
                    s.count -= t;
                    left -= t;
                    if (s.count == 0) {
                        s.item = null;
                    }
                }
            }
            return n - left;
        }

        @Override public void give(String item, int n) {
            if (callbackThrowsError) {
                throw new NoSuchMethodError("injected");
            }
            if (item.equals("minecraft:nonexistent")) {
                throw new IllegalArgumentException("unknown item");
            }
            int left = n;
            int max = real(item);
            for (Slot s : live) {
                if (left > 0 && item.equals(s.item) && s.plain && s.count < max) {
                    int t = Math.min(left, max - s.count);
                    s.count += t;
                    left -= t;
                }
            }
            for (Slot s : live) {
                if (left > 0 && s.item == null) {
                    int t = Math.min(left, max);
                    s.item = item;
                    s.count = t;
                    s.plain = true;
                    left -= t;
                }
            }
            dropped += left;
        }

        @Override public boolean fits(String item, int n) {
            List<ItemView> views = new ArrayList<>();
            for (int i = 0; i < live.size(); i++) {
                Slot s = live.get(i);
                if (s.item != null) {
                    views.add(new ItemView(s.item, s.count, s.plain ? Optional.empty() : Optional.of("x:y"), i));
                }
            }
            return Stacks.fits(views, item, n);
        }
    };

    // the merchant side
    final Fakes.Mem mem = new Fakes.Mem();
    Catalog catalog = new Catalog(mem, s -> { });
    Merchant shop;
    Trade trade;
    final List<String> logs = new ArrayList<>();

    SimGame(Entry entry, int sellCap) {
        shop = catalog.create("Baker", CatalogTest.SPOT).value();
        catalog.putEntry(shop, entry);
        trade = new Trade(catalog, economy, m -> present, logs::add, 64, sellCap);
    }

    /** What a restart sees of the merchant: the catalog read from disk again. */
    Entry onDisk(String item) {
        return new Catalog(mem, s -> { }).byName("baker").orElseThrow().entries.get(item);
    }
}
