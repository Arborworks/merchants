package dev.danielstephenson.arbor.merchants;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Which items a merchant may deal in. Only plain vanilla items: ids in the {@code minecraft:} namespace, never an Arbor
 * virtual item (those have an {@code arbor_id} and are skipped when items are counted or taken).
 *
 * <p>The limit of what can be known: Arbor's {@code ItemView} shows an item's id, count and {@code arbor_id}, not its
 * damage, enchantments, name, contents or any other component. So a merchant cannot tell a new pickaxe from a worn or
 * enchanted one. {@link #buyable} therefore refuses, for the direction where the player hands an item over, every id
 * whose stacks usually carry value in components: tools, weapons, armor, enchanted and written books, potions and arrows
 * with effects, maps, fireworks, heads, shulker boxes and bundles (their contents), banners, horns and similar. Plain
 * stackable goods (blocks, food, ores, crops) are allowed; their only invisible data can be a custom name, which is lost
 * in a sale and is not worth coins.
 */
final class PlainItems {
    private PlainItems() {
    }

    private static final Pattern NAME = Pattern.compile("[a-z0-9_]{1,48}");

    private static final List<String> SUFFIXES = List.of(
            "_sword", "_axe", "_pickaxe", "_shovel", "_hoe", "_spear", "_helmet", "_chestplate", "_leggings", "_boots",
            "_horse_armor", "_wolf_armor", "_banner", "_shulker_box", "_spawn_egg", "_pattern", "_head", "_skull");
    private static final List<String> EXACT = List.of(
            "bow", "crossbow", "trident", "mace", "shield", "elytra", "fishing_rod", "shears", "flint_and_steel",
            "carrot_on_a_stick", "warped_fungus_on_a_stick", "brush", "spyglass", "compass", "recovery_compass",
            "clock", "lead", "saddle", "bundle", "shulker_box", "enchanted_book", "written_book", "writable_book",
            "potion", "splash_potion", "lingering_potion", "tipped_arrow", "filled_map", "map", "firework_rocket",
            "firework_star", "player_head", "goat_horn", "suspicious_stew", "enchanted_golden_apple", "totem_of_undying",
            "turtle_helmet", "wolf_armor", "knowledge_book", "debug_stick", "command_block", "structure_block",
            "jigsaw", "barrier", "light", "spawner", "trial_spawner", "vault", "ominous_bottle", "ominous_trial_key",
            "trial_key", "name_tag");

    /** The full id for a typed item ({@code bread} or {@code minecraft:bread}), or empty if it is not a plain vanilla id. */
    static Optional<String> normalize(String typed) {
        if (typed == null) {
            return Optional.empty();
        }
        String s = typed.strip().toLowerCase(java.util.Locale.ROOT);
        if (s.startsWith("minecraft:")) {
            s = s.substring("minecraft:".length());
        }
        return NAME.matcher(s).matches() ? Optional.of("minecraft:" + s) : Optional.empty();
    }

    /** The part after {@code minecraft:}: the short name shown and typed. */
    static String shortName(String id) {
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
    }

    /** Null if the merchant may BUY this item from players (the player hands it over); else why not. */
    static String buyable(String id) {
        String n = shortName(id);
        if (!id.startsWith("minecraft:") || !NAME.matcher(n).matches()) {
            return "only plain vanilla items can be traded";
        }
        if (EXACT.contains(n)) {
            return n + " can carry damage, enchantments or contents that a merchant cannot see, so it cannot be bought from players";
        }
        for (String suffix : SUFFIXES) {
            if (n.endsWith(suffix)) {
                return n + " can carry damage, enchantments or contents that a merchant cannot see, so it cannot be bought from players";
            }
        }
        return null;
    }
}
