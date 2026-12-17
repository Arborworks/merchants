package dev.danielstephenson.arbor.merchants;

import dev.danielstephenson.arbor.api.DataStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The merchants and their stock, kept in one arbor data store (the server data file) under a version key.
 *
 * <pre>
 *   version          "1"
 *   next             the next merchant number
 *   m.&lt;id&gt;          name|dimension|x|y|z|yaw|villager uuid or -|deleting 0/1
 *   m.&lt;id&gt;.i.&lt;item&gt;   one {@link Entry} (item without "minecraft:")
 * </pre>
 *
 * A record that does not read is kept as it is: its merchant is marked {@code damaged} (listed, never traded with,
 * edited or deleted) and is never rewritten. A store whose version is not "1" is read-only as a whole. Several keys
 * change in one {@link DataStore#setAll}.
 */
final class Catalog {
    static final String VERSION_KEY = "version";
    static final String NEXT_KEY = "next";
    static final int MAX_MERCHANTS = 500;
    static final int MAX_ENTRIES = 16;           // one dialog cycles through at most 16 options

    private final DataStore data;
    private final Consumer<String> log;
    private final Map<Integer, Merchant> byId = new TreeMap<>();
    private boolean readOnly;

    Catalog(DataStore data, Consumer<String> log) {
        this.data = data;
        this.log = log;
        load();
    }

    boolean readOnly() {
        return readOnly;
    }

    private void load() {
        byId.clear();
        Optional<String> version = data.get(VERSION_KEY);
        if (version.isPresent() && !version.get().equals("1")) {
            readOnly = true;
            log.accept("merchant data has version '" + version.get() + "', not 1: nothing is changed or traded until it is read by the right version");
            return;
        }
        Map<Integer, Merchant> damagedOnly = new HashMap<>();
        for (String key : data.keys()) {
            if (!key.startsWith("m.") || key.indexOf('.', 2) >= 0) {
                continue;
            }
            int id = number(key.substring(2));
            if (id < 0) {
                log.accept("data key " + key + " is not a merchant record; left alone");
                continue;
            }
            Optional<Merchant> m = Merchant.decode(id, data.get(key).orElse(""));
            if (m.isEmpty()) {
                Merchant d = new Merchant(id, "damaged-" + id, new Merchant.Spot("", 0, 0, 0, 0));
                d.damaged = true;
                damagedOnly.put(id, d);
                log.accept("merchant record " + key + " cannot be read; kept as it is, that merchant is off");
            } else {
                byId.put(id, m.get());
            }
        }
        byId.putAll(damagedOnly);
        for (String key : data.keys()) {
            int i = key.indexOf(".i.");
            if (!key.startsWith("m.") || i < 0) {
                continue;
            }
            int id = number(key.substring(2, i));
            Merchant m = byId.get(id);
            if (m == null) {
                log.accept("stock key " + key + " belongs to no merchant; left alone");
                continue;
            }
            Optional<Entry> e = Entry.decode(data.get(key).orElse(""));
            if (e.isEmpty() || !key.equals(entryKey(id, e.get().item()))) {
                m.damaged = true;
                log.accept("stock record " + key + " cannot be read; kept as it is, merchant " + m.name + " is off");
            } else {
                m.entries.put(e.get().item(), e.get());
            }
        }
    }

    private static int number(String s) {
        try {
            int n = Integer.parseInt(s);
            return n >= 0 && Integer.toString(n).equals(s) ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static String key(int id) {
        return "m." + id;
    }

    static String entryKey(int id, String item) {
        return "m." + id + ".i." + PlainItems.shortName(item);
    }

    List<Merchant> list() {
        return new ArrayList<>(byId.values());
    }

    List<Merchant> sortedByName() {
        List<Merchant> l = list();
        l.sort(Comparator.comparing(m -> m.name.toLowerCase(java.util.Locale.ROOT)));
        return l;
    }

    Optional<Merchant> byName(String name) {
        if (name == null) {
            return Optional.empty();
        }
        return byId.values().stream().filter(m -> m.name.equalsIgnoreCase(name)).findFirst();
    }

    Optional<Merchant> byEntity(UUID entity) {
        return byId.values().stream().filter(m -> entity.equals(m.entity)).findFirst();
    }

    Optional<Merchant> byId(int id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** Why the store may not be changed (null if it may). */
    private String locked() {
        return readOnly ? "the merchant data could not be read; nothing is changed" : null;
    }

    /** A new merchant, saved; returns empty with {@code why} set in the reason holder when refused. */
    Result<Merchant> create(String name, Merchant.Spot spot) {
        if (locked() != null) {
            return Result.no(locked());
        }
        if (!Names.valid(name)) {
            return Result.no("a name is 1 to " + Names.MAX + " letters, digits, '_' or '-' (no spaces)");
        }
        if (byName(name).isPresent()) {
            return Result.no("a merchant named " + byName(name).get().name + " exists");
        }
        if (byId.size() >= MAX_MERCHANTS) {
            return Result.no("at most " + MAX_MERCHANTS + " merchants");
        }
        int id = nextId();
        Merchant m = new Merchant(id, name, spot);
        Map<String, String> w = new HashMap<>();
        w.put(VERSION_KEY, "1");
        w.put(NEXT_KEY, Integer.toString(id + 1));
        w.put(key(id), m.encode());
        data.setAll(w);
        byId.put(id, m);
        return Result.yes(m);
    }

    private int nextId() {
        int n = 0;
        try {
            n = Integer.parseInt(data.get(NEXT_KEY).orElse("0").trim());
        } catch (NumberFormatException e) {
            // fall through: use above every known id
        }
        for (int id : byId.keySet()) {
            n = Math.max(n, id + 1);
        }
        return n;
    }

    /** Writes the merchant's own line (name, spot, villager, deleting). */
    String save(Merchant m) {
        if (locked() != null) {
            return locked();
        }
        if (m.damaged) {
            return "that merchant's data cannot be read; it is kept as it is";
        }
        data.set(key(m.id), m.encode());
        return null;
    }

    /** Renames; null on success, else why not. */
    String rename(Merchant m, String newName) {
        if (!Names.valid(newName)) {
            return "a name is 1 to " + Names.MAX + " letters, digits, '_' or '-' (no spaces)";
        }
        Optional<Merchant> other = byName(newName);
        if (other.isPresent() && other.get() != m) {
            return "a merchant named " + other.get().name + " exists";
        }
        String old = m.name;
        m.name = newName;
        try {
            String why = save(m);
            if (why != null) {
                m.name = old;
            }
            return why;
        } catch (RuntimeException e) {
            m.name = old;
            throw e;
        }
    }

    /**
     * Adds or replaces the stock line for {@code e.item()}. Null on success, else why not. Across ALL merchants the
     * best price a player can sell an item for must not be above the lowest price it can be bought for, or coins could
     * be made by buying at one merchant and selling at another.
     */
    String putEntry(Merchant m, Entry e) {
        if (locked() != null) {
            return locked();
        }
        if (m.damaged) {
            return "that merchant's data cannot be read; it is kept as it is";
        }
        String problem = e.problem();
        if (problem != null) {
            return problem;
        }
        if (!m.entries.containsKey(e.item()) && m.entries.size() >= MAX_ENTRIES) {
            return "a merchant holds at most " + MAX_ENTRIES + " items";
        }
        for (Merchant o : byId.values()) {
            Entry x = o == m ? null : o.entries.get(e.item());
            if (x == null) {
                continue;
            }
            if (e.sell() > 0 && x.buy() > 0 && e.sell() > x.buy()) {
                return "merchant " + o.name + " sells " + PlainItems.shortName(e.item()) + " for " + x.buy()
                        + ", below this sell price " + e.sell() + ": coins could be made by buying there and selling here";
            }
            if (x.sell() > 0 && e.buy() > 0 && x.sell() > e.buy()) {
                return "merchant " + o.name + " pays " + x.sell() + " for " + PlainItems.shortName(e.item())
                        + ", above this buy price " + e.buy() + ": coins could be made by buying here and selling there";
            }
        }
        data.set(entryKey(m.id, e.item()), e.encode());
        m.entries.put(e.item(), e);
        return null;
    }

    /** Persists a changed stock number (or restock time) of an existing line; null on success. */
    String saveStock(Merchant m, Entry e) {
        if (locked() != null) {
            return locked();
        }
        if (m.damaged || !m.entries.containsKey(e.item())) {
            return "that merchant or item is gone";
        }
        data.set(entryKey(m.id, e.item()), e.encode());
        m.entries.put(e.item(), e);
        return null;
    }

    boolean removeEntry(Merchant m, String item) {
        if (locked() != null || m.damaged || !m.entries.containsKey(item)) {
            return false;
        }
        data.remove(entryKey(m.id, item));
        m.entries.remove(item);
        return true;
    }

    /** Deletes the merchant and all its stock lines in one write. */
    String delete(Merchant m) {
        if (locked() != null) {
            return locked();
        }
        if (m.damaged) {
            return "that merchant's data cannot be read; it is kept as it is";
        }
        List<String> keys = new ArrayList<>();
        keys.add(key(m.id));
        for (String item : m.entries.keySet()) {
            keys.add(entryKey(m.id, item));
        }
        data.removeAll(keys);
        byId.remove(m.id);
        return null;
    }

    /** An answer that is a value or a reason. */
    record Result<T>(T value, String why) {
        static <T> Result<T> yes(T v) {
            return new Result<>(v, null);
        }

        static <T> Result<T> no(String why) {
            return new Result<>(null, why);
        }

        boolean ok() {
            return why == null;
        }
    }
}
