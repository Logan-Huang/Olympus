package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Follow visible uphill treads. Never use a long-range route that can take us deeper. */
final class CaveAscent extends JobSteps {
    private static final int MAX_RISE = 56;
    private static final int MAX_MINER_RISE = 120;
    private final Tasks tasks;
    private final int targetY;
    private final boolean miner;
    private final int startY;
    private boolean bank;
    private boolean rescue;
    private int lifts, centers;
    private boolean landingAfterLift;
    private boolean haul;
    private final Set<BlockPos> tried = new HashSet<>();
    private Direction heading;
    private int landing;
    private int settle;
    private int sidesteps;
    private BlockPos checked;
    private BlockPos detour;
    private int steps;
    private int actions;
    private int haulCuts;
    private int openAt = Integer.MAX_VALUE;

    private CaveAscent(Tasks tasks, BlockPos home, BlockPos from) {
        this.tasks = tasks;
        targetY = home.getY();
        miner = false;
        this.startY = from.getY();
        int dx = home.getX() - from.getX(), dz = home.getZ() - from.getZ();
        heading = Math.abs(dx) > Math.abs(dz) ? dx > 0 ? Direction.EAST : Direction.WEST
                : dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private CaveAscent(Tasks tasks, Direction direction, int from) {
        this.tasks = tasks;
        heading = direction;
        startY = from;
        targetY = Math.min(96, from + MAX_MINER_RISE);
        miner = true;
    }

    /** A timber scout in a sinkhole can see sky and still be trapped well above sea level.
     * Count only first hits on exposed banks. A single hillside is not an enclosure. */
    static boolean enclosed(EntityPlayerMPFake p) {
        int walls = 0;
        for (int yaw = 0; yaw < 360; yaw += 45) {
            var point = p.getEyePosition().add(Vec3.directionFromRotation(-24, yaw).scale(10));
            var hit = Sight.ray(p, point, 10, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var pos = hit.getBlockPos();
            if (pos.getY() > p.getBlockY() && Protection.permits(p, pos)
                    && natural(p.level().getBlockState(pos))) walls++;
        }
        return walls >= 5;
    }

    static Civilization.Decision bankExit(EntityPlayerMPFake p, Tasks tasks, Direction heading, String failure) {
        if (failure == null || p.getBlockY() <= 50 || !failure.contains("gather 0/")
                || !failure.endsWith("no reachable unclaimed trunk in surveyed area")
                || !safe(p) || tasks.claims().inYard(p.blockPosition()) || tasks.claims().building(p.blockPosition())
                || p.getInventory().getFreeSlot() < 0 || !enclosed(p)) return null;
        var exit = new CaveAscent(tasks, heading, p.getBlockY());
        exit.bank = true;
        return new Civilization.Decision(new Civilization.Goal("Climb out of the hollow",
                List.of("Follow uphill steps", "Open one tread at a time", "Find a clear view"), 0,
                "Steep banks surround the timber search", ""), exit);
    }

    static Civilization.Decision strandedMiner(EntityPlayerMPFake p, Tasks tasks, Direction heading, String failure) {
        if (failure == null || !failure.contains("gather ")
                || !failure.endsWith("no reachable unclaimed trunk in surveyed area")
                || p.getBlockY() > 50 || !safe(p) || !rockAbove(p)
                || p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count() < 3) return null;
        var escape = new CaveAscent(tasks, heading, p.getBlockY());
        return new Civilization.Decision(new Civilization.Goal("Return for timber",
                List.of("Follow the old stairs", "Cut an uphill route", "Find open ground"), 0,
                "No reachable wood at Y " + p.getBlockY(), ""), escape);
    }

    static CaveAscent haul(EntityPlayerMPFake p, Tasks tasks, BlockPos home) {
        var here = p.blockPosition();
        if (!safe(p) || here.atY(home.getY()).distSqr(home) < 24 * 24 || tasks.claims().inYard(here)
                || tasks.claims().building(here) || !rockAbove(p)) return null;
        // The last few blocks of an established mine can be under soil.
        // Require a witnessed natural roof, stone floor and stone sidewall.
        var cap = Sight.ray(p, p.getEyePosition().add(0, 7, 0), Sight.RANGE, ClipContext.Fluid.ANY);
        if (cap == null || cap.getType() != HitResult.Type.BLOCK
                || cap.getDirection() != Direction.DOWN || !Protection.permits(p, cap.getBlockPos())
                || !natural(p.level().getBlockState(cap.getBlockPos()))
                || !Protection.permits(p, here.below()) || !Sight.sees(p, here.below())
                || !Excavate.stairRock(p.level().getBlockState(here.below()))) return null;
        var heading = Direction.getApproximateNearest((double) home.getX() - here.getX(), 0, (double) home.getZ() - here.getZ());
        var exit = new CaveAscent(tasks, heading, here.getY());
        for (var dir : Direction.Plane.HORIZONTAL) {
            var wall = here.relative(dir);
            var face = Vec3.atCenterOf(wall).subtract(dir.getUnitVec3().scale(0.46));
            if (exit.permitted(p, wall) && Sight.hits(Sight.ray(p, face, Sight.RANGE, ClipContext.Fluid.ANY), wall)
                    && Excavate.stairRock(p.level().getBlockState(wall))) {
                exit.haul = true;
                return exit;
            }
        }
        return null;
    }

    static Civilization.Decision plan(EntityPlayerMPFake p, Tasks tasks, Settlement settlement, Initiative.Home remembered) {
        if (p.getBlockY() > 50 || !safe(p)
                || p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count() < 3) return null;
        var home = settlement.completed().stream().filter(e -> e.name().equals("Starter base"))
                .map(e -> new BlockPos(e.x() + 1, e.y(), e.z() - 2)).findFirst().orElse(null);
        if (home == null && remembered != null && remembered.dimension().equals(p.level().dimension().identifier().toString()))
            home = remembered.position();
        if (home == null || !stranded(p.blockPosition(), home) || !rockAbove(p)) return null;
        var job = new CaveAscent(tasks, home, p.blockPosition());
        return new Civilization.Decision(new Civilization.Goal("Find a route back to the surface",
                List.of("Follow uphill steps", "Prepare a pick", "Open a safe stair"), 0,
                "Underground at Y " + p.getBlockY() + ", home at Y " + home.getY(), ""), job);
    }

    static boolean stranded(BlockPos from, BlockPos home) {
        int height = home.getY() - from.getY();
        return height >= 14 && height <= MAX_RISE && from.atY(home.getY()).distSqr(home) <= 48 * 48;
    }

    // A hungry miner cannot heal until they reach provisions. Prefer existing
    // stairs, with the same exposed uphill cuts as a healthy miner if needed.
    static CaveAscent rescue(EntityPlayerMPFake p, Tasks tasks, int attempt) {
        return rescue(p, tasks, attempt, false);
    }

    static CaveAscent rescue(EntityPlayerMPFake p, Tasks tasks, int attempt, boolean blockedLanding) {
        if (!escapeReady(p, tasks)) return null;
        var exit = new CaveAscent(tasks, Direction.from2DDataValue(attempt & 3), p.getBlockY());
        if (!coveredExit(p)) {
            // A ravine can have open sky all the way to its bottom. At an
            // obstructed landing allow a single tread against a witnessed bank.
            if (!enclosed(p) && !(blockedLanding && exit.nearBank(p))) return null;
            exit.bank = true;
        }
        exit.rescue = true;
        return exit;
    }

    private boolean nearBank(EntityPlayerMPFake p) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var wall = p.blockPosition().above().relative(side);
            if (permitted(p, wall) && Sight.sees(p, wall) && natural(p.level().getBlockState(wall))) {
                heading = side;
                return true;
            }
        }
        return false;
    }

