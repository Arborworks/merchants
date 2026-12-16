package dev.danielstephenson.arbor.merchants;

import static dev.danielstephenson.arbor.merchants.Check.check;

import dev.danielstephenson.arbor.fakes.Fakes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Plain checks for villager upkeep: no duplicates, killed or missing villagers, unloaded areas, deleting everything. */
public final class ReconcilerTest {
    static final class World implements Reconciler.World {
        final Set<UUID> alive = new HashSet<>();
        boolean loaded = true;
        boolean spawnWorks = true;
        int spawned;
        final List<UUID> removed = new ArrayList<>();
        @Override public boolean alive(UUID v) { return alive.contains(v); }
        @Override public boolean surroundingsLoaded(Merchant.Spot s) { return loaded; }
        @Override public Optional<UUID> spawn(Merchant m) {
            if (!spawnWorks) { return Optional.empty(); }
            UUID id = UUID.randomUUID();
            alive.add(id);
            spawned++;
            return Optional.of(id);
        }
        @Override public void remove(UUID v) { alive.remove(v); removed.add(v); }
        @Override public void tidy(Merchant m, UUID v) { }
    }

    public static void main(String[] args) {
        Fakes.Mem mem = new Fakes.Mem();
        Catalog catalog = new Catalog(mem, s -> { });
        World w = new World();
        Reconciler r = new Reconciler(catalog, w, s -> { });
        Catalog.Result<Merchant> made = r.create("Baker", CatalogTest.SPOT);
        Merchant m = made.value();
        check(made.ok() && m.entity != null && w.alive.contains(m.entity) && w.spawned == 1, "create spawns one villager and records it");
        check(new Catalog(mem, s -> { }).byName("baker").orElseThrow().entity.equals(m.entity), "the villager is saved with the merchant");
        w.spawnWorks = false;
        check(!r.create("Nope", CatalogTest.SPOT).ok() && catalog.byName("Nope").isEmpty() && !mem.values.containsKey("m.1"), "a refused spawn leaves no record");
        w.spawnWorks = true;
        int before = w.alive.size();
        mem.failWriteIn = 1;
        check(!r.create("Flop", CatalogTest.SPOT).ok() && w.alive.size() == before && w.spawned == 1, "a failed first save spawns nothing");
        mem.failWriteIn = 2;
        Catalog.Result<Merchant> failed = r.create("Flop", CatalogTest.SPOT);
        check(!failed.ok() && w.alive.size() == before, "a failed second save removes the villager again");
        mem.failWriteIn = 0;

        // normal passes change nothing
        for (int i = 0; i < 10; i++) { r.pass(); }
        check(w.spawned == 2 || w.spawned == 3, "(spawn count so far) " + w.spawned);
        int spawnedNow = w.spawned;
        for (int i = 0; i < 10; i++) { r.pass(); }
        check(w.spawned == spawnedNow, "a present villager is never replaced");

        // chunk unloaded: villager not loaded, nothing is spawned however long it takes
        UUID old = m.entity;
        w.alive.remove(old);
        w.loaded = false;
        for (int i = 0; i < 20; i++) { r.pass(); }
        check(w.spawned == spawnedNow && m.entity.equals(old), "an unloaded area never gets a second villager");
        // loaded, missing: respawn only after 3 passes
        w.loaded = true;
        r.pass();
        r.pass();
        check(w.spawned == spawnedNow, "not yet after 2 passes");
        r.pass();
        check(w.spawned == spawnedNow + 1 && !m.entity.equals(old) && w.alive.contains(m.entity), "killed or missing: one new villager after 3 passes");
        check(new Catalog(mem, s -> { }).byName("baker").orElseThrow().entity.equals(m.entity), "the new villager is saved");
        // the old one turns up later: it is a duplicate and goes
        w.alive.add(old);
        check(r.loaded(old, m.id) && !w.alive.contains(old) && w.alive.contains(m.entity), "a returning old villager is removed as a duplicate");
        check(!r.loaded(m.entity, m.id), "the recorded villager stays");
        // an unknown marker (merchant deleted long ago)
        UUID stray = UUID.randomUUID();
        w.alive.add(stray);
        check(r.loaded(stray, 999) && !w.alive.contains(stray), "a marked villager without a merchant is removed");
        // record points to a villager that is gone (in an unloaded area): the one that loads is taken over
        UUID gone = m.entity;
        w.alive.remove(gone);
        UUID found = UUID.randomUUID();
        w.alive.add(found);
        check(!r.loaded(found, m.id) && m.entity.equals(found), "a marked villager is adopted when the recorded one is not alive");
        // damaged merchants are never touched
        Fakes.Mem bad = new Fakes.Mem();
        bad.values.put("version", "1");
        bad.values.put("m.0", "garbage");
        Catalog dc = new Catalog(bad, s -> { });
        World dw = new World();
        Reconciler dr = new Reconciler(dc, dw, s -> { });
        UUID v = UUID.randomUUID();
        dw.alive.add(v);
        check(!dr.loaded(v, 0) && dw.alive.contains(v) && dw.spawned == 0 && bad.writes == 0, "an unreadable merchant record leaves its villager and data alone");
        for (int i = 0; i < 5; i++) { dr.pass(); }
        check(dw.spawned == 0 && bad.writes == 0, "and no villager is spawned for it");

        // delete: reachable, then unreachable
        Merchant b2 = r.create("Smith", CatalogTest.SPOT).value();
        UUID smithV = b2.entity;
        check(r.delete(b2) == Reconciler.Deleted.DONE && !w.alive.contains(smithV) && catalog.byName("smith").isEmpty(), "delete removes villager and record");
        Merchant b3 = r.create("Tanner", CatalogTest.SPOT).value();
        UUID tv = b3.entity;
        w.alive.remove(tv);
        w.loaded = false;
        check(r.delete(b3) == Reconciler.Deleted.PENDING && catalog.byName("tanner").isPresent() && b3.deleting, "an unreachable villager: record kept, marked as being deleted");
        check(new Catalog(mem, s -> { }).byName("tanner").orElseThrow().deleting, "the mark is saved");
        for (int i = 0; i < 5; i++) { r.pass(); }
        check(catalog.byName("tanner").isPresent(), "still pending while the area is unloaded");
        w.alive.add(tv);
        check(r.loaded(tv, b3.id) && !w.alive.contains(tv) && catalog.byName("tanner").isEmpty(), "when the villager loads it is removed and the delete finishes");
        // delete all (the clear command): a mix
        w.loaded = true;
        r.create("A", CatalogTest.SPOT);
        r.create("B", CatalogTest.SPOT);
        int done = 0;
        for (Merchant x : catalog.list()) {
            if (r.delete(x) == Reconciler.Deleted.DONE) { done++; }
        }
        check(catalog.list().isEmpty() && done >= 2, "deleting every merchant leaves no record");
        Check.done("ReconcilerTest");
    }
}
