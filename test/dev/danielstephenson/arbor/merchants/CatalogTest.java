package dev.danielstephenson.arbor.merchants;

import static dev.danielstephenson.arbor.merchants.Check.check;

import dev.danielstephenson.arbor.fakes.Fakes;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Plain checks for items, entries and the stored catalog: validation, the free-coins rules, damaged and future data. */
public final class CatalogTest {
    static final Merchant.Spot SPOT = new Merchant.Spot("minecraft:overworld", 1.5, 64, -3.5, 90f);

    static Entry e(String item, long buy, long sell, int limit, int minutes) {
        return new Entry("minecraft:" + item, buy, sell, limit, minutes, limit, 0);
    }

    public static void main(String[] args) {
        // items
        check(PlainItems.normalize("Bread").orElse("").equals("minecraft:bread"), "bread -> minecraft:bread");
        check(PlainItems.normalize("minecraft:oak_log").isPresent(), "minecraft: prefix accepted");
        check(PlainItems.normalize("mymod:coin").isEmpty() && PlainItems.normalize("a b").isEmpty() && PlainItems.normalize("").isEmpty()
                && PlainItems.normalize(null).isEmpty() && PlainItems.normalize("../x").isEmpty(), "other namespaces and junk refused");
        for (String bad : new String[] {"diamond_pickaxe", "netherite_sword", "enchanted_book", "shulker_box", "red_shulker_box", "bundle",
                "potion", "iron_helmet", "bow", "white_banner", "filled_map", "player_head"}) {
            check(PlainItems.buyable("minecraft:" + bad) != null, "a merchant never buys " + bad + " from players");
        }
        for (String ok : new String[] {"bread", "oak_log", "wheat", "iron_ingot", "cobblestone"}) {
            check(PlainItems.buyable("minecraft:" + ok) == null, "a merchant may buy " + ok);
        }
        // entries
        check(e("bread", 5, 2, 10, 5).problem() == null, "a good entry");
        check(e("bread", 5, 6, 10, 5).problem() != null, "sell above buy refused (free coins)");
        check(e("bread", 5, 5, 0, 0).problem() == null, "sell equal to buy is fine");
        check(e("bread", 0, 0, 0, 0).problem() != null, "no price at all refused");
        check(e("bread", -1, 0, 0, 0).problem() != null && e("bread", 2_000_000, 0, 0, 0).problem() != null, "bad prices refused");
        check(e("bread", 5, 2, -1, 0).problem() != null && e("bread", 5, 2, 0, -1).problem() != null, "bad limit or interval refused");
        check(e("diamond_pickaxe", 100, 50, 5, 0).problem() != null, "a tool cannot have a sell price");
        check(e("diamond_pickaxe", 100, 0, 5, 0).problem() == null, "a tool may be sold new by the merchant");
        check(Entry.decode(e("bread", 5, 2, 10, 5).encode()).map(x -> x.equals(e("bread", 5, 2, 10, 5))).orElse(false), "encode and decode agree");
        for (String junk : new String[] {"", "2;a", "1;minecraft:bread;x;1;1;1;1;1", "1;minecraft:bread;5;9;1;1;1;1", "1;mymod:x;5;1;0;0;0;0"}) {
            check(Entry.decode(junk).isEmpty(), "unreadable entry '" + junk + "'");
        }
        Entry r = new Entry("minecraft:bread", 5, 2, 10, 5, 3, 1_000);
        check(r.restocked(1_000 + 4 * 60_000L).stock() == 3 && r.restocked(1_000 + 5 * 60_000L).stock() == 10, "restock only after the interval");
        check(r.restocked(500).lastRestock() == 500 && r.restocked(500).stock() == 3, "a clock gone back changes no stock");
        check(new Entry("minecraft:bread", 5, 2, 10, 0, 1, 0, 4).restocked(Long.MAX_VALUE).stock() == 1, "interval 0 never restocks");
        check(new Entry("minecraft:bread", 5, 2, 0, 5, 0, 0, 4).restocked(5 * 60_000L).bought() == 0, "an unlimited line still resets its bought counter");
        check(new Entry("minecraft:bread", 5, 2, 10, 0, 4, 0, 3).room(8) == 5 && new Entry("minecraft:bread", 5, 2, 10, 0, 4, 0).available() == 4, "room and available");

        // catalog
        Fakes.Mem mem = new Fakes.Mem();
        List<String> logs = new ArrayList<>();
        Catalog c = new Catalog(mem, logs::add);
        check(c.create("Baker", SPOT).ok() && c.create("baker", SPOT).why() != null, "names are unique ignoring case");
        check(c.create("Old Baker", SPOT).why() != null && c.create("", SPOT).why() != null && c.create("x".repeat(25), SPOT).why() != null, "bad names refused");
        Merchant baker = c.byName("BAKER").orElseThrow();
        check("1".equals(mem.values.get("version")), "the data carries a version");
        check(c.putEntry(baker, e("bread", 5, 2, 10, 5)) == null && mem.values.containsKey("m.0.i.bread"), "stock saved");
        check(c.putEntry(baker, e("bread", 5, 6, 10, 5)) != null, "stock with sell above buy refused by the catalog");
        Merchant smith = c.create("Smith", SPOT).value();
        check(c.putEntry(smith, e("bread", 0, 3, 0, 0)) == null, "another merchant may pay 3 for bread (below 5)");
        check(c.putEntry(smith, e("bread", 0, 6, 0, 0)) != null, "another merchant paying 6 when bread costs 5 elsewhere is refused");
        check(c.putEntry(smith, e("cobblestone", 1, 1, 0, 0)) == null && c.putEntry(baker, e("cobblestone", 0, 2, 0, 0)) != null,
                "a merchant buying above another's price is refused too");
        Merchant big = c.create("Big", SPOT).value();
        for (int i = 0; i < Catalog.MAX_ENTRIES; i++) {
            if (c.putEntry(big, e("item_" + i, 3, 1, 0, 0)) != null) { check(false, "16 items fit"); }
        }
        check(c.putEntry(big, e("one_more", 3, 1, 0, 0)) != null, "at most 16 items per merchant");
        // reload keeps everything
        Catalog again = new Catalog(mem, logs::add);
        check(again.list().size() == 3 && again.byName("baker").orElseThrow().entries.size() == 1, "a reload sees the same merchants and stock");
        again.byName("baker").orElseThrow().entity = UUID.randomUUID();
        check(again.save(again.byName("baker").orElseThrow()) == null && new Catalog(mem, logs::add).byEntity(again.byName("baker").orElseThrow().entity).isPresent(), "villager uuid saved");
        // rename
        check(again.rename(again.byName("baker").orElseThrow(), "Smith") != null && again.rename(again.byName("baker").orElseThrow(), "Cook") == null, "rename: unique, saved");
        // delete removes the stock lines too
        Merchant cook = again.byName("cook").orElseThrow();
        check(again.delete(cook) == null && mem.values.keySet().stream().noneMatch(k -> k.equals("m.0") || k.startsWith("m.0.")), "delete removes record and stock together");

        // damaged records are kept and never rewritten
        Fakes.Mem bad = new Fakes.Mem();
        bad.values.put("version", "1");
        bad.values.put("m.4", "garbage");
        bad.values.put("m.5", new Merchant(5, "Ok", SPOT).encode());
        bad.values.put("m.5.i.bread", "1;minecraft:bread;oops");
        Catalog dc = new Catalog(bad, logs::add);
        check(dc.byId(4).orElseThrow().damaged && dc.byId(5).orElseThrow().damaged, "unreadable merchant and stock lines mark the merchant damaged");
        int writes = bad.writes;
        check(dc.save(dc.byId(5).get()) != null && dc.putEntry(dc.byId(5).get(), e("wheat", 1, 0, 0, 0)) != null && dc.delete(dc.byId(4).get()) != null
                && bad.writes == writes && "garbage".equals(bad.values.get("m.4")) && "1;minecraft:bread;oops".equals(bad.values.get("m.5.i.bread")),
                "damaged data is never written or deleted");
        Fakes.Mem future = new Fakes.Mem();
        future.values.put("version", "2");
        future.values.put("m.0", "from the future");
        Catalog fc = new Catalog(future, logs::add);
        check(fc.readOnly() && fc.list().isEmpty() && fc.create("A", SPOT).why() != null && future.writes == 0, "data of a newer version is read-only and untouched");
        // a failing write changes nothing in memory
        Fakes.Mem flaky = new Fakes.Mem();
        Catalog fl = new Catalog(flaky, logs::add);
        Merchant fm = fl.create("Flaky", SPOT).value();
        flaky.failWriteIn = 1;
        try {
            fl.putEntry(fm, e("bread", 5, 2, 0, 0));
            check(false, "a failed write should throw");
        } catch (RuntimeException ex) {
            check(fm.entries.isEmpty() && !flaky.values.containsKey("m.0.i.bread"), "a failed write leaves memory and disk unchanged");
        }
        Check.done("CatalogTest");
    }
}
