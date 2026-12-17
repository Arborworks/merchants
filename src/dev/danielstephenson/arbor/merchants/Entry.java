package dev.danielstephenson.arbor.merchants;

import java.util.Optional;

/**
 * One line of a merchant's stock, in the PLAYER's terms: {@code buy} is what a player pays to buy one item from the
 * merchant (0: not for sale), {@code sell} is what a player receives for selling one to it (0: not wanted).
 * {@code limit} is the stock the merchant holds at most (0: unlimited, not counted). {@code minutes} is the restock
 * interval (0: never restocks by itself). {@code stock} is what the merchant holds now: players buying lower it, a restock sets it
 * back to {@code limit}. Selling NEVER raises it (a kill could then create goods); instead {@code bought} counts what the merchant
 * has bought from players since the last restock, and the server's sell cap bounds it, so selling cannot make unlimited coins.
 */
record Entry(String item, long buy, long sell, int limit, int minutes, int stock, long lastRestock, int bought) {
    /** Without the bought counter (a new line). */
    Entry(String item, long buy, long sell, int limit, int minutes, int stock, long lastRestock) {
        this(item, buy, sell, limit, minutes, stock, lastRestock, 0);
    }

    static final long MAX_PRICE = 1_000_000;
    static final int MAX_LIMIT = 100_000;
    static final int MAX_MINUTES = 525_600;

    /** Why this entry is not allowed (null if it is). */
    String problem() {
        if (PlainItems.normalize(item).filter(item::equals).isEmpty()) {
            return "only plain vanilla items can be traded";
        }
        if (buy < 0 || sell < 0 || buy > MAX_PRICE || sell > MAX_PRICE) {
            return "prices are 0 to " + MAX_PRICE + " (0 means not offered)";
        }
        if (buy == 0 && sell == 0) {
            return "set a buy price, a sell price or both";
        }
        if (buy > 0 && sell > buy) {
            return "the sell price (" + sell + ") cannot be above the buy price (" + buy
                    + "): a player could buy and sell again for free coins";
        }
        if (sell > 0) {
            String why = PlainItems.buyable(item);
            if (why != null) {
                return why;
            }
        }
        if (limit < 0 || limit > MAX_LIMIT) {
            return "the stock limit is 0 (unlimited) to " + MAX_LIMIT;
        }
        if (minutes < 0 || minutes > MAX_MINUTES) {
            return "the restock interval is 0 (never) to " + MAX_MINUTES + " minutes";
        }
        if (bought < 0 || stock < 0 || (limit > 0 && stock > limit)) {
            return "stock out of range";
        }
        return null;
    }

    boolean unlimited() {
        return limit == 0;
    }

    /** How many a player can buy right now. */
    int available() {
        return buy == 0 ? 0 : unlimited() ? Integer.MAX_VALUE : stock;
    }

    Entry withStock(int newStock) {
        return new Entry(item, buy, sell, limit, minutes, newStock, lastRestock, bought);
    }

    Entry withBought(int newBought) {
        return new Entry(item, buy, sell, limit, minutes, stock, lastRestock, newBought);
    }

    /** How many more the merchant takes from players before its next restock, under {@code cap}. */
    int room(int cap) {
        return sell == 0 ? 0 : Math.max(0, cap - bought);
    }

    /** Stock back to the limit and the bought counter to 0 when the interval has passed; the same entry otherwise. */
    Entry restocked(long now) {
        if (minutes == 0) {
            return this;
        }
        if (now < lastRestock) {                      // the clock went back: start over, change nothing else
            return new Entry(item, buy, sell, limit, minutes, stock, now, bought);
        }
        if (now - lastRestock >= minutes * 60_000L) {
            return new Entry(item, buy, sell, limit, minutes, unlimited() ? stock : limit, now, 0);
        }
        return this;
    }

    String encode() {
        return "1;" + item + ";" + buy + ";" + sell + ";" + limit + ";" + minutes + ";" + stock + ";" + lastRestock + ";" + bought;
    }

    static Optional<Entry> decode(String raw) {
        try {
            String[] p = raw.split(";", -1);
            if (p.length != 9 || !p[0].equals("1")) {
                return Optional.empty();
            }
            Entry e = new Entry(p[1], Long.parseLong(p[2]), Long.parseLong(p[3]), Integer.parseInt(p[4]),
                    Integer.parseInt(p[5]), Integer.parseInt(p[6]), Long.parseLong(p[7]), Integer.parseInt(p[8]));
            return e.problem() == null ? Optional.of(e) : Optional.empty();
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
