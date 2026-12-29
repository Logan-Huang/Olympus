package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/** A last way off a solitary shelf. This is never an edge of the normal route graph. */
final class ShelfDescent implements Skill {
    private static final java.util.Map<EntityPlayerMPFake, Integer> cooldown = new java.util.WeakHashMap<>();
    private final BlockPos from, landing;
    private final Direction side;
    private boolean falling, peeking, crown;
    /** From the top of a wall: a floor will do, and there has to be room for the head on the way over the edge. */
    private boolean wall;
    /** Down a bank in open country. There has to be a way on from the foot of it. */
    private boolean bank;
    /** Health that has to be left after a step off a house. */
    private int least = StuckUp.LEFT;
    private int ticks;
    /** The height that the feet stand at. On the lower half of a stair that is half a block over the cell. */
    private final double feet;
    /** It came to nothing, and not because there was no ground to be seen over the edge. */
    private boolean refused;

    private ShelfDescent(BlockPos from, Direction side, int drop) { this(from, side, drop, from.getY()); }

    private ShelfDescent(BlockPos from, Direction side, int drop, double feet) {
        this.feet = feet;
        this.from = from;
        this.side = side;
        landing = from.relative(side).below(drop);
    }

    /** A hungry patient can be stranded on a crown with no one-step exit.
     * Only step onto visible earth within the player's damage-free distance.
     * Never use the protected-spawn fallback or peek over an unseen edge. */
    static ShelfDescent fromCrown(EntityPlayerMPFake p) {
        if (!p.onGround() || p.isInLiquid() || p.isOnFire() || p.hurtTime > 0 || p.isCrouching()
                || p.isUsingItem() || p.isSprinting() || p.getY() != p.getBlockY()
                || p.getDeltaMovement().horizontalDistance() > .13) return null;
        var start = p.blockPosition().immutable();
        var terrain = new NavigationTerrain(p, true).surfaceTrip();
        var here = new NavigationRoute.Cell(start.getX(), start.getZ());
        var footing = terrain.at(here);
        if (!footing.level(p.getY()) || !terrain.leaves(here)) return null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var adjacent = start.relative(side);
            var ground = terrain.at(new NavigationRoute.Cell(adjacent.getX(), adjacent.getZ()));
            if (!ground.dropClear() || !ground.reachableFrom(footing, ground.y())) continue;
            int drop = (int)(footing.y() - ground.y());
            if (drop >= 2 && drop <= 3 && ground.level(start.getY() - drop)
                    && terrain.landing(adjacent.below(drop), side)) return new ShelfDescent(start, side, drop);
        }
        return null;
    }

    static ShelfDescent find(EntityPlayerMPFake p, Vec3 goal) {
        if (!p.onGround() || !Farm.ready(p) || p.isCrouching() || p.isUsingItem() || p.hurtTime > 0
                || p.getDeltaMovement().horizontalDistance() > .025
                || p.level() != p.level().getServer().overworld()) return null;
        var start = p.blockPosition().immutable();
        var terrain = new NavigationTerrain(p, true).surfaceTrip();
        var here = new NavigationRoute.Cell(start.getX(), start.getZ());
        var footing = terrain.at(here);
        if (!footing.level(start.getY()) || terrain.leaves(here)) return null;
        var directions = new java.util.ArrayList<Direction>();
        Direction.Plane.HORIZONTAL.forEach(directions::add);
        var bearing = goal.subtract(p.position());
        directions.sort(java.util.Comparator.comparingDouble(dir -> -bearing.dot(dir.getUnitVec3())));
        ShelfDescent safe = null;
        for (var side : directions) {
            var pos = start.relative(side);
            var ground = terrain.at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            if (!ground.reachableFrom(footing, ground.y())) continue;
            double drop = footing.y() - ground.y();
            if (drop <= 1 || !ground.dropClear()) return null;
            if (drop != (int)drop || !terrain.landing(pos.below((int)drop), side)) return null;
            if (safe == null) safe = new ShelfDescent(start, side, (int)drop);
        }
        if (safe != null) return safe;
        // A spawn-protected shelf cannot be cut or pillared. Only accept a single point
        // of potential fall damage with a substantial reserve and no cheaper escape.
        if (Protection.permits(p, start) && (!p.getInventory().isEmpty() || diggable(p))
                || !fit(p)
                || cooldown.getOrDefault(p, 0) > p.level().getServer().getTickCount()) return null;
        for (var side : directions) {
            var step = new ShelfDescent(start, side, 4);
            if (terrain.landing(step.landing, side)) return step;
        }
        // From the middle of a full block the lip can hide a safe landing.
        // Approach that lip within the support cell, then make a fresh observation.
        for (var side : directions) {
            // We just checked the landing from our current position. Repeating a
            // peek at that same lip cannot reveal anything on the next walk.
            if (atLip(p, start, side)) continue;
            var ledge = Vec3.atCenterOf(start.relative(side)).add(side.getUnitVec3().scale(.45));
            if (!terrain.clear(ledge.x, ledge.y - 2, ledge.z)
                    || !terrain.clear(ledge.x, ledge.y, ledge.z)
                    || !terrain.clear(ledge.x, ledge.y + 1, ledge.z)) continue;
            var step = new ShelfDescent(start, side, 4);
            step.peeking = true;
            return step;
        }
        return null;
    }

    /**
     * Off the edge of a tree crown, onto solid ground four or five blocks down. Only for a healthy resident with no
     * lower tread in reach, and not from a bare trunk, which can be cut down underfoot without a scratch. The landing is
     * seen from the lip before the step, as {@link #find} does for a shelf.
     */
    static ShelfDescent offCrown(EntityPlayerMPFake p, java.util.Set<BlockPos> tried) { return offCrown(p, tried, 4, 5); }

    /**
     * The same over a longer drop, for whoever has found no cheaper way off. Nine blocks cost six of twenty health, so it
     * takes nearly full health to try.
     */
    static ShelfDescent offCrown(EntityPlayerMPFake p, java.util.Set<BlockPos> tried, int least, int most) {
        return TreeDescent.crowned(p) ? over(p, tried, least, most, false, drop -> StuckUp.LEFT) : null;
    }

    /**
     * The same from the top of a wall or out of a window, into the house or out of it, onto whatever floor there is. For
     * whoever has looked for another way and found none: four to nine blocks, see {@link #bears}. So much health has to be {@code left}.
     */
    static ShelfDescent offHouse(EntityPlayerMPFake p, java.util.Set<BlockPos> tried, int left) { return over(p, tried, 4, 9, true, drop -> left); }

    /** Blocks that a builder steps off a house at the most, and the health and food for that. It costs four of twenty, and the food heals those. */
    static final int LEAP = 7, SOUND = 16, FED = 18, EATS = 12;

    /**
     * The deepest step for whoever has found no other way after ten seconds. An eave eight blocks over the yard was one block too high for good: in the lab
     * somebody stood on one for 3,400 ticks with the last logs, without earth, and 22 mates waited below. Twelve health are left after that one, too.
     */
    static final int LAST_LEAP = 9;

    /** @param coming a mate brings something over, which may be the earth for the way down */
    static int deepest(int waited, boolean coming) { return waited >= StuckUp.PATIENCE && !coming ? LAST_LEAP : LEAP; }

    /** What has to be left. Deeper than usual nobody goes below twelve, however long the wait. */
    static int left(int drop, int waited) { return drop > LEAP ? StuckUp.LEFT : StuckUp.left(waited); }

    /** The same for the crew while it builds. Two lodges of the 25th cost it twenty-seven and thirty health, with drops of nine blocks. */
    static ShelfDescent offSite(EntityPlayerMPFake p, java.util.Set<BlockPos> tried, boolean threat, int waited, boolean coming) {
        return leaps(p.getHealth(), p.getFoodData().getFoodLevel(), threat, waited) ? over(p, tried, 4, deepest(waited, coming), true, drop -> left(drop, waited)) : null;
    }

    /**
     * Whoever may not waits for earth or a step, but not for good: with 17 food nobody eats, and nobody heals either.
     * @param threat a monster in sight, @param waited ticks for which it has looked for another way
     */
    static boolean leaps(double health, int food, boolean threat, int waited) {
        return !threat && (health >= SOUND && food >= FED || waited >= StuckUp.PATIENCE && food >= EATS);
    }

    /** How deep a bank somebody steps down who would else walk round it, and how much of the way has to lead toward the goal: 70 degrees to either side. */
    private static final int STEP = 4, BANK = 5;
    private static final double AHEAD = .35;

    /**
     * Down a bank of four or five blocks on the side of the goal, onto natural ground, for whoever is walking round it. It costs one or two of twenty health, and only
     * somebody with eighteen goes, see {@link #fit}. The landing is seen from the lip before the step.
     * @param lowest no landing lies lower, @param peeked cells over an edge that this walk has looked down from already
     */
    static ShelfDescent offBank(EntityPlayerMPFake p, Vec3 goal, int lowest, java.util.Set<BlockPos> peeked) {
        if (!p.onGround() || !Farm.ready(p) || p.isCrouching() || p.isUsingItem() || p.hurtTime > 0 || !fit(p, BANK)) return null;
        var start = p.blockPosition().immutable();
        var under = p.level().getBlockState(start.below());
        if (p.getY() != start.getY() || !Excavate.soil(under) && !Excavate.stairRock(under)) return null;
        var bearing = goal.subtract(p.position()).horizontal().normalize();
        var sides = Direction.Plane.HORIZONTAL.stream().filter(side -> bearing.dot(side.getUnitVec3()) >= AHEAD).toList();
        var terrain = new NavigationTerrain(p, true).surfaceTrip();
        for (var side : sides) for (int drop = STEP; drop <= BANK && start.getY() - drop >= lowest; drop++) {
            var step = new ShelfDescent(start, side, drop);
            step.crown = step.bank = true;
            if (terrain.landing(step.landing, side, step.height(), false)) return step;
        }
        // The lip hides what lies right below it. Whoever stands at it already has looked.
        if (start.getY() - STEP >= lowest) for (var side : sides) {
            if (atLip(p, start, side) || peeked.contains(start.relative(side))) continue;
            var ledge = Vec3.atCenterOf(start.relative(side)).add(side.getUnitVec3().scale(.45));
            boolean open = true;
            for (int down = STEP - 1; down >= -1 && open; down--) open = terrain.clear(ledge.x, ledge.y - down, ledge.z);
            if (!open) continue;
            var step = new ShelfDescent(start, side, STEP);
            step.crown = step.bank = step.peeking = true;
            return step;
        }
        return null;
    }

    private static ShelfDescent over(EntityPlayerMPFake p, java.util.Set<BlockPos> tried, int least, int most, boolean wall, java.util.function.IntUnaryOperator left) {
        if (!wall && most > DEEP && p.getHealth() < 19) return null;
        if (!p.onGround() || !Farm.ready(p) || p.isCrouching() || p.isUsingItem() || p.hurtTime > 0) return null;
        var start = wall ? stand(p) : p.blockPosition().immutable();
        // With the middle of the body over the edge already there is one way left, and the look down from there is as good as it gets.
        boolean over = !start.equals(p.blockPosition());
        var terrain = new NavigationTerrain(p, true).surfaceTrip();
        for (int drop = least; drop <= most; drop++) for (var side : Direction.Plane.HORIZONTAL) {
            if (over && out(p, start, side) < .5) continue;
            var step = new ShelfDescent(start, side, drop, wall ? p.getY() : start.getY());
            step.crown = true;
            step.wall = wall;
            step.least = left.applyAsInt(step.fall());
            if (tried.contains(step.landing) || !step.fits(p)) continue;
            if (terrain.landing(step.landing, side, step.height(), wall)) return step;
            if (over) continue;
            // From the middle of the leaf its own edge can hide the ground. Look from the lip, then decide.
            var ledge = Vec3.atCenterOf(start.relative(side)).add(side.getUnitVec3().scale(.45));
            if (!terrain.clear(ledge.x, ledge.y - 2, ledge.z) || !terrain.clear(ledge.x, ledge.y - 1, ledge.z)
                    || !terrain.clear(ledge.x, ledge.y, ledge.z) || !terrain.clear(ledge.x, ledge.y + 1, ledge.z)) continue;
            step.peeking = true;
            return step;
        }
        return null;
    }

    /** Whether somebody on a house has only come down from the upper half of a stair to the lower one. */
    static boolean steps(double down, boolean wall) { return wall && down > 0 && down < .6; }

    BlockPos landing() { return landing; }
    BlockPos from() { return from; }
    /** It goes to the edge first and looks. */
    boolean peeks() { return peeking; }
    /** The cell right over the edge. */
    BlockPos over() { return from.relative(side); }

    /** Whether it did not go for another reason than that nobody saw any ground from the edge. The next try from there would end the same way. */
    boolean refused() { return refused; }

    /** The cell on the block that carries this body. Somebody who was pushed or stopped short may stand with the middle over the edge of it. */
    static BlockPos stand(EntityPlayerMPFake p) {
        var cell = Foothold.under(p.level(), p.position());
        return (cell == null ? p.blockPosition() : cell).immutable();
    }

    /** Blocks that somebody with the feet at this height falls to the landing, a half as a whole one. */
    static int fall(double feet, int landing) { return (int) Math.ceil(feet - landing - .01); }

    private int fall() { return fall(feet, landing.getY()); }

    private int height() { return wall ? fall() + 2 : Math.max(6, fall()); }

    private static boolean atLip(EntityPlayerMPFake p, BlockPos start, Direction side) { return out(p, start, side) >= .20; }

    /** How far from the middle of the block toward that side the body stands. Nobody falls before .8. */
    private static double out(EntityPlayerMPFake p, BlockPos start, Direction side) {
        return p.position().subtract(Vec3.atBottomCenterOf(start)).dot(side.getUnitVec3());
    }

    /** Past this drop the edge of the block hides the ground from anybody who stands further in than .38. */
    private static final int DEEP = 5;
    private boolean deep() { return fall() > DEEP; }

    private static boolean diggable(EntityPlayerMPFake p) {
        for (var dir : Direction.Plane.HORIZONTAL) {
            var beside = p.blockPosition().relative(dir).above();
            if (Protection.permits(p, beside) && Sight.sees(p, beside)
                    && Excavate.soil(p.level().getBlockState(beside))) return true;
        }
        return false;
    }

    private static boolean fit(EntityPlayerMPFake p) { return fit(p, 4); }

    static boolean fit(EntityPlayerMPFake p, int drop) {
        return damage(p, drop) <= drop - 3 && p.getHealth() >= 18 && p.getFoodData().getFoodLevel() >= 12;
    }

    private static double damage(EntityPlayerMPFake p, int drop) {
        return Math.ceil(Math.max(0, drop - p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE)) * p.getAttributeValue(Attributes.FALL_DAMAGE_MULTIPLIER));
    }

    /**
     * Whether somebody up on a house takes this drop. The wait up there heals nobody: after one such step health is at
     * sixteen or eighteen, it only comes back with eighteen food, and nobody eats at seventeen. A builder with the last
     * doors stood in a gable for 5,700 ticks for that. Those who have eaten lately and keep enough health go.
     */
    static boolean bears(double health, int food, double damage, int drop, int left) {
        return damage <= drop - 3 && health - damage >= left && food >= 12;
    }

    private boolean fits(EntityPlayerMPFake p) {
        int drop = fall();
        return wall ? bears(p.getHealth(), p.getFoodData().getFoodLevel(), damage(p, drop), drop, least) : fit(p, drop);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > (deep() ? 90 : 40) || !p.isAlive() || p.isInLiquid() || p.isOnFire()) return staysUp(p, "too slow, in the water or on fire");
        if (p.onGround() && falling) {
            if (!landing.equals(p.blockPosition())) return staysUp(p, "came down beside it");
            Olympus.LOG.info("event=shelf_landing agent={} descent={} hp={}",
                    p.getScoreboardName(), from.getY() - landing.getY(), p.getHealth());
            return Outcome.SUCCESS;
        }
        var target = Vec3.atBottomCenterOf(landing);
        var delta = target.subtract(p.position());
        // Looking over the edge from the upper half of a stair, the body drops onto the lower one first. That is no fall yet.
        if (!p.onGround() && !steps(feet - p.getY(), wall)) falling = true;
        if (!falling) {
            Survival.inputs(p).stopMovement();
            if (p.hurtTime > 0 || p.isCrouching() || p.isUsingItem() || Math.abs(p.getY() - feet) > .01 && !steps(feet - p.getY(), wall)
                    || fall() <= 3 && fall() > p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE)
                    || fall() >= 4 && !fits(p)) return staysUp(p, "not fit for it");
            if (!Navigator.face(p, target, Heading.WALK_TURN)) return Outcome.RUNNING;
            if (peeking) {
                if (!p.blockPosition().equals(from) && !(steps(feet - p.getY(), wall) && p.blockPosition().equals(from.below()))) return staysUp(p, "pushed away");
                if (!atLip(p, from, side)) {
                    Survival.inputs(p).setForward(.35F);
                    return Outcome.RUNNING;
                }
                // The last hand's breadth in small steps.
                if (deep() && out(p, from, side) < .38) {
                    Survival.inputs(p).setForward(.15F);
                    return Outcome.RUNNING;
                }
                if (p.getDeltaMovement().horizontalDistance() > .025) return Outcome.RUNNING;
                peeking = false;
            }
            if (!new NavigationTerrain(p, true).landing(landing, side, height(), wall)) {
                staysUp(p, "no clear landing");
                refused = false;
                return Outcome.FAILED;
            }
            // Out of the window and into a shaft would be no gain. Seen from the lip, so only now.
            if ((wall || bank) && !HolePlan.wayOn(new HoleSight(p), HoleSight.at(landing))) return staysUp(p, "no way on from down there");
            if (!crown) cooldown.put(p, p.level().getServer().getTickCount() + 1200);
        }
        // Walk off, never jump. Release before momentum carries us past the landing.
        double forward = delta.dot(side.getUnitVec3());
        double coast = p.getDeltaMovement().dot(side.getUnitVec3()) * (!falling ? 2 : deep() ? 10 : 6);
        Survival.inputs(p).setSprinting(false);
        if (deep() && falling) {
            // A long fall leaves time to drift past. Steer both ways.
            Survival.inputs(p).setStrafing(0).setForward(forward > coast + .1 ? 1 : forward < coast - .1 ? -1 : 0);
            return Outcome.RUNNING;
        }
        Survival.inputs(p).setStrafing(0).setForward(forward > Math.max(.11, coast) ? 1 : 0);
        return Outcome.RUNNING;
    }

    /** Whoever tries again and again and stays up there leaves a trace of why. */
    private Outcome staysUp(EntityPlayerMPFake p, String why) {
        refused = true;
        if (crown) Olympus.LOG.info("event=shelf_left agent={} at={} to={} hp={} ticks={} out={} reason=\"{}\"", p.getScoreboardName(), p.blockPosition().toShortString(),
                landing.toShortString(), p.getHealth(), ticks, String.format(java.util.Locale.ROOT, "%.2f", out(p, from, side)), why);
        return Outcome.FAILED;
    }

    @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
    @Override public String detail() { return "stepping down to " + landing.toShortString(); }
}
