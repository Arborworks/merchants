package dev.danielstephenson.arbor.merchants;

import static dev.danielstephenson.arbor.merchants.Check.check;

/**
 * A kill at every step of a buy and of a sell, with and without the player's save: after the restart the player's coins and goods are
 * exactly as before or exactly as after the trade (never a mix), the merchant's counters never run ahead of what the player holds
 * (goods are never created), and nothing is dropped on the ground.
 */
public final class CrashTest {
    static final String BREAD = "minecraft:bread";

    public static void main(String[] args) {
        for (int killAt = 0; killAt <= 3; killAt++) {
            // ---- buy 4 bread for 20 ----
            SimGame g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 10, 0), 8);
            g.save();
            g.killAt = killAt;
            try {
                g.trade.buy(g.player, g.customer, g.shop, BREAD, 4, 5);
            } catch (SimGame.Kill k) {
                // the process died here
            }
            if (killAt > 0) {
                g.restart();
            }
            boolean before = g.purseFile == 100 && g.goods(BREAD) == 0;
            boolean after = g.purseFile == 80 && g.goods(BREAD) == 4;
            int stock = g.onDisk(BREAD).stock();
            String at = " (buy, kill at step " + killAt + ")";
            check(before || after, "coins and goods are both old or both new: coins " + g.purseFile + ", bread " + g.goods(BREAD) + at);
            check(stock == 10 || stock == 6, "the saved stock is the old or the new one" + at);
            check(!after || stock == 6, "goods the player holds are always counted out of the stock" + at);
            check(g.dropped == 0, "nothing was dropped" + at);
            check(killAt != 0 || after, "no kill: the trade is done" + at);

            // ---- sell 3 bread for 6 ----
            g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 4, 0), 8);
            g.fill(0, BREAD, 10);
            g.save();
            g.killAt = killAt;
            try {
                g.trade.sell(g.player, g.customer, g.shop, BREAD, 3, 2);
            } catch (SimGame.Kill k) {
                // the process died here
            }
            if (killAt > 0) {
                g.restart();
            }
            before = g.purseFile == 100 && g.goods(BREAD) == 10;
            after = g.purseFile == 106 && g.goods(BREAD) == 7;
            Entry e = g.onDisk(BREAD);
            at = " (sell, kill at step " + killAt + ")";
            check(before || after, "coins and goods are both old or both new: coins " + g.purseFile + ", bread " + g.goods(BREAD) + at);
            check(e.stock() == 4, "selling never raises the stock" + at);
            check(e.bought() == 0 || e.bought() == 3, "the bought counter is the old or the new one" + at);
            check(!after || e.bought() == 3, "coins paid are always counted against the sell cap" + at);
            check(g.dropped == 0, "nothing was dropped" + at);
            check(killAt != 0 || after, "no kill: the trade is done" + at);
        }
        // the known limit: without the player's save in the economy (flush-player-save=false) a sale can be undone for the items only
        SimGame g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 4, 0), 8);
        g.fill(0, BREAD, 10);
        g.save();
        g.flushWorks = false;
        g.trade.sell(g.player, g.customer, g.shop, BREAD, 3, 2);
        g.ledger = false;           // the purse file is not tied to the player's save
        g.restart();                // killed before the game saved the player
        check(g.purseFile == 106 && g.goods(BREAD) == 10, "KNOWN LIMIT: without a joint save, a kill before the player save leaves the coins AND the items (coins "
                + g.purseFile + ", bread " + g.goods(BREAD) + ")");
        Check.done("CrashTest");
    }
}