    private static boolean escapeReady(EntityPlayerMPFake p, Tasks tasks) {
        return p.level() == p.level().getServer().overworld() && p.isAlive() && p.onGround()
                && !p.isPassenger() && !p.isInLiquid() && !p.isOnFire() && MenuActions.canUseMenu(p)
                && !tasks.claims().building(p.blockPosition()) && !tasks.claims().inYard(p.blockPosition())
                && Protection.permits(p, p.blockPosition());
    }

    // A two-high branch can open into a cavern or pass under gravel. Look up to
    // the first visible ceiling, without authorizing a cut through loose material.
    private static boolean coveredExit(EntityPlayerMPFake p) {
        if (minePassage(p)) return true;
        var ceiling = Sight.ray(p, p.getEyePosition().add(0, Sight.VIEW, 0), Sight.VIEW, ClipContext.Fluid.ANY);
        return ceiling != null && ceiling.getType() == HitResult.Type.BLOCK
                && ceiling.getDirection() == Direction.DOWN && Protection.permits(p, ceiling.getBlockPos())
                && passageWall(p.level().getBlockState(ceiling.getBlockPos()))
                && (p.getBlockY() <= 50 || ceiling.getBlockPos().getY() - p.getBlockY() >= 5 || enclosed(p));
    }

    private Walk step(BlockPos destination) {
        return rescue ? Walk.climbToSafety(destination) : new Walk(destination, 0.28, true);
    }

