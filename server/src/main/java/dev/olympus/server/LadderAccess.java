package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Reach the three-block shaft from the unfinished side of a watchtower and use the real ladder. */
final class LadderAccess extends JobSteps {
    private final Tasks tasks;
    private final BuildLayout layout;
    private final BlockPos origin;
    private final Consumer<Blueprint.Block> verified;
    private final Direction backing;
    private final BlockPos base;
    private int stage;
    private Blueprint.Block pending;

    LadderAccess(Tasks tasks, BuildLayout layout, BlockPos origin, Consumer<Blueprint.Block> verified) {
        this.tasks = tasks;
        this.layout = layout;
        this.origin = origin;
        this.verified = verified;
        var wall = SiteSurvey.at(origin, layout, 5, 0, 0);
        base = SiteSurvey.at(origin, layout, 5, 0, 1);
        backing = Direction.getApproximateNearest(wall.getX() - base.getX(), 0, wall.getZ() - base.getZ());
    }

    @Override String name() { return "installing lookout ladder"; }

    @Override Skill next(EntityPlayerMPFake player) {
        return switch (stage++) {
            case 0 -> new Walk(SiteSurvey.at(origin, layout, 6, 0, -1), 0.24);
            case 1 -> new Walk(SiteSurvey.at(origin, layout, 6, 0, 2), 0.24);
            case 2 -> new Walk(SiteSurvey.at(origin, layout, 5, 0, 2), 0.15);
            case 3, 4, 5 -> {
                int height = 6 - stage;
                pending = layout.world(new Blueprint.Block(5, height, 1, "ladder", Blueprint.Role.LADDER));
                yield tasks.place("ladder", base.above(height)).ladder(backing);
            }
            case 6 -> new Climb(base, backing, 3);
            default -> null;
        };
    }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        if (child instanceof Place) verified.accept(pending);
    }

    /** Forward pressure on the wall is sufficient for vanilla ladder movement. */
    static final class Climb implements Skill {
        private final BlockPos base;
        private final Direction backing;
        private final BlockPos lip;
        private final int height;
        private int ticks;

        Climb(BlockPos base, Direction backing, int height) {
            if (height != 2 && height != 3) throw new IllegalArgumentException("Unsupported ladder height");
            this.base = base;
            this.backing = backing;
            this.height = height;
            lip = base.relative(backing).above(height);
        }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            stop(player);
            if (++ticks > 55 || player.getHealth() <= 6 || player.isInLiquid() || player.isOnFire()
                    || player.isPassenger() || player.isSleeping() || !MenuActions.canUseMenu(player)
                    || !Protection.permits(player, lip) || !Protection.permits(player, lip.above())) return Outcome.FAILED;
            if (ticks == 1) {
                for (int y = 0; y < height; y++) {
                    var rung = base.above(y);
                    // At the foot of the ladder a ray through the wall center crosses the
                    // middle rung first. Aim just inside the actual front face of each rung.
                    var face=Vec3.atCenterOf(rung).add(backing.getUnitVec3().scale(0.32));
                    if (!Protection.permits(player, rung)
                            || !Sight.hits(Sight.ray(player, face), rung)
                            && !Sight.hits(Sight.ray(player, Vec3.atCenterOf(rung.relative(backing))), rung)) return Outcome.FAILED;
                    var state = player.level().getBlockState(rung);
                    if (!state.is(Blocks.LADDER) || state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                            != backing.getOpposite() || !state.getFluidState().isEmpty()) return Outcome.FAILED;
                }
            }
            var delta = Vec3.atBottomCenterOf(lip).subtract(player.position());
            if (player.onGround() && player.blockPosition().equals(lip) && delta.horizontalDistance() < 0.28) {
                Olympus.LOG.info("event=ladder_climbed agent={} height={}", player.getGameProfile().name(), height);
                return Outcome.SUCCESS;
            }
            if (delta.horizontalDistance() > 2.4 || delta.y < -0.3 || delta.y > 3.01) return Outcome.FAILED;
            if (delta.y <= 1.3) {
                var terrain = new NavigationTerrain(player);
                var center = Vec3.atBottomCenterOf(lip);
                var hit = Sight.ray(player, center.add(0, -0.02, 0));
                if (!Sight.hits(hit, lip.below()) || hit.getDirection() != Direction.UP
                        || !terrain.clear(center.x, center.y + 0.2, center.z)
                        || !terrain.clear(center.x, center.y + 1.8, center.z)) return Outcome.FAILED;
            }
            Navigator.steer(player, delta, true);
            return Outcome.RUNNING;
        }

        @Override public String detail() { return height == 2 ? "climbing to the balcony" : "climbing to the roof"; }
        @Override public void stop(EntityPlayerMPFake player) { Survival.inputs(player).stopMovement(); }
    }
}
