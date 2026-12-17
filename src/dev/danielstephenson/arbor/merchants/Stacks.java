package dev.danielstephenson.arbor.merchants;

import dev.danielstephenson.arbor.api.ItemView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Whether a quantity fits into a player's inventory without anything being dropped on the ground (dropped items are saved with the
 * world, not the player, so a crash could copy them). Arbor does not show an item's stack size, so the game's own numbers are shipped in
 * {@code stack-sizes.txt}; an item that is not in it counts as stacking to 1. Only empty slots count as room: a stack of the same item may
 * carry a name or other data that Arbor does not show, and the game would not add to it.
 */
final class Stacks {
    private Stacks() {
    }

    static final int SLOTS = 36;
    private static final Map<String, Integer> SIZES = read();

    private static Map<String, Integer> read() {
        Map<String, Integer> out = new HashMap<>();
        try (InputStream in = Stacks.class.getResourceAsStream("stack-sizes.txt")) {
            if (in == null) {
                throw new IllegalStateException("stack-sizes.txt is missing from the jar");
            }
            BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] words = line.split(" ");
                for (int i = 1; i < words.length; i++) {
                    out.put(words[i], Integer.parseInt(words[0]));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Map.copyOf(out);
    }

    /** The stack size of a vanilla item; 1 for an item this version does not know. */
    static int size(String id) {
        return SIZES.getOrDefault(PlainItems.shortName(id), 1);
    }

    /** True when {@code qty} of the item fit into the empty slots ({@code inventory} lists the occupied ones). */
    static boolean fits(List<ItemView> inventory, String item, long qty) {
        long used = inventory.stream().filter(v -> !v.isEmpty()).count();
        return qty < 1 || qty <= Math.max(0, SLOTS - used) * size(item);
    }
}
