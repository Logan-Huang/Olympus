package dev.olympus.smoke;

import carpet.fakes.ServerPlayerInterface;
import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Runs only after the restart assertions against the disposable test world. */
final class InteractionProbe {
    private final Vec3 start;
    private final BlockPos danger;
    private final BlockPos log;
    private int ticks;
    private int broken;

    InteractionProbe(ServerPlayer atlas) {
        start = atlas.position();
        danger = atlas.blockPosition().east().below();
        log = atlas.blockPosition().east(2);
    }

    boolean tick(ServerPlayer atlas, Consumer<String> command) {
        var level = atlas.level();
        var input = ((ServerPlayerInterface) atlas).getActionPack();
        ticks++;
        if (ticks == 5) {
            check(level.setBlockAndUpdate(danger, Blocks.MAGMA_BLOCK.defaultBlockState()), "Magma fixture");
            command.accept("follow Atlas QA.Observer");
        }
        if (ticks == 20) {
            check(atlas.position().distanceTo(start) < 0.1, "Walked onto unsafe footing");
            check(level.setBlockAndUpdate(danger, Blocks.GRASS_BLOCK.defaultBlockState()), "Restore footing");
        }
        if (ticks == 30) {
            check(atlas.position().distanceTo(start) < 0.1, "Unsafe follow was not cancelled");
            check(level.setBlockAndUpdate(log, Blocks.OAK_LOG.defaultBlockState()), "Log fixture");
            check(atlas.getMainHandItem().isEmpty(), "Expected bare hands");
            input.lookAt(Vec3.atCenterOf(log)).start(ActionType.ATTACK, Action.continuous());
        }
        if (ticks > 30 && broken == 0 && level.getBlockState(log).isAir()) {
            check(ticks - 30 >= 60, "Log broke faster than bare-handed survival");
            input.stopAll();
            broken = ticks;
        }
        if (broken > 0 && ticks == broken + 15) command.accept("follow Atlas QA.Observer");
        if (ticks >= 200) {
            var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(log).inflate(8)).stream()
                    .map(item -> item.getItem() + " at " + item.position()).toList();
            throw new AssertionError("Interaction timeout, log broken at " + broken + " from " + start
                    + " now " + atlas.position() + " logs=" + atlas.getInventory().countItem(Items.OAK_LOG)
                    + " drops=" + drops);
        }
        return broken > 0 && atlas.getInventory().countItem(Items.OAK_LOG) == 8;
    }
}
