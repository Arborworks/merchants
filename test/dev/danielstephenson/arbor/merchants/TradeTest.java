package dev.danielstephenson.arbor.merchants;

import static dev.danielstephenson.arbor.merchants.Check.check;

import dev.danielstephenson.arbor.economy.api.EconomyApi;

/** Plain checks for trading: every refusal changes nothing, nothing is ever dropped, selling never raises stock. */
public final class TradeTest {
    static final String BREAD = "minecraft:bread";

    static boolean same(SimGame g, long coins, int bread, int stock, int bought) {
        Entry e = g.shop.entries.get(BREAD);
        return g.purseFile == coins && g.goods(BREAD) == bread && e.stock() == stock && e.bought() == bought && g.dropped == 0 && g.leaks == 0
                && g.onDisk(BREAD).stock() == stock && g.onDisk(BREAD).bought() == bought;
    }

    static Trade.Outcome buy(SimGame g, int qty, long price) {
        return g.trade.buy(g.player, g.customer, g.shop, BREAD, qty, price);
    }

    static Trade.Outcome sell(SimGame g, int qty, long price) {
        return g.trade.sell(g.player, g.customer, g.shop, BREAD, qty, price);
    }

    public static void main(String[] args) {
        // ---- buy ----
        SimGame g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 10, 0), 8);
        Trade.Outcome o = buy(g, 4, 5);
        check(o.ok() && same(g, 80, 4, 6, 0), "buy 4 for 20: coins 80, bread 4, stock 6 (saved): " + o.message());
        check(!buy(g, 7, 5).ok() && same(g, 80, 4, 6, 0), "more than in stock refused");
        check(!buy(g, 2, 4).ok() && !buy(g, 2, 6).ok() && same(g, 80, 4, 6, 0), "a price that is not the shown one refused");
        for (int bad : new int[] {0, -1, 65, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            check(!buy(g, bad, 5).ok() && !sell(g, bad, 2).ok(), "quantity " + bad + " refused");
        }
        check(same(g, 80, 4, 6, 0), "bad quantities changed nothing");
        g.near = false;
        check(!buy(g, 1, 5).ok() && same(g, 80, 4, 6, 0), "too far refused");
        g.near = true;
        g.present = false;
        check(!buy(g, 1, 5).ok() && same(g, 80, 4, 6, 0), "merchant without villager refused");
        g.present = true;
        check(!g.trade.buy(g.player, g.customer, g.shop, "minecraft:wheat", 1, 5).ok() && !g.trade.buy(g.player, g.customer, g.shop, "mymod:coin", 1, 5).ok(),
                "an item the merchant does not trade, or a foreign id, refused");
        g.purseFile = 24;
        check(!buy(g, 5, 5).ok() && same(g, 24, 4, 6, 0), "not enough coins refused");
        g.purseFile = 80;
        g.forced = EconomyApi.Result.UNREADABLE;
        check(!buy(g, 1, 5).ok() && same(g, 80, 4, 6, 0), "the economy refuses: stock counter put back, on disk too");
        g.forced = EconomyApi.Result.REFUSED;
        check(!buy(g, 1, 5).ok() && same(g, 80, 4, 6, 0), "callback refused result: counter put back");
        g.forced = null;
        g.unreadable = true;
        check(!buy(g, 1, 5).ok() && !sell(g, 1, 2).ok() && same(g, 80, 4, 6, 0), "unreadable purse refused");
        g.unreadable = false;
        // the item is unknown to the game: give throws, the callback returns false, the economy puts the coins back, the counter too
        g = new SimGame(new Entry("minecraft:nonexistent", 5, 0, 10, 0, 10, 0), 8);
        o = g.trade.buy(g.player, g.customer, g.shop, "minecraft:nonexistent", 3, 5);
        check(!o.ok() && g.purseFile == 100 && g.shop.entries.get("minecraft:nonexistent").stock() == 10
                && g.onDisk("minecraft:nonexistent").stock() == 10 && g.dropped == 0, "an unknown item: nothing taken, nothing given, counter back: " + o.message());
        // a failing counter save: nothing is traded
        g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 10, 0), 8);
        g.mem.failWriteIn = 1;
        check(!buy(g, 1, 5).ok() && same(g, 100, 0, 10, 0), "a failed counter save refuses the trade");
        // unlimited stock, large numbers
        g = new SimGame(new Entry(BREAD, 5, 2, 0, 0, 0, 0), 8);
        g.purseFile = 1000;
        check(buy(g, 64, 5).ok() && g.purseFile == 680 && g.goods(BREAD) == 64 && g.shop.entries.get(BREAD).stock() == 0, "unlimited stock: buy 64");
        g = new SimGame(new Entry(BREAD, 1_000_000, 0, 0, 0, 0, 0), 8);
        g.purseFile = Long.MAX_VALUE;
        check(buy(g, 64, 1_000_000).ok() && g.purseFile == Long.MAX_VALUE - 64_000_000L, "large price times quantity is exact");

        // ---- inventory room: nothing is ever dropped ----
        g = new SimGame(new Entry(BREAD, 1, 1, 0, 0, 0, 0), 8);
        for (int i = 0; i < 35; i++) {
            g.fill(i, "minecraft:cobblestone", 64);
        }
        check(!buy(g, 65, 1).ok() && g.goods(BREAD) == 0 && g.purseFile == 100 && g.dropped == 0, "one free slot refuses 65, nothing taken or dropped");
        check(buy(g, 64, 1).ok() && g.goods(BREAD) == 64 && g.dropped == 0, "one free slot takes a stack of 64");
        check(!buy(g, 1, 1).ok() && g.goods(BREAD) == 64 && g.purseFile == 36 && g.dropped == 0, "a full inventory refuses the buy");

        // ---- sell ----
        g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 4, 0), 8);
        g.fill(0, BREAD, 10);
        o = sell(g, 3, 2);
        check(o.ok() && same(g, 106, 7, 4, 3), "sell 3 for 6: coins 106, bread 7, STOCK UNCHANGED (4), bought counter 3 (saved): " + o.message());
        check(!sell(g, 6, 2).ok() && same(g, 106, 7, 4, 3), "above the sell cap (8 - 3 = 5 left) refused");
        check(!sell(g, 1, 3).ok() && same(g, 106, 7, 4, 3), "a changed price refused");
        check(sell(g, 5, 2).ok() && same(g, 116, 2, 4, 8), "selling up to the cap works");
        check(!sell(g, 1, 2).ok() && same(g, 116, 2, 4, 8), "at the cap the merchant takes nothing");
        // restock resets the counter and the stock
        Entry restocked = g.shop.entries.get(BREAD).restocked(10 * 60_000L);
        check(restocked.bought() == 0 && restocked.stock() == 10, "a restock sets stock to the limit and the bought counter to 0");
        g = new SimGame(new Entry(BREAD, 5, 2, 0, 0, 0, 0), 8);
        g.fill(0, BREAD, 2);
        check(!sell(g, 3, 2).ok() && same(g, 100, 2, 0, 0), "selling more than held refused");
        g.live.get(0).plain = false;
        check(!sell(g, 1, 2).ok() && same(g, 100, 2, 0, 0), "an item the game marks as not plain (an Arbor item) does not count");
        // economy refuses: counter back, items kept
        g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 4, 0), 8);
        g.fill(0, BREAD, 5);
        g.forced = EconomyApi.Result.OVER_CAP;
        check(!sell(g, 2, 2).ok() && same(g, 100, 5, 4, 0), "the economy refuses: counter back, items kept");
        g.forced = null;
        g.purseFile = Long.MAX_VALUE - 1;
        check(!sell(g, 2, 2).ok() && same(g, Long.MAX_VALUE - 1, 5, 4, 0), "a purse that would overflow is refused with nothing taken");
        g.purseFile = 100;
        g.mem.failWriteIn = 1;
        check(!sell(g, 1, 2).ok() && same(g, 100, 5, 4, 0), "a failed counter save refuses the sale");
        // a tool cannot be sold even if a record says so
        g = new SimGame(new Entry("minecraft:diamond_pickaxe", 100, 0, 5, 0, 5, 0), 8);
        g.fill(0, "minecraft:diamond_pickaxe", 1);
        g.shop.entries.put("minecraft:diamond_pickaxe", new Entry("minecraft:diamond_pickaxe", 100, 50, 5, 0, 0, 0));
        o = g.trade.sell(g.player, g.customer, g.shop, "minecraft:diamond_pickaxe", 1, 50);
        check(!o.ok() && g.purseFile == 100 && g.goods("minecraft:diamond_pickaxe") == 1, "a tool is refused at trade time as well: " + o.message());
        // a take that throws half way: what was taken goes back (nothing lost), the coins and counter too
        g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 4, 0), 8);
        g.fill(0, BREAD, 3);
        g.fill(1, BREAD, 3);
        g.takeThrowsAfter = 4;
        o = sell(g, 5, 2);
        check(!o.ok() && same(g, 100, 6, 4, 0), "a take that throws after 4 items: all 6 held again, coins and counter as before: " + o.message());
        // an Error from the callback (another API version) is a refusal too, and the goods are not given
        g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 10, 0), 8);
        g.callbackThrowsError = true;
        o = buy(g, 2, 5);
        check(!o.ok() && same(g, 100, 0, 10, 0), "a callback that throws an Error: refused, coins and counter as before: " + o.message());
        // the economy itself throws or cannot say what happened: nothing is given twice, the counter stays lowered (never raised)
        g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 10, 0), 8);
        g.economyThrows = true;
        o = buy(g, 2, 5);
        check(!o.ok() && g.purseFile == 100 && g.goods(BREAD) == 0 && g.onDisk(BREAD).stock() == 8, "economy.buy throws: refused, counter kept lowered (8), not put back");
        g = new SimGame(new Entry(BREAD, 5, 2, 10, 5, 4, 0), 8);
        g.fill(0, BREAD, 5);
        g.forced = EconomyApi.Result.WRITE_FAILED;
        o = sell(g, 2, 2);
        check(!o.ok() && g.goods(BREAD) == 5 && g.onDisk(BREAD).bought() == 2 && g.onDisk(BREAD).stock() == 4, "WRITE_FAILED: counter kept used (2), stock not raised");
        g.forced = null;
        g.economyThrows = true;
        o = sell(g, 1, 2);
        check(!o.ok() && g.onDisk(BREAD).stock() == 4 && g.onDisk(BREAD).bought() == 3, "economy.sell throws: refused, stock never raised");
        // round trip can never gain: buy at 5, sell at 2
        g = new SimGame(new Entry(BREAD, 5, 2, 0, 0, 0, 0), 100);
        g.purseFile = 50;
        buy(g, 10, 5);
        sell(g, 10, 2);
        check(g.purseFile == 20 && g.goods(BREAD) == 0, "buy then sell the same goods loses coins, never gains: " + g.purseFile);
        Check.done("TradeTest");
    }
}
