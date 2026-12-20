package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Short level drift at debris depths. Work strictly from exposed faces, never excavate the floor. */
final class NetherMine extends JobSteps {
    private static final int RANGE = 24;
    private final Claims claims;
    private final BlockPos home;
    private final int target;
    private Direction forward;
    private int distance;
    private int pause;
    private boolean ore;
    private boolean returning;
    private String reason;

    NetherMine(Claims claims, BlockPos home, int target) {
        this.claims = claims;
        this.home = home.immutable();
        this.target = target;
    }

    @Override String name() {
        return (returning ? "returning from Nether mine" : "prospecting at Y " + home.getY()) + " · " + distance + "m";
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (pause > 0) { pause--; return Outcome.RUNNING; }
        return super.tick(p);
    }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        if (child instanceof Excavate) pause = ore ? 14 : 3;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || !p.onGround() || p.level().dimension() != Level.NETHER
                || p.getBlockY() != home.getY() || home.getY() < 8 || home.getY() > 23)
            return fail("need a level Nether workface at Y 8 to 23");
        var here = p.blockPosition();
        distance = home.distManhattan(here);
        boolean complete = Progression.count(p, Items.ANCIENT_DEBRIS) >= target;
        if (returning) {
            if (distance > 0) return fail("could not return to the workshop");
            return complete ? null : fail(reason);
        }
        if (complete) return distance == 0 ? null : back("lost collected debris");
        if (distance >= RANGE) return back("finished a 24-block branch without enough debris");
        if (p.getHealth() <= 10 || p.getFoodData().getFoodLevel() < 7 || p.getInventory().getFreeSlot() < 0)
            return back("need food, health and pack space");
        int pick = Excavate.pick(p, Blocks.ANCIENT_DEBRIS.defaultBlockState());
        if (pick < 0) return back("need a diamond or netherite pickaxe");
        var tool = p.getInventory().getItem(pick);
        if (tool.getMaxDamage() - tool.getDamageValue() < 10) return back("pickaxe almost worn out");
        if (forward == null) {
            var look = p.getDirection();
            for (var dir : new Direction[]{look, look.getClockWise(), look.getCounterClockWise(), look.getOpposite()}) {
                var head = here.relative(dir).above();
                if (usable(p, head) && Sight.sees(p, head)) {
                    var face = p.level().getBlockState(head);
                    if (face.is(Blocks.NETHERRACK) || face.is(Blocks.ANCIENT_DEBRIS)) { forward = dir; break; }
                }
            }
            if (forward == null) return fail("need a nearby solid netherrack face");
        }
        if (!home.relative(forward, distance).equals(here)) return fail("left the marked return route");
        for (var dir : new Direction[]{forward.getClockWise(), forward.getCounterClockWise()}) {
            for (int y = 1; y >= 0; y--) {
                var side = here.relative(dir).above(y);
                if (!usable(p, side) || !Sight.sees(p, side)) continue;
                var state = p.level().getBlockState(side);
                if (!state.is(Blocks.ANCIENT_DEBRIS)) continue;
                ore = true;
                return Excavate.debris(claims, side, state);
            }
        }
        var next = here.relative(forward);
        for (int y = 1; y >= 0; y--) {
            var targetPos = next.above(y);
            if (!usable(p, targetPos)) return back("protected face");
            var hit = Sight.ray(p, Vec3.atCenterOf(targetPos));
            if (hit == null) return back("unloaded face");
            if (hit.getType() == HitResult.Type.MISS) {
                if (p.level().getBlockState(targetPos).isAir()) continue;
                return back("fluid or obstruction");
            }
            if (!Sight.hits(hit, targetPos)) return back("lost sight of the advancing face");
            var state = p.level().getBlockState(targetPos);
            ore = state.is(Blocks.ANCIENT_DEBRIS);
            if (ore) return Excavate.debris(claims, targetPos, state);
            if (!state.is(Blocks.NETHERRACK)) return back("end of the netherrack face");
            return Excavate.tunnel(claims, targetPos, state);
        }
        var landing = new NavigationTerrain(p).at(new NavigationRoute.Cell(next.getX(), next.getZ()));
        if (!landing.usable() || landing.y() != home.getY()) return back("unsafe step");
        return new Walk(next, 0.32, true);
    }

    private Skill back(String cause) {
        reason = cause;
        returning = true;
        if (distance == 0) return fail(cause);
        return new Walk(home, 0.42, true);
    }

    private boolean usable(EntityPlayerMPFake p, BlockPos pos) {
        return Protection.permits(p, pos) && !claims.inYard(pos) && !claims.building(pos);
    }
}
