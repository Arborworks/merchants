package dev.danielstephenson.arbor.merchants;

import static dev.danielstephenson.arbor.merchants.Check.check;

import dev.danielstephenson.arbor.api.ItemView;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Plain checks for the inventory-room rule. */
public final class StacksTest {
    static List<ItemView> inv(int slots, String item, int count) {
        List<ItemView> l = new ArrayList<>();
        for (int i = 0; i < slots; i++) {
            l.add(new ItemView(item, count, Optional.empty(), i));
        }
        return l;
    }

    public static void main(String[] args) {
        check(Stacks.assumed("minecraft:bread") == 64 && Stacks.assumed("minecraft:oak_log") == 64, "common goods assumed 64");
        check(Stacks.assumed("minecraft:glow_berries") == 16, "unknown goods assumed 16");
        check(Stacks.assumed("minecraft:diamond_pickaxe") == 1 && Stacks.assumed("minecraft:water_bucket") == 1, "tools and buckets assumed 1");
        check(Stacks.fits(List.of(), "minecraft:bread", 36 * 64) && !Stacks.fits(List.of(), "minecraft:bread", 36 * 64 + 1), "an empty inventory holds 36 stacks");
        check(!Stacks.fits(inv(36, "minecraft:stone", 64), "minecraft:bread", 1), "a full inventory of other items holds nothing");
        check(Stacks.fits(inv(36, "minecraft:bread", 60), "minecraft:bread", 144) && !Stacks.fits(inv(36, "minecraft:bread", 60), "minecraft:bread", 145),
                "room in matching plain stacks counts");
        List<ItemView> arbor = new ArrayList<>(inv(35, "minecraft:stone", 64));
        arbor.add(new ItemView("minecraft:bread", 1, Optional.of("x:y"), 35));
        check(!Stacks.fits(arbor, "minecraft:bread", 1), "an Arbor item with the same id gives no room");
        check(!Stacks.fits(inv(36, "minecraft:glow_berries", 40), "minecraft:glow_berries", 1), "a stack above the assumed size gives no room (conservative)");
        check(Stacks.fits(List.of(), "minecraft:bread", 0) && Stacks.fits(List.of(), "minecraft:bread", -5), "nothing to fit always fits");
        Check.done("StacksTest");
    }
}
