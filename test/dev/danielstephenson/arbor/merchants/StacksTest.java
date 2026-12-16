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
        check(Stacks.size("minecraft:bread") == 64 && Stacks.size("minecraft:ender_pearl") == 16, "sizes from the game's own list");
        check(Stacks.size("minecraft:music_disc_cat") == 1 && Stacks.size("minecraft:mushroom_stew") == 1
                && Stacks.size("minecraft:water_bucket") == 1, "discs, stews and full buckets do not stack");
        check(Stacks.size("minecraft:no_such_item") == 1, "an unknown item counts as not stacking");
        check(Stacks.fits(List.of(), "minecraft:bread", 36 * 64) && !Stacks.fits(List.of(), "minecraft:bread", 36 * 64 + 1), "an empty inventory holds 36 stacks");
        check(!Stacks.fits(inv(36, "minecraft:stone", 64), "minecraft:bread", 1), "a full inventory of other items holds nothing");
        check(!Stacks.fits(inv(36, "minecraft:bread", 60), "minecraft:bread", 1), "partial stacks are not room: they may carry data nobody sees");
        check(Stacks.fits(inv(34, "minecraft:stone", 64), "minecraft:music_disc_cat", 2)
                && !Stacks.fits(inv(34, "minecraft:stone", 64), "minecraft:music_disc_cat", 3), "two free slots hold two discs");
        List<ItemView> arbor = new ArrayList<>(inv(35, "minecraft:stone", 64));
        arbor.add(new ItemView("minecraft:bread", 1, Optional.of("x:y"), 35));
        check(!Stacks.fits(arbor, "minecraft:bread", 1), "an Arbor item with the same id gives no room");
        check(Stacks.fits(List.of(), "minecraft:bread", 0) && Stacks.fits(List.of(), "minecraft:bread", -5), "nothing to fit always fits");
        Check.done("StacksTest");
    }
}
