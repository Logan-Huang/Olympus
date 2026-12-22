package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;

/** The tool a builder has to bring before it can clear a block. Wood for one is in most packs, so nobody waits for it. */
final class SiteTools {
    private SiteTools() {}

    /** The cheapest tool for this block, or null when the pack has one, a hand is enough or no cheap tool would do. */
    static String missing(EntityPlayerMPFake p, BlockState state) {
        if (!state.requiresCorrectToolForDrops()) return null;
        int stone = 0;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isCorrectToolForDrops(state) && stack.getMaxDamage() - stack.getDamageValue() > 1) return null;
            if (stack.is(net.minecraft.world.item.Items.COBBLESTONE)) stone += stack.getCount();
        }
        return choose(state.is(BlockTags.MINEABLE_WITH_PICKAXE), state.is(BlockTags.MINEABLE_WITH_SHOVEL),
                state.is(BlockTags.NEEDS_STONE_TOOL), state.is(BlockTags.NEEDS_IRON_TOOL) || state.is(BlockTags.NEEDS_DIAMOND_TOOL), stone);
    }

    static String choose(boolean pickaxe, boolean shovel, boolean needsStone, boolean needsMetal, int stone) {
        if (needsMetal || !pickaxe && !shovel) return null;
        String kind = pickaxe ? "_pickaxe" : "_shovel";
        // A stone head cuts twice as fast and lasts more than twice as long.
        return (needsStone || stone >= 3 ? "stone" : "wooden") + kind;
    }
}