    private static boolean safe(EntityPlayerMPFake p) {
        return p.level() == p.level().getServer().overworld() && p.onGround() && !p.isInLiquid()
                && !p.isOnFire() && p.getHealth() >= 12 && p.getFoodData().getFoodLevel() >= 10
                && Protection.permits(p, p.blockPosition());
    }

    static boolean rockAbove(EntityPlayerMPFake p) {
        var hit = Sight.ray(p, p.getEyePosition().add(0, 7, 0), Sight.RANGE, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.DOWN
                && Protection.permits(p, hit.getBlockPos()) && natural(p.level().getBlockState(hit.getBlockPos()));
    }

    /** Exclude covered landings from surface shifts even when the chamber
     * widens or the nearby hill rises above the site's nominal elevation. */
    static boolean underBank(EntityPlayerMPFake p) {
        var hit = Sight.ray(p, p.getEyePosition().add(0, 9, 0), 9, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.DOWN
                && Protection.permits(p, hit.getBlockPos()) && passageWall(p.level().getBlockState(hit.getBlockPos()));
    }

    /** A covered shaft can cross the settlement's elevation. Recognize it from
     * the roof and walls we can actually see, even if another player hides a tread. */
    static boolean minePassage(EntityPlayerMPFake p) {
        var eyes = p.getEyePosition();
        var cap = Sight.ray(p, eyes.add(0, 2.5, 0), 3, ClipContext.Fluid.ANY);
        if (cap == null || cap.getType() != HitResult.Type.BLOCK || cap.getDirection() != Direction.DOWN
                || !Protection.permits(p, cap.getBlockPos()) || !passageWall(p.level().getBlockState(cap.getBlockPos())))
            return false;
        int walls = 0;
        for (var side : Direction.Plane.HORIZONTAL) {
            var wall = p.blockPosition().above().relative(side);
            var hit = Sight.ray(p, Vec3.atCenterOf(wall), 2, ClipContext.Fluid.ANY);
            if (Sight.hits(hit, wall) && Protection.permits(p, wall) && passageWall(p.level().getBlockState(wall))
                    && ++walls == 2) return true;
        }
        return false;
    }

    // Gravel, a vein or a patched ceiling can all mark an existing tunnel.
    // None of these observations grants permission to excavate it.
    static boolean passageWall(BlockState state) {
        return natural(state) || Excavate.loose(state) || Excavate.ore(state)
                || state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE);
    }

    private static boolean natural(BlockState state) {
        return Excavate.soil(state) || Excavate.stairRock(state);
    }

    private Skill cut(BlockPos pos, BlockState state, Vec3 aim, int pick) {
        if (rescue) return Excavate.rescue(tasks.claims(), pos, state, aim, pick);
        if (haul) {
            if (pick < 0) return fail("need a pick for the exit");
            if (++haulCuts > 24) return fail("mine exit cut limit reached");
            return Excavate.haul(tasks.claims(), pos, state, aim);
        }
        return miner && pick < 0 && Excavate.stairRock(state)
                ? Excavate.escape(tasks.claims(), pos, state, aim)
                : new Excavate(tasks.claims(), pos, state, aim);
    }

    @Override String name() { return "returning to the surface, " + steps + " steps"; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        // Picking up a freshly packed table may finish while stepping off its support.
        if (settle > 0 && !p.onGround() && !p.isInLiquid() && !p.isOnFire()) {
            settle--;
            return Outcome.RUNNING;
        }
        settle = 0;
        return super.tick(p);
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof NaturalExit route) {
            detour = route.destination();
        } else if (rescue && child instanceof Place) {
            landingAfterLift = true;
        } else if (child instanceof Walk) {
            if (p.getBlockY() != landing) fail("lost stair footing");
            steps = Math.max(steps, p.getBlockY() - startY);
        } else if (child instanceof Workshop.BenchJob) settle = 12;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        if (landingAfterLift) {
            if (!p.onGround()) return new BuildRow.Settle();
            landingAfterLift = false;
            if (!here.equals(checked.above())) return fail("missed rescue support");
            steps = Math.max(steps, here.getY() - startY);
        }
        if (!(rescue ? escapeReady(p, tasks) : safe(p))
                || ++actions > (bank ? 58 : 4 * (miner ? MAX_MINER_RISE : MAX_RISE) + 30) || here.getY() < startY + steps - 1)
            return fail("unsafe or exhausted return route");
        boolean open = false;
        if (bank) {
            if (steps >= (rescue ? 1 : 12)) return null;
            open = !rescue && !enclosed(p) && !rockAbove(p);
        } else if (miner && (rescue || here.getY() >= 50)) {
            int range = rescue ? Sight.VIEW : Sight.RANGE;
            var sky = Sight.ray(p, p.getEyePosition().add(0, range, 0), range, ClipContext.Fluid.ANY);
            open = sky != null && sky.getType() == HitResult.Type.MISS;
            if (open) openAt = Math.min(openAt, here.getY());
        }
        if (haul && (steps >= 8 || actions >= 42)) return null;
        if (!bank && !haul && here.getY() >= (rescue ? startY + MAX_MINER_RISE : targetY)) return miner ? fail("return height limit reached") : null;
        var terrain = new NavigationTerrain(p, false, true);
        var current = terrain.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
        if (!current.level(here.getY())) return fail("unstable footing");
        Direction[] courses = {heading, heading.getClockWise(), heading.getCounterClockWise(), heading.getOpposite()};
        BlockPos side = null;
        tried.add(here.immutable());
        for (var dir : courses) {
            var base = here.relative(dir);
            var surface = terrain.at(new NavigationRoute.Cell(base.getX(), base.getZ()));
            if (!surface.reachableFrom(current, surface.y())) continue;
            if (surface.level(here.getY() + 1) && Protection.permits(p, base.above())
                    && terrain.clear(base.getX() + 0.5, base.getY() + 3.06, base.getZ() + 0.5)) {
                heading = dir;
                landing = base.getY() + 1;
                return step(base.above());
            }
            if (side == null && surface.level(here.getY()) && !tried.contains(base)
                    && Protection.permits(p, base)) side = base;
        }
        // The sky first appears up to three steps before the miner can walk out.
        // Stop at an open bank, or after clearing the lip, without tunnelling across a hillside.
        if (open && (bank || side != null || here.getY() - openAt >= 3)) return null;
        if (!bank && !open && !rockAbove(p) && !(rescue && coveredExit(p)) && (miner || targetY - here.getY() > 3)) return fail("lost sight of the cave ceiling");
        if (side != null && !here.equals(checked)) {
            checked = here.immutable();
            actions--;
            return new NaturalExit(here, tried, current);
        }
        if (detour != null && sidesteps < 12) {
            var to = detour;
            detour = null;
            sidesteps++;
            landing = to.getY();
            Olympus.LOG.info("event=uphill_route agent={} step={}", p.getScoreboardName(), to.toShortString());
            return step(to);
        }
        var inv = p.getInventory();
        if (!haul && !rescue && inv.getFreeSlot() < 0) return fail("pack full");
        int pick = Excavate.pick(p, Blocks.STONE.defaultBlockState());
        if (!current.jumpClear()) {
            // A two-high branch needs one exposed ceiling cut before a normal jump.
            var roof = here.above(2);
            var point = Vec3.atBottomCenterOf(roof).add(0, 0.01, 0);
            if (miner && permitted(p, roof) && permitted(p, here)
                    && Sight.hits(Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY), roof)
                    && diggable(p, p.level().getBlockState(roof)))
                return cut(roof, p.level().getBlockState(roof), point, pick);
            return stranded(p, side, pick);
        }
        if (!miner && (pick < 0 || inv.getItem(pick).is(Items.WOODEN_PICKAXE) && Prospect.stone(p) >= 3
                && inv.countItem(Items.STICK) >= 2)) {
            boolean stone = Prospect.stone(p) >= 3;
            int need = (inv.countItem(Items.CRAFTING_TABLE) > 0 ? 0 : 4)
                    + (stone ? 0 : 3) + (inv.countItem(Items.STICK) < 2 ? 2 : 0);
            int boards = inv.getNonEquipmentItems().stream().filter(s -> s.is(ItemTags.PLANKS))
                    .mapToInt(s -> s.getCount()).sum();
            if (boards < need) return tasks.craft("planks", (need - boards + 3) / 4);
            if (inv.countItem(Items.STICK) < 2) return tasks.craft("sticks", 1);
            return Workshop.craft(tasks, p, heading, stone ? "stone_pickaxe" : "wooden_pickaxe", 1);
        }
        // Leave the supporting block in place, clear only the exposed side ahead.
        for (var dir : courses) {
            var base = here.relative(dir);
            var point = Vec3.atCenterOf(base).subtract(dir.getUnitVec3().scale(0.46));
            if (!permitted(p, base) || !Sight.hits(Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY), base)
                    || !(natural(p.level().getBlockState(base)) || rescue && Excavate.ore(p.level().getBlockState(base)))) continue;
            for (int y = 1; y <= 3; y++) {
                var pos = base.above(y);
                if (!permitted(p, pos)) break;
                var face = y == 1 ? Vec3.atCenterOf(pos) : Vec3.atBottomCenterOf(pos).add(0, 0.06, 0);
                var hit = Sight.ray(p, face, Sight.RANGE, ClipContext.Fluid.ANY);
                if (hit == null) break;
                if (hit.getType() == HitResult.Type.MISS && p.level().getBlockState(pos).isAir()) continue;
                if (!Sight.hits(hit, pos)) break;
                var state = p.level().getBlockState(pos);
                if (!diggable(p, state)) break;
                heading = dir;
                return cut(pos, state, face, pick);
            }
        }
        return stranded(p, side, pick);
    }

    private boolean diggable(EntityPlayerMPFake p, BlockState state) {
        return natural(state) || rescue && Excavate.ore(state) && Excavate.pick(p, state) >= 0;
    }

    // The bottom of a one-block pocket may have no usable step in any direction.
    // Pay for one support at a time, then check again for a walkable way out.
    private Skill stranded(EntityPlayerMPFake p, BlockPos side, int pick) {
        if (!rescue || side != null && sidesteps < 6) return sidestep(side);
        var here = p.blockPosition();
        var material = LedgeExit.material(p);
        if (material == null || lifts >= 8 || !permitted(p, here) || !permitted(p, here.below())
                || !Sight.sees(p, here.below()) || !p.level().getBlockState(here).isAir())
            return fail("no dry support or spare climbing block");
        var support = p.level().getBlockState(here.below());
        if (!passageWall(support)) return fail("unverified climbing surface");
        if (p.position().distanceToSqr(Vec3.atBottomCenterOf(here)) > 0.15 * 0.15) {
            if (++centers > 4) return fail("could not center above support");
            landing = here.getY();
            return Walk.climbToSafety(here, 0.11);
        }
        for (int rise : new int[]{2, 3}) {
            var pos = here.above(rise);
            var aim = Vec3.atBottomCenterOf(pos).add(0, 0.05, 0);
            var hit = Sight.ray(p, aim, 4, ClipContext.Fluid.ANY);
            if (hit == null || !permitted(p, pos)) return fail("unverified overhead space");
            if (hit.getType() == HitResult.Type.MISS && p.level().getBlockState(pos).isAir()) continue;
            if (!Sight.hits(hit, pos) || !diggable(p, p.level().getBlockState(pos)))
                return fail("overhead obstruction at " + pos.toShortString());
            return cut(pos, p.level().getBlockState(pos), aim, pick);
        }
        centers = 0;
        checked = here.immutable();
        lifts++;
        return tasks.place(material, here).escapeStep();
    }

    private Skill sidestep(BlockPos side) {
        if (side == null || ++sidesteps > 6) return fail("no visible natural stair face");
        landing = side.getY();
        return step(side);
    }

    private boolean permitted(EntityPlayerMPFake p, BlockPos pos) {
        return Protection.permits(p, pos) && !tasks.claims().inYard(pos) && !tasks.claims().building(pos)
                && !tasks.claims().building(pos.above());
    }
}
