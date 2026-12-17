package dev.danielstephenson.arbor.merchants;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Keeps the merchant records and the villagers in the world in step, without ever making a second villager for one
 * merchant and without ever removing one it cannot prove is its own.
 *
 * <ul>
 *   <li>A villager that Merchants spawned carries a marker (the merchant's number) in Arbor's side data for that
 *       entity. Only marked villagers are ever removed.</li>
 *   <li>A merchant whose villager is not loaded is left alone; a new villager is spawned only when the 3x3 chunks around
 *       the merchant are all loaded and the villager has been missing for {@link #MISSES} passes in a row.</li>
 *   <li>When a marked villager loads: if it is the recorded one it stays; if the record is gone, is being deleted, or
 *       names another live villager, this one is removed (a duplicate or a left-over).</li>
 * </ul>
 */
final class Reconciler {
    static final int MISSES = 3;

    /** The game side, as seen by the reconciler. */
    interface World {
        boolean alive(UUID villager);

        /** True when every chunk around the spot (the spot's chunk and its eight neighbours) is loaded. */
        boolean surroundingsLoaded(Merchant.Spot spot);

        /** Spawns a configured villager for the merchant, marks it, and returns its uuid; empty if refused. */
        Optional<UUID> spawn(Merchant m);

        /** Removes a villager from the world. */
        void remove(UUID villager);

        /** Puts a live villager back in order: name, no AI, invulnerable, persistent, and at the merchant's spot. */
        void tidy(Merchant m, UUID villager);
    }

    enum Deleted { DONE, PENDING, REFUSED }

    private final Catalog catalog;
    private final World world;
    private final Consumer<String> log;
    private final Map<Integer, Integer> misses = new HashMap<>();

    Reconciler(Catalog catalog, World world, Consumer<String> log) {
        this.catalog = catalog;
        this.world = world;
        this.log = log;
    }

    /** Creates the merchant record and its villager; the record is removed again if the villager cannot be made or saved. */
    Catalog.Result<Merchant> create(String name, Merchant.Spot spot) {
        Catalog.Result<Merchant> r;
        try {
            r = catalog.create(name, spot);
        } catch (RuntimeException e) {
            return Catalog.Result.no("the merchant could not be saved: " + e.getMessage());
        }
        if (!r.ok()) {
            return r;
        }
        Merchant m = r.value();
        Optional<UUID> v = world.spawn(m);
        if (v.isEmpty()) {
            catalog.delete(m);
            return Catalog.Result.no("the villager could not be spawned there (is the spot loaded and free?)");
        }
        m.entity = v.get();
        try {
            String why = catalog.save(m);
            if (why != null) {
                throw new IllegalStateException(why);
            }
        } catch (RuntimeException e) {
            world.remove(v.get());
            try {
                catalog.delete(m);
            } catch (RuntimeException ignored) {
                log.accept("merchant " + name + " could not be removed again after a failed save");
            }
            return Catalog.Result.no("the merchant could not be saved: " + e.getMessage());
        }
        return r;
    }

    /** Deletes a merchant: its villager now if it can be reached, otherwise the record is marked and finished when it loads. */
    Deleted delete(Merchant m) {
        if (m.damaged) {
            return Deleted.REFUSED;
        }
        if (m.entity != null && world.alive(m.entity)) {
            world.remove(m.entity);
        } else if (m.entity != null && !world.surroundingsLoaded(m.spot)) {
            m.deleting = true;
            return catalog.save(m) == null ? Deleted.PENDING : Deleted.REFUSED;
        }
        return catalog.delete(m) == null ? Deleted.DONE : Deleted.REFUSED;
    }

    /** A marked villager came into the world. Returns true when it was removed. */
    boolean loaded(UUID villager, int markedFor) {
        Optional<Merchant> found = catalog.byId(markedFor);
        if (found.isEmpty()) {
            world.remove(villager);
            log.accept("removed a left-over merchant villager " + villager + " (merchant " + markedFor + " is gone)");
            return true;
        }
        Merchant m = found.get();
        if (m.damaged) {
            return false;                         // unreadable record: touch nothing
        }
        if (m.deleting) {
            world.remove(villager);
            catalog.delete(m);
            log.accept("finished deleting merchant " + m.name);
            return true;
        }
        if (villager.equals(m.entity)) {
            world.tidy(m, villager);
            return false;
        }
        if (m.entity != null && world.alive(m.entity)) {
            world.remove(villager);
            log.accept("removed a duplicate villager of merchant " + m.name);
            return true;
        }
        UUID before = m.entity;
        m.entity = villager;
        try {
            if (catalog.save(m) != null) {
                m.entity = before;
                return false;
            }
        } catch (RuntimeException e) {
            m.entity = before;
            return false;
        }
        world.tidy(m, villager);
        log.accept("merchant " + m.name + " is now the villager " + villager);
        return false;
    }

    /** The periodic pass (a few seconds apart). */
    void pass() {
        for (Merchant m : catalog.list()) {
            if (m.damaged) {
                continue;
            }
            boolean alive = m.entity != null && world.alive(m.entity);
            if (m.deleting) {
                if (alive) {
                    world.remove(m.entity);
                    catalog.delete(m);
                } else if (world.surroundingsLoaded(m.spot)) {
                    catalog.delete(m);
                }
                continue;
            }
            if (alive) {
                misses.remove(m.id);
                world.tidy(m, m.entity);
                continue;
            }
            if (!world.surroundingsLoaded(m.spot)) {
                misses.remove(m.id);
                continue;
            }
            int n = misses.merge(m.id, 1, Integer::sum);
            if (n < MISSES) {
                continue;
            }
            misses.remove(m.id);
            respawn(m);
        }
    }

    private void respawn(Merchant m) {
        Optional<UUID> v = world.spawn(m);
        if (v.isEmpty()) {
            log.accept("merchant " + m.name + " has no villager and a new one could not be spawned");
            return;
        }
        UUID before = m.entity;
        m.entity = v.get();
        try {
            if (catalog.save(m) != null) {
                throw new IllegalStateException("not saved");
            }
        } catch (RuntimeException e) {
            m.entity = before;
            world.remove(v.get());
            return;
        }
        log.accept("merchant " + m.name + " had no villager; a new one stands at its spot");
    }
}
