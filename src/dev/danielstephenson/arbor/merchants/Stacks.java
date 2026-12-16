package dev.danielstephenson.arbor.merchants;

import dev.danielstephenson.arbor.api.ItemView;
import java.util.List;
import java.util.Set;

/**
 * Whether a quantity fits into a player's inventory without anything being dropped on the ground (dropped items are saved with the
 * world, not the player, so a crash could copy them). Arbor does not show an item's real stack size, so a conservative one is
 * assumed: 1 for tools, armor, buckets, boats, minecarts, beds and other things that never stack to 16 or more; 64 only for a list of
 * common plain goods; 16 for everything else. A stack of 40 of an item assumed to stack to 16 counts as having no room left. The cost
 * of being conservative is only that a buy is refused a little early, never that something is dropped.
 */
final class Stacks {
    private Stacks() {
    }

    static final int SLOTS = 36;

    private static final Set<String> SIXTY_FOUR = Set.of("bread", "wheat", "carrot", "potato", "apple", "cookie", "stick", "coal", "charcoal",
            "cobblestone", "dirt", "sand", "gravel", "stone", "glass", "clay_ball", "brick", "string", "feather", "bone", "paper", "sugar",
            "gunpowder", "arrow", "torch", "flint", "leather", "redstone", "glowstone_dust", "cooked_beef", "cooked_porkchop", "cooked_chicken",
            "beef", "porkchop", "chicken", "rotten_flesh", "melon_slice", "sweet_berries", "cocoa_beans", "wheat_seeds", "pumpkin_seeds",
            "melon_seeds", "beetroot_seeds", "bone_meal", "diamond", "emerald", "lapis_lazuli", "quartz", "amethyst_shard", "netherrack", "obsidian",
            "sandstone", "deepslate", "cobbled_deepslate", "glowstone", "hay_block", "bookshelf", "book");
    private static final List<String> SIXTY_FOUR_SUFFIX = List.of("_log", "_planks", "_ingot", "_nugget", "_wood", "_stairs", "_slab", "_wool",
            "_concrete", "_terracotta", "_sapling", "_leaves", "_fence", "_ore", "_block", "_dye", "_stem", "_bricks");
    private static final List<String> ONE_SUFFIX = List.of("_bucket", "_boat", "_raft", "_minecart", "_bed", "_boots", "_horse_armor");
    private static final Set<String> ONE = Set.of("bucket", "saddle", "minecart", "bed", "cake", "milk_bucket");

    /** The stack size assumed for the item (never above the real one). */
    static int assumed(String id) {
        String n = PlainItems.shortName(id);
        if (PlainItems.buyable(id) != null || ONE.contains(n)) {
            return 1;
        }
        for (String s : ONE_SUFFIX) {
            if (n.endsWith(s)) {
                return 1;
            }
        }
        if (SIXTY_FOUR.contains(n)) {
            return 64;
        }
        for (String s : SIXTY_FOUR_SUFFIX) {
            if (n.endsWith(s)) {
                return 64;
            }
        }
        return 16;
    }

    /** True when {@code qty} of the item fit into free slots and the room left in plain stacks of the same item. */
    static boolean fits(List<ItemView> inventory, String item, long qty) {
        if (qty < 1) {
            return true;
        }
        int size = assumed(item);
        long room = (long) Math.max(0, SLOTS - inventory.size()) * size;
        for (ItemView v : inventory) {
            if (!v.isEmpty() && v.id().equals(item) && v.arborId().isEmpty()) {
                room += Math.max(0, size - v.count());
            }
        }
        return qty <= room;
    }
}
