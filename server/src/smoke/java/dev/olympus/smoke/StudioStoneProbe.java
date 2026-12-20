package dev.olympus.smoke;

import net.minecraft.server.MinecraftServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static dev.olympus.smoke.ServerScenario.check;

/** Phase 64 only. Debit the two roofer inventories against actual block states and leftover cuts. */
final class StudioStoneProbe {
    private final Set<String> allowed = Set.of("stone_bricks", "stone_brick_stairs", "stone_brick_slab",
            "cobblestone", "cobblestone_stairs", "cobblestone_slab", "sandstone", "sandstone_stairs", "sandstone_slab");
    private final Map<String,Integer> placed = new HashMap<>();
    private int stocked;

    void stock(Inventory bag) {
        check(bag.add(new ItemStack(Items.COBBLESTONE, 64)) && bag.add(new ItemStack(Items.STONE, 64))
                && bag.add(new ItemStack(Items.SAND, 64)) && bag.add(new ItemStack(Items.SAND, 64)), "Unstocked mason");
        stocked++;
    }

    boolean permits(String id) { return allowed.contains(id); }
    void record(String id) { if (permits(id)) placed.merge(id, 1, Integer::sum); }

    private int held(MinecraftServer server, Item item) {
        return server.getPlayerList().getPlayers().stream().mapToInt(p -> p.getInventory().countItem(item)).sum();
    }

    private int paid(MinecraftServer server, String base, Item stairs, Item slab) {
        int cut = placed.getOrDefault(base + "_stairs", 0) + held(server, stairs);
        int thin = placed.getOrDefault(base + "_slab", 0) + held(server, slab);
        check(cut % 4 == 0 && thin % 6 == 0, "Partial " + base + " output batch");
        return cut / 4 * 6 + thin / 6 * 3;
    }

    void verify(MinecraftServer server, boolean sandFinish, BlockPos origin) {
        check(stocked == 2, "Expected two stocked masons");
        int cobble = placed.getOrDefault("cobblestone", 0) + held(server, Items.COBBLESTONE)
                + paid(server, "cobblestone", Items.COBBLESTONE_STAIRS, Items.COBBLESTONE_SLAB);
        int bricks = placed.getOrDefault("stone_bricks", 0) + held(server, Items.STONE_BRICKS)
                + paid(server, "stone_brick", Items.STONE_BRICK_STAIRS, Items.STONE_BRICK_SLAB);
        int sandstone = placed.getOrDefault("sandstone", 0) + held(server, Items.SANDSTONE)
                + paid(server, "sandstone", Items.SANDSTONE_STAIRS, Items.SANDSTONE_SLAB);
        check(cobble == 128 && bricks % 4 == 0 && bricks + held(server, Items.STONE) == 128
                && sandstone * 4 + held(server, Items.SAND) == 256, "Masonry inventory mismatch " + placed);
        check(placed.keySet().containsAll(Set.of(sandFinish ? "sandstone" : "stone_bricks", "stone_brick_stairs", "stone_brick_slab",
                "cobblestone", "cobblestone_stairs", "cobblestone_slab")), "Missing a paid Studio course " + placed);
        var world = server.overworld();
        var queue = new java.util.ArrayDeque<BlockPos>();
        var room = new java.util.HashSet<BlockPos>();
        queue.add(origin.offset(5, 0, 1));
        while (!queue.isEmpty()) {
            var p = queue.remove();
            var state = world.getBlockState(p);
            if (!state.isAir() && !state.is(Blocks.TORCH) || !room.add(p)) continue;
            check(p.getX() > origin.getX() && p.getX() < origin.getX() + 10 && p.getZ() > origin.getZ()
                    && p.getZ() < origin.getZ() + 6, "Unenclosed work area");
            check(world.getBlockState(p.below()).is(Blocks.BIRCH_PLANKS), "Unfinished floor below " + p);
            for (var dir : Direction.Plane.HORIZONTAL) queue.add(p.relative(dir));
        }
        check(room.size() >= 30 && world.getBlockState(origin.offset(5, -1, -1)).is(Blocks.GRASS_BLOCK),
                "Floor incomplete or spilled into the yard");
        LoggerFactory.getLogger("olympus-test").info("STUDIO_FLOOR verified={} yardUntouched=true", room.size());
        LoggerFactory.getLogger("olympus-test").info("STUDIO_MASONRY stocked={} placed={} craftedBricks={}",
                stocked, placed, bricks);
    }
}
