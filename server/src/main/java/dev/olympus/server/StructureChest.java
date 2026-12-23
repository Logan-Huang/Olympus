package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/** Recheck ownership and sight before the ordinary chest interaction. */
final class StructureChest {
    static StructureLoot visible(EntityPlayerMPFake p, BlockPos pos) {
        if (p.level() != p.level().getServer().overworld() || !Protection.permits(p, pos) || !Sight.sees(p, pos))
            return null;
        return observed(p, pos, p.level().getBlockState(pos));
    }

    /** Called only with a real first-hit surface from FieldOfView or visible(). */
    static StructureLoot observed(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                || !(p.level().getBlockEntity(pos) instanceof ChestBlockEntity box) || box.hasCustomName()) return null;
        var key = box.getLootTable();
        return key == null ? null : StructureLoot.table(key.identifier().getNamespace(), key.identifier().getPath());
    }

    /** A digger can hand off to this action only once the chest has actually been uncovered. */
    static Skill plan(StructureLoot source, EntityPlayerMPFake p, Tasks tasks, BlockPos pos) {
        if (!VillageFinds.ready(p, tasks) || !VillageFinds.allowed(p, tasks.claims(), pos) || visible(p, pos) != source
                || source == StructureLoot.DESERT_PYRAMID && !p.isWithinBlockInteractionRange(pos, 0)) return null;
        var job = new VillageSupplies(tasks, pos, source);
        return tasks.claims().acquire(p, pos, job) ? job : null;
    }
}
