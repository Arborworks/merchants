package dev.danielstephenson.arbor.merchants;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** One merchant: where it stands, which villager is it, and what it trades. Plain data, kept by {@link Catalog}. */
final class Merchant {
    /** Where a merchant stands. */
    record Spot(String dimension, double x, double y, double z, float yaw) {
        String encode() {
            return dimension + "|" + x + "|" + y + "|" + z + "|" + yaw;
        }
    }

    final int id;
    String name;
    Spot spot;
    /** The villager's uuid, or null when none exists right now. */
    UUID entity;
    /** True once deleted while the villager could not be reached (its chunk is unloaded): removed when it loads. */
    boolean deleting;
    /** True when a stored line of this merchant could not be read: it is kept as it is and not traded with or edited. */
    boolean damaged;
    final Map<String, Entry> entries = new LinkedHashMap<>();

    Merchant(int id, String name, Spot spot) {
        this.id = id;
        this.name = name;
        this.spot = spot;
    }

    Optional<Entry> entry(String item) {
        return Optional.ofNullable(entries.get(item));
    }

    String encode() {
        return name + "|" + spot.encode() + "|" + (entity == null ? "-" : entity.toString()) + "|" + (deleting ? "1" : "0");
    }

    /** Parses what {@link #encode} wrote; empty if it does not parse. */
    static Optional<Merchant> decode(int id, String raw) {
        try {
            String[] p = raw.split("\\|", -1);
            if (p.length != 8 || !Names.valid(p[0])) {
                return Optional.empty();
            }
            Merchant m = new Merchant(id, p[0], new Spot(p[1], finite(p[2]), finite(p[3]), finite(p[4]), Float.parseFloat(p[5])));
            m.entity = p[6].equals("-") ? null : UUID.fromString(p[6]);
            if (!p[7].equals("0") && !p[7].equals("1")) {
                return Optional.empty();
            }
            m.deleting = p[7].equals("1");
            return Optional.of(m);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static double finite(String s) {
        double d = Double.parseDouble(s);
        if (!Double.isFinite(d)) {
            throw new NumberFormatException("not finite");
        }
        return d;
    }
}
