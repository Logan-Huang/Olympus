package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;

/** The crew may interact only with its own witnessed, still-loaded delivery chests. */
final class DeliveryStore {
    private final LinkedHashMap<GlobalPos, WeakReference<ChestBlockEntity>> boxes = new LinkedHashMap<>();

    private boolean visible(EntityPlayerMPFake p, BlockPos pos) {
        if (!Protection.permits(p, pos) || !Sight.sees(p, pos)) return false;
        var block = p.level().getBlockState(pos);
        return block.is(Blocks.CHEST) && block.getValue(ChestBlock.TYPE) == ChestType.SINGLE;
    }

    boolean remember(EntityPlayerMPFake p, BlockPos pos) {
        if (!visible(p, pos) || !(p.level().getBlockEntity(pos) instanceof ChestBlockEntity chest)) return false;
        boxes.putLast(GlobalPos.of(p.level().dimension(), pos.immutable()), new WeakReference<>(chest));
        if (boxes.size() > 16) boxes.pollFirstEntry();
        return true;
    }

    boolean owns(EntityPlayerMPFake p, BlockPos pos) {
        var reference = boxes.get(GlobalPos.of(p.level().dimension(), pos));
        if (reference == null) return false;
        var placed = reference.get();
        return placed != null && !placed.isRemoved() && visible(p, pos) && p.level().getBlockEntity(pos) == placed;
    }

    BlockPos nearby(EntityPlayerMPFake p) {
        BlockPos nearest = null;
        double best = 16 * 16;
        for (var box : boxes.keySet()) {
            if (box.dimension() != p.level().dimension()) continue;
            double d = box.pos().distSqr(p.blockPosition());
            if (d < best && owns(p, box.pos())) {
                nearest = box.pos();
                best = d;
            }
        }
        return nearest;
    }

    Skill sort(Tasks tasks, EntityPlayerMPFake p) {
        var box = nearby(p);
        if (box == null) throw new IllegalStateException("No visible crew delivery chest from this session.");
        return new AtBlock(tasks.claims(), box, new SortItems(this, box, tasks.storage()));
    }
}
