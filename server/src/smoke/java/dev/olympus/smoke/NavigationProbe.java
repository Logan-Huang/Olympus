package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated terrain and a movable test observer. Only the follow command moves Atlas. */
final class NavigationProbe {
    private enum Stage { FENCE, PLATFORM, DESCEND, LOSE_TARGET }

    private final ServerPlayer observer;
    private Vec3 previous;
    private BlockPos origin;
    private Stage stage = Stage.FENCE;
    private int ticks;
    private int elapsed;
    private double detour;
    private double peak;
    private Vec3 stopped;

    NavigationProbe(ServerPlayer atlas, ServerPlayer observer) {
        this.observer = observer;
        previous = atlas.position();
    }

    boolean tick(ServerPlayer atlas, Consumer<String> command) {
        check(++ticks < 320, "Navigation stalled in " + stage + " at " + atlas.position() + " from " + origin);
        check(atlas.position().distanceTo(previous) < 0.55, "Non-physical displacement in route");
        previous = atlas.position();
        var level = atlas.level();
        elapsed++;
        switch (stage) {
            case FENCE -> {
                if (elapsed == 1) command.accept("stop Atlas");
                if (elapsed < 15) return false;
                if (elapsed == 15) {
                    origin = atlas.blockPosition();
                    // A fence is too high to jump but low enough to see the observer beyond it.
                    level.setBlockAndUpdate(origin.east(3), Blocks.OAK_FENCE.defaultBlockState());
                    observer.snapTo(Vec3.atBottomCenterOf(origin.east(9)), 0, 0);
                    command.accept("follow Atlas QA.Observer");
                }
                detour = Math.max(detour, Math.abs(atlas.getZ() - origin.getZ() - 0.5));
                if (atlas.distanceTo(observer) > 2.5) return false;
                check(detour > 0.7, "No detour around fence");
                command.accept("stop Atlas");
                stage = Stage.PLATFORM;
                elapsed = 0;
            }
            case PLATFORM -> {
                if (elapsed < 15) return false;
                if (elapsed == 15) {
                    origin = atlas.blockPosition();
                    for (var floor : BlockPos.betweenClosed(origin.east(3).north(4), origin.east(11).south(4))) {
                        level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                    }
                    observer.snapTo(Vec3.atBottomCenterOf(origin.east(9).above()), 0, 0);
                    command.accept("follow Atlas QA.Observer");
                }
                peak = Math.max(peak, atlas.getY() - origin.getY());
                if (atlas.distanceTo(observer) > 2.5 || !atlas.onGround()) return false;
                check(peak > 1.1 && atlas.getY() == origin.getY() + 1, "No ordinary jump onto platform");
                // Change the destination without issuing a new command.
                observer.snapTo(Vec3.atBottomCenterOf(origin.east(18)), 0, 0);
                stage = Stage.DESCEND;
            }
            case DESCEND -> {
                if (atlas.distanceTo(observer) > 2.5 || !atlas.onGround()) return false;
                check(atlas.getY() == origin.getY(), "No descent from platform");
                origin = atlas.blockPosition();
                observer.snapTo(Vec3.atBottomCenterOf(origin.east(9)), 0, 0);
                stage = Stage.LOSE_TARGET;
                elapsed = 0;
            }
            case LOSE_TARGET -> {
                var screen = origin.east(5).above();
                if (elapsed == 10) {
                    check(atlas.getX() > origin.getX() + 1, "Did not track moving target");
                    level.setBlockAndUpdate(screen, Blocks.STONE.defaultBlockState());
                    check(!atlas.hasLineOfSight(observer), "Fixture failed to occlude observer");
                }
                if (elapsed == 25) {
                    stopped = atlas.position();
                    level.setBlockAndUpdate(screen, Blocks.AIR.defaultBlockState());
                    check(atlas.hasLineOfSight(observer), "Observer still hidden");
                }
                if (elapsed < 40) return false;
                check(atlas.position().distanceTo(stopped) < 0.05 && atlas.distanceTo(observer) > 4,
                        "Continued following after losing sight of target");
                LoggerFactory.getLogger("olympus-test").info(
                        "NAVIGATION detour={} jumpHeight={} descended=true lostTarget=true ticks={}", detour, peak, ticks);
                return true;
            }
        }
        return false;
    }
}
