package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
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
    private static final int SCULK_RETREAT = 6;
    private final Tasks tasks;
    private final int targetY;
    private final boolean miner;
    private final int startY;
    private boolean bank;
    private boolean rescue;
    private MineTrail reconnect;

    CaveAscent reconnect(MineTrail trail) {
        reconnect = trail;
        return this;
    }
    private int lifts, centers, lipRetries;
    private boolean landingAfterLift;
    private SupportPickup pickup;
    private boolean raiseAfterSlip;
    private boolean siteBank;
    private BlockPos destination;
    private BlockPos takeoff;
    private boolean haul;
    private final Set<BlockPos> tried = new HashSet<>();
    private boolean rim;
    private boolean highBank;
    private int rimSteps = 5;
    private boolean powderColumn;
    private final CarriedRock carried = new CarriedRock();
    private Direction heading;
    private int landing;
    private int settle;
    private int sidesteps;
    private int shelfSpans;
    private int exitCuts;
    private BlockPos checked;
    private BlockPos detour;
    private int steps;
    private int actions;
    private int haulCuts;
    private int nextPickRise;
    private boolean madePickSpace;
    private int backSteps;
    private BlockPos oreLanding;
    private BlockPos opening;
    /** Where it stood to set up its bench, and the foot of the tread there. The table may drop down, and the stair goes on from here. */
    private BlockPos bench, foot;
    private boolean regaining;
    private Place patch;
    private final Set<BlockPos> lavaFaces = new HashSet<>();
    /** Water that has been seen behind an opening. A way up is cut there only when no other side is left. */
    private final Set<BlockPos> waterFaces = new HashSet<>();
    /** Openings a stone went back into. Nobody opens the same one twice. */
    private final Set<BlockPos> plugged = new HashSet<>();
    /** Under water that lies over the stair it goes on level, with the roof left shut. So many treads until the roof is tried again, and so many in one climb. */
    private static final int ALONG = 4, FAR = 48;
    /** Treads still to go before the next try, and those gone in all. */
    private int along, under;
    private boolean lake;
    /** So high there was water over the level way, too. From there on up only the way straight on is tried. */
    private int boxed = Integer.MAX_VALUE;
    private final OwnTreads own = new OwnTreads();
    private final Set<BlockPos> blockedSteps = new HashSet<>();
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
        return bankFaces(p, false) >= 5;
    }

    private static int bankFaces(EntityPlayerMPFake p, boolean includeSnow) {
        int walls = 0;
        for (int yaw = 0; yaw < 360; yaw += 45) {
            var point = p.getEyePosition().add(Vec3.directionFromRotation(-24, yaw).scale(10));
            var hit = Sight.ray(p, point, 10, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var pos = hit.getBlockPos();
            if (pos.getY() > p.getBlockY() && Protection.permits(p, pos)) {
                var face = p.level().getBlockState(pos);
                if (natural(face) || includeSnow && Excavate.snowCap(face)) walls++;
            }
        }
        return walls;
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

    static String landingView(EntityPlayerMPFake p) {
        var floor = p.blockPosition().below();
        var cap = Sight.ray(p, p.getEyePosition().add(0, 8, 0), 8, ClipContext.Fluid.ANY);
        var top = cap == null ? "unknown" : cap.getType() == HitResult.Type.BLOCK
                ? p.level().getBlockState(cap.getBlockPos()).getBlock().getDescriptionId() : "open";
        return "banks=" + bankFaces(p, true) + " lip=" + rimSides(p) + " floor=" + (Sight.sees(p, floor)
                ? p.level().getBlockState(floor).getBlock().getDescriptionId() : "unseen") + " cap=" + top;
    }

    // The last block of a shaft disappears from the uphill rays at eye level.
    private static int rimSides(EntityPlayerMPFake p) {
        int sides = 0;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var at = p.blockPosition().relative(dir);
            if (!Protection.permits(p, at) || !Sight.sees(p, at)) continue;
            var block = p.level().getBlockState(at);
            if (natural(block) || Excavate.snowCap(block)) sides++;
        }
        return sides;
    }

    // Daylight in a shaft can be several treads below the lip of a hillside.
    // Keep the ascent together until the banks open, even above the town's elevation.
    static CaveAscent rim(EntityPlayerMPFake p, Tasks tasks, BlockPos home) {
        var here = p.blockPosition();
        boolean urgent = !safe(p);
        if (here.getY() <= 50 || urgent && !escapeReady(p, tasks) || here.atY(home.getY()).distSqr(home) < 24 * 24
                || tasks.claims().building(here) || tasks.claims().inYard(here)
                || !Protection.permits(p, here.below()) || !Sight.sees(p, here.below())
                || tasks.claims().building(here.below()) || tasks.claims().inYard(here.below())) return null;
        var floor = p.level().getBlockState(here.below());
        // A full haul can be interrupted on a paid support. Accept that footing
        // only in an enclosed shaft high above town. Never dig the support.
        boolean raised = (floor.is(Blocks.COBBLESTONE) || floor.is(Blocks.COBBLED_DEEPSLATE))
                && p.getInventory().getFreeSlot() < 0 && here.getY() >= home.getY() + 4;
        if (!natural(floor) && !raised) return null;
        boolean high = raised || here.getY() >= home.getY() + 4 && Excavate.stairRock(floor);
        var sky = Sight.ray(p, p.getEyePosition().add(0, 8, 0), 8, ClipContext.Fluid.ANY);
        if (sky == null) return null;
        if (bankFaces(p, true) < 5 && (raised || sky.getType() != HitResult.Type.MISS || rimSides(p) < 3)) return null;
        if (sky.getType() == HitResult.Type.BLOCK) {
            var at = sky.getBlockPos();
            if (at.getY() < here.getY() + 2 || !Protection.permits(p, at)) return null;
            var top = p.level().getBlockState(at);
            if (!CanopyStep.natural(top) && !(high && sky.getDirection() == Direction.DOWN
                    && (natural(top) || top.is(Blocks.SNOW_BLOCK)))) return null;
        }
        var heading = Direction.getApproximateNearest((double) home.getX() - here.getX(), 0, (double) home.getZ() - here.getZ());
        var exit = new CaveAscent(tasks, heading, here.getY());
        // A return stair can end under a snowy peak above town. The usual
        // low-health rescue only runs below home. Require the same visible
        // solid shelf, natural footing and paid supports on a high landing.
        if (urgent && (!high || !exit.surfaceShelf(p))) return null;
        exit.rescue = urgent;
        exit.bank = true;
        exit.rim = true;
        exit.highBank = high;
        // Leave enough lifts for a full soil layer above the rock, including
        // the last three treads between an open ceiling and the surface.
        if (high) exit.rimSteps = 8;
        return exit;
    }

    static CaveAscent haul(EntityPlayerMPFake p, Tasks tasks, BlockPos home) {
        var here = p.blockPosition();
        // A deep return stair can run directly beneath the settlement.
        // Turn outwards, keeping the 24-block exclusion near the surface.
        boolean belowTown = here.atY(home.getY()).distSqr(home) < 24 * 24;
        if (!safe(p) || belowTown && (here.getY() > 50 || home.getY() - here.getY() < 32) || tasks.claims().inYard(here)
                || tasks.claims().building(here)) return null;
        // The last few blocks of an established mine can be under soil.
        // A seam underfoot is solid mine footing. Never remove the support.
        var cap = Sight.ray(p, p.getEyePosition().add(0, 7, 0), Sight.RANGE, ClipContext.Fluid.ANY);
        if (cap == null || cap.getType() != HitResult.Type.BLOCK
                || cap.getDirection() != Direction.DOWN || !Protection.permits(p, cap.getBlockPos())
                || !Protection.permits(p, here.below()) || !Sight.sees(p, here.below())) return null;
        var floor = p.level().getBlockState(here.below());
        if (!Excavate.stairRock(floor) && !Excavate.ore(floor)) return null;
        var heading = Direction.getApproximateNearest((double) home.getX() - here.getX(), 0, (double) home.getZ() - here.getZ());
        var exit = new CaveAscent(tasks, belowTown ? heading.getOpposite() : heading, here.getY());
        var ceiling = p.level().getBlockState(cap.getBlockPos());
        if (!natural(ceiling) && !ceiling.is(Blocks.DRIPSTONE_BLOCK)) {
            // A three-high mine can pass through a vein. The two visible
            // side walls establish the passage. Leave the vein untouched.
            if (here.getY() > 50 || cap.getBlockPos().getY() != here.getY() + 3
                    || !Excavate.ore(ceiling) || !minePassage(p)) return null;
            exit.oreLanding = here.immutable();
        }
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

    /** A mined staircase can end in a soil pocket or under a seam at
     * the same elevation as the yard. The helper standing on dirt still
     * needs a way out. Require visible high banks and natural footing. */
    static CaveAscent siteBank(EntityPlayerMPFake p, Tasks tasks, BlockPos home) {
        var here = p.blockPosition();
        if (here.getY() <= 50 || here.atY(home.getY()).distSqr(home) < 24 * 24
                || !escapeReady(p,tasks) || !Protection.permits(p,here.below())
                || tasks.claims().building(here.below()) || tasks.claims().inYard(here.below())
                || !Sight.sees(p,here.below()) || !natural(p.level().getBlockState(here.below()))
                || bankFaces(p,false) < (underBank(p) ? 4 : 6)) return null;
        var exit = rescue(p,tasks,0,true);
        if (exit == null) return null;
        exit.siteBank = true;
        exit.destination = home;
        exit.heading = Direction.getApproximateNearest((double) home.getX()-here.getX(), 0,
                (double) home.getZ()-here.getZ());
        return exit;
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
        // A stone stair can end underneath a compact snow shelf. Recognize
        // it before ordinary rock checks reject both the walls and the cap.
        // Only climb under solid snow or natural, dry, attached leaves.
        if (exit.surfaceShelf(p) || blockedLanding && exit.leafPocket(p)) {
            exit.highBank = exit.rim = exit.bank = true;
            exit.rescue = !safe(p);
            return exit;
        }
        if (!coveredExit(p)) {
            // A ravine can have open sky all the way to its bottom. At an
            // obstructed landing allow a single tread against a witnessed bank.
            if (!enclosed(p) && !(blockedLanding && exit.nearBank(p)) && !exit.underTrunk(p)) return null;
            exit.bank = true;
        }
        exit.rescue = true;
        // If the last attempt was interrupted, make a step by hand before trying again.
        exit.nextPickRise = attempt % 2;
        return exit;
    }

    /** A worker slipped back down a ledge twice. A daylight rim needs
     * a bank beside the lift, a cavern needs only the first paid step. */
    static CaveAscent slipped(EntityPlayerMPFake p, Tasks tasks, int attempt, BlockPos home) {
        if (LedgeExit.material(p) == null || bankFaces(p, false) < 3 || rimSides(p) < 1
                || !Sight.sees(p, p.blockPosition().below())) return null;
        var exit = rescue(p, tasks, attempt, true);
        if (exit == null || !exit.nearBank(p) && !underBank(p)) return null;
        exit.raiseAfterSlip = true;
        exit.destination = home;
        if (exit.bank) {
            exit.rim = true;
            exit.rimSteps = 8;
        }
        return exit;
    }

    /** After freeing our head and feet, only climb out under visible powder. */
    static CaveAscent thaw(EntityPlayerMPFake p, Tasks tasks) {
        if (!escapeReady(p, tasks) || LedgeExit.material(p) == null) return null;
        var exit = new CaveAscent(tasks, p.getDirection(), p.getBlockY());
        var hit = Sight.ray(p, p.getEyePosition().add(0, 3, 0), 3, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN
                || !exit.permitted(p, hit.getBlockPos()) || !p.level().getBlockState(hit.getBlockPos()).is(Blocks.POWDER_SNOW)
                || !Sight.sees(p, p.blockPosition().below()) || !natural(p.level().getBlockState(p.blockPosition().below()))) return null;
        exit.powderColumn = exit.rescue = exit.highBank = exit.rim = exit.bank = true;
        return exit;
    }

    // A stair may end in a grass pocket under a tree. Three foot-level
    // banks can trap a walker even when the walls don't reach eye height.
    // Require a failed approach here and a witnessed natural leaf ceiling.
    private boolean leafPocket(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        if (here.getY() <= 50 || LedgeExit.material(p) == null || rimSides(p) < 3
                || !permitted(p, here.below()) || !Sight.sees(p, here.below())
                || !natural(p.level().getBlockState(here.below()))) return false;
        var hit = Sight.ray(p, p.getEyePosition().add(0, 4, 0), 4, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.DOWN
                && permitted(p, hit.getBlockPos()) && CanopyStep.natural(p.level().getBlockState(hit.getBlockPos()));
    }

    private boolean surfaceShelf(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        boolean snowOnly = raiseAfterSlip || !safe(p);
        if (here.getY() <= 50 || snowOnly && !escapeReady(p, tasks)) return false;
        var hit = Sight.ray(p, p.getEyePosition().add(0, 3, 0), 3, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN) return false;
        var cap = hit.getBlockPos();
        return (cap.equals(here.above(2)) || cap.equals(here.above(3))) && permitted(p, cap)
                && (Excavate.snowCap(p.level().getBlockState(cap))
                    || !snowOnly && CanopyStep.natural(p.level().getBlockState(cap)))
                && permitted(p, here.below()) && Sight.sees(p, here.below())
                && (Excavate.stairRock(p.level().getBlockState(here.below()))
                    || snowOnly && Excavate.soil(p.level().getBlockState(here.below())))
                && bankFaces(p, true) >= 5 && LedgeExit.material(p) != null;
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

    // Near a summit a staircase can stop immediately below a tree. Never
    // cut a log. Seek a short side exit through the visible bank instead.
    private boolean underTrunk(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        if (here.getY() <= 50) return false;
        var hit = Sight.ray(p, p.getEyePosition().add(0, 3, 0), 3, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN) return false;
        var cap = hit.getBlockPos();
        return (cap.equals(here.above(2)) || cap.equals(here.above(3))) && permitted(p, cap)
                && p.level().getBlockState(cap).is(BlockTags.LOGS) && bankFaces(p, true) >= 5;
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
        if (ceiling == null || ceiling.getType() != HitResult.Type.BLOCK || ceiling.getDirection() != Direction.DOWN
                || !Protection.permits(p, ceiling.getBlockPos())) return false;
        var state = p.level().getBlockState(ceiling.getBlockPos());
        // A sculk-covered roof is still a ceiling deep underground. It can
        // trigger the uphill search but never qualifies as a cut.
        if (p.getBlockY() < 0 && sculk(state)) return true;
        // A mineshaft fence support can cap a jump without occupying the
        // two blocks the miner stands in. It authorizes a detour, never a cut.
        if (fenceCap(p, ceiling.getBlockPos(), state)) return true;
        return passageWall(state)
                && (p.getBlockY() <= 50 || ceiling.getBlockPos().getY() - p.getBlockY() >= 5 || enclosed(p));
    }

    private static boolean fenceCap(EntityPlayerMPFake p, BlockPos at, BlockState state) {
        int rise = at.getY() - p.getBlockY();
        return p.getBlockY() <= 50 && (rise == 2 || rise == 3) && state.is(net.minecraft.tags.BlockTags.FENCES);
    }

    private static boolean sculk(BlockState state) {
        return state.is(Blocks.SCULK) || state.is(Blocks.SCULK_VEIN);
    }

    private static boolean falling(EntityPlayerMPFake p, BlockPos base) {
        return !p.level().getEntities(p, new net.minecraft.world.phys.AABB(base).expandTowards(0, 6, 0),
                e -> e instanceof net.minecraft.world.entity.item.FallingBlockEntity && p.hasLineOfSight(e)).isEmpty();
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
        return rockAbove(p, false);
    }

    private static boolean rockAbove(EntityPlayerMPFake p, boolean haul) {
        var hit = Sight.ray(p, p.getEyePosition().add(0, 7, 0), Sight.RANGE, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN
                || !Protection.permits(p, hit.getBlockPos())) return false;
        var cap = p.level().getBlockState(hit.getBlockPos());
        return natural(cap) || haul && cap.is(Blocks.DRIPSTONE_BLOCK);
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
        return passageWalls(p);
    }

    /** An existing passage can still be walked when its ceiling cannot
     * be inspected. Side walls alone never authorize an excavation. */
    static boolean passageWalls(EntityPlayerMPFake p) {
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
        return natural(state) || state.is(Blocks.DRIPSTONE_BLOCK) || Excavate.loose(state) || Excavate.ore(state)
                || state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE);
    }

    private static boolean natural(BlockState state) {
        return Excavate.soil(state) || Excavate.stairRock(state);
    }

    private Skill roomForCut(EntityPlayerMPFake p, BlockState state) {
        if ((!rescue && !haul && !miner) || !Prospect.packHeavy(p)) return null;
        if (p.getInventory().getFreeSlot() >= 0)
            return !rescue ? MineCache.exit(tasks, p, heading) : null;
        if (natural(state) ? (rescue || haul) && Excavate.haulSpace(p, state)
                : !rescue || !Excavate.ore(state) || ExposedOre.canStack(p, state)) return null;
        var merged = MineStore.makeRoom(p, tasks);
        return merged != null ? merged : MineCache.exit(tasks, p, heading);
    }

    private Skill cut(EntityPlayerMPFake p, BlockPos pos, BlockState state, Vec3 aim, int pick) {
        if (besideLava(pos)) return fail("known lava behind the stair");
        var room = roomForCut(p, state);
        if (room != null) return room;
        // After both walks slipped off the same high landing, an entire
        // load can block even the first lift through a different rock.
        // Use the ordinary charged haul cut only after merging and caching
        // have failed. The same health, tool, hazard and cut limits apply.
        boolean slippedHaul = (raiseAfterSlip || siteBank) && rescue && steps < 8 && safe(p)
                && p.getInventory().getFreeSlot() < 0 && Prospect.stone(p) >= 128 && Excavate.stairRock(state);
        if (rescue && !slippedHaul) return Excavate.rescue(tasks.claims(), pos, state, aim, pick);
        if (haul || slippedHaul) {
            if (pick < 0) return fail("need a pick for the exit");
            if (++haulCuts > 24) return fail("mine exit cut limit reached");
            return Excavate.haul(tasks.claims(), pos, state, aim);
        }
        return miner && pick < 0 && Excavate.stairRock(state)
                ? Excavate.escape(tasks.claims(), pos, state, aim)
                : new Excavate(tasks.claims(), pos, state, aim);
    }

    /** Next to water that was seen before or can be seen now. At most 18 rays for the three blocks over a tread. */
    private boolean besideWater(EntityPlayerMPFake p, BlockPos base) {
        for (int y = 1; y <= 3; y++) {
            var cell = base.above(y);
            for (var side : Direction.values()) if (waterFaces.contains(cell.relative(side))) return true;
            if (LavaWatch.water(p, cell) != null) return true;
        }
        return false;
    }

    /** The own opening again, with a carried stone. Null when it cannot be put there. */
    private Skill shut(EntityPlayerMPFake p, BlockPos hole) {
        // A solid rock patch will never be mistaken for fresh soil.
        String material = Farm.slot(p, Items.COBBLED_DEEPSLATE) >= 0 ? "cobbled_deepslate"
                : Farm.slot(p, Items.COBBLESTONE) >= 0 ? "cobblestone" : LedgeExit.material(p);
        if (material == null || !escapeReady(p, tasks) || !permitted(p, hole)
                || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(hole))
                || Place.occupied(p, hole) || Place.support(p, hole, false) == null) return null;
        return patch = tasks.place(material, hole);
    }

    private boolean besideLava(BlockPos cell) {
        if (lavaFaces.isEmpty()) return false;
        for (var side : Direction.values()) if (lavaFaces.contains(cell.relative(side))) return true;
        return false;
    }

    @Override String name() { return "returning to the surface, " + steps + " steps"; }

    /** Back to the stair it has begun is out of the hole. */
    @Override public boolean leavesHoles() { return regaining; }

    // A full pack can reject a seam or an unstable face before the first
    // swing. Turn on this landing instead of losing the approach and walking
    // right back to the same cut. Overhead cuts need a separate way around.
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (!rescue || !(failed instanceof Excavate cut) || !cut.blockedByPack()
                || !p.onGround() || blockedSteps.size() >= 6) return false;
        var here = p.blockPosition();
        var step = cut.target().atY(here.getY());
        if (cut.target().getY() <= here.getY() || here.distManhattan(step) != 1
                || !blockedSteps.add(step)) return false;
        heading = heading.getClockWise();
        Olympus.LOG.info("event=stair_turn agent={} fullPack={}", p.getScoreboardName(), cut.target().toShortString());
        return true;
    }

    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
        // A low corner can block a visible uphill step after the first
        // jump. Only turn from that same dry takeoff, never after a fall.
        if (!rescue || !failed.obstructed() || !escapeReady(p, tasks) || !p.blockPosition().equals(takeoff)
                || blockedSteps.size() >= 6 || !blockedSteps.add(takeoff.relative(heading))) return false;
        takeoff = null;
        var left = heading.getCounterClockWise();
        var right = heading.getClockWise();
        heading = destination != null && p.blockPosition().relative(left).distSqr(destination)
                < p.blockPosition().relative(right).distSqr(destination) ? left : right;
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        if (!carried.isEmpty()) carried.restore(p);
    }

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
        if (child instanceof Excavate cut) {
            opening = cut.target();
        } else if (child == patch) {
            patch = null;
            if (along == 0) heading = heading.getOpposite();
            Olympus.LOG.info("event=stair_sealed agent={} at={}", p.getScoreboardName(), p.blockPosition().toShortString());
        } else if (child instanceof NaturalExit route) {
            detour = route.destination();
        } else if ((rescue || rim) && child instanceof Place) {
            landingAfterLift = true;
        } else if (child instanceof Walk) {
            takeoff = null;
            if (p.getBlockY() != landing) fail("lost stair footing");
            steps = Math.max(steps, p.getBlockY() - startY);
        } else if (child instanceof Workshop.BenchJob) settle = 12;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        // A newly visible lava face can flood every downhill tread. Close
        // only our own fresh opening while it is still dry, using the same
        // paid, aimed placement as a builder, before considering another cut.
        if (opening != null) {
            var hole = opening;
            opening = null;
            var lava = LavaWatch.exposed(p, hole);
            if (lava != null) {
                lavaFaces.add(lava.immutable());
                return shut(p, hole) != null ? patch : fail("lava exposed at " + hole.toShortString());
            }
            var water = LavaWatch.water(p, hole);
            if (water != null) {
                boolean fresh = waterFaces.add(water.immutable());
                Olympus.LOG.info("event=stair_water agent={} at={} water={} known={}", p.getScoreboardName(), hole.toShortString(), water.toShortString(), !fresh);
                // A miner who went on had 25 blocks of water over the head in the next second. So had one who opened a second block to water already known.
                lake |= water.getY() > hole.getY();
                if (lake) along = ALONG;
                if (plugged.add(hole.immutable()) && shut(p, hole) != null) return patch;
            }
        }
        // Check the new opening for lava first. A confirmed cut can precede
        // its pickup by several ticks. Keep this ascent and its original footing.
        if (pickup != null && lifts == 0) {
            var result = pickup.observe(here, escapeReady(p, tasks), Farm.slot(p, Items.DIRT) >= 0);
            if (result == Outcome.FAILED) return fail("lost footing or no dirt collected for the first lift");
            if (result == Outcome.RUNNING) return new BuildRow.Settle();
            return lift(p, -1);
        }
        // Once we physically regain a higher point on our own route, hand
        // control back to the saved ascent instead of cutting a second mine.
        if (reconnect != null && p.onGround() && here.getY() > startY && reconnect.tread(here.below())) return null;
        if (landingAfterLift) {
            if (!p.onGround()) return new BuildRow.Settle();
            landingAfterLift = false;
            if (!here.equals(checked.above())) return fail("missed rescue support");
            steps = Math.max(steps, here.getY() - startY);
        }
        regaining = false;
        if (bench != null && here.getY() < bench.getY()) {
            bench = null;
            // From further off the opening over the first tread does not show.
            if (foot != null && here.getY() == foot.getY() && !here.equals(foot) && here.distSqr(foot) <= 4) {
                regaining = true;
                landing = foot.getY();
                return step(foot);
            }
        } else if (bench != null && here.getY() > bench.getY()) bench = null;
        int descentLimit = steps == 0 ? Math.max(1, backSteps) : 1;
        if (!(rescue ? escapeReady(p, tasks) : safe(p))
                || ++actions > (bank ? 58 : 4 * (miner ? MAX_MINER_RISE : MAX_RISE) + 30)
                || here.getY() < startY + steps - descentLimit)
            return fail("unsafe or exhausted return route");
        boolean open = false;
        boolean underLeaves = false;
        boolean underSculk = false;
        if (raiseAfterSlip && steps == 0) return lift(p, Excavate.pick(p, Blocks.STONE.defaultBlockState()));
        if (rim) {
            if (raiseAfterSlip) {
                if (shelfSpans > 0) return null;
                var bridge = crossShelf(p);
                if (bridge != null) return bridge;
            }
            // A partial step can lead straight back into the same hole. Raise
            // our footing one paid block at a time until the bank opens up.
            if (lifts >= rimSteps || steps > 0 && (!powderColumn || steps >= haulCuts + 2)
                    && bankFaces(p, true) < 3 && rimSides(p) < 2) return null;
            return lift(p, -1);
        }
        if (bank) {
            if (steps >= (rescue ? 1 : 12)) return null;
            open = !rescue && !enclosed(p) && !rockAbove(p);
        } else if (miner && (rescue || here.getY() >= 50)) {
            int range = rescue ? Sight.VIEW : Sight.RANGE;
            var sky = Sight.ray(p, p.getEyePosition().add(0, range, 0), range, ClipContext.Fluid.ANY);
            open = sky != null && sky.getType() == HitResult.Type.MISS;
            // A paid stair can emerge into a high cavern several steps
            // below its lip. Hand the landing back for a fresh route and
            // bank survey rather than demanding another low ceiling.
            if (haul && steps > 0 && sky != null && sky.getType() == HitResult.Type.BLOCK
                    && sky.getBlockPos().getY() >= here.getY() + 12) return null;
            // A long stair can reach the underside of a snowbank well
            // after takeoff. Require the same visible solid cap and stone
            // footing as a fresh lift, and retain the eight-support limit.
            if (raiseAfterSlip && rescue && !open && sky != null && permitted(p, sky.getBlockPos())
                    && p.level().getBlockState(sky.getBlockPos()).is(Blocks.SNOW_BLOCK) && surfaceShelf(p)) {
                highBank = rim = true;
                rimSteps = 8;
                return lift(p, -1);
            }
            if (rescue && here.getY() < 0 && sky != null && sky.getType() == HitResult.Type.BLOCK
                    && permitted(p, sky.getBlockPos())) {
                underSculk = sculk(p.level().getBlockState(sky.getBlockPos()));
            }
            // An ascent through a wooded hill can reach open ground under
            // a high canopy. Nearby leaves still require a real opening.
            if (!open && rescue && here.getY() > 50 && sky != null && sky.getType() == HitResult.Type.BLOCK
                    && sky.getBlockPos().getY() >= here.getY() + 4 && permitted(p, sky.getBlockPos())
                    && CanopyStep.natural(p.level().getBlockState(sky.getBlockPos()))) {
                underLeaves = true;
                open = !enclosed(p);
            }
            if (open) openAt = Math.min(openAt, here.getY());
        }
        // A two-block starting ceiling takes an extra head cut. Bank the
        // seven completed steps when this consumes the whole 24-cut budget.
        // A loaded slip recovery uses these same charged cuts. End at the
        // landing before the ninth tread falls back to a full-pack rescue.
        if ((haul || siteBank || raiseAfterSlip && rescue && haulCuts > 0)
                && (steps >= 8 || actions >= 42 || steps > 0 && haulCuts >= 24)) return null;
        if (!bank && !haul && here.getY() >= (rescue ? startY + MAX_MINER_RISE : targetY)) return miner ? fail("return height limit reached") : null;
        var terrain = new NavigationTerrain(p, false, true);
        var current = terrain.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
        if (!current.level(here.getY())) {
            // Falling gravel can cover both cells. Once the head reflex has
            // cleared the eyes, finish the witnessed loose block around the
            // legs before trying to choose an uphill tread from inside it.
            if (rescue) {
                var release = Excavate.freeFeet(p, tasks.claims());
                if (release != null) return release;
            }
            // A stopped player can stand across the lip of the previous
            // stair. Recover only onto a witnessed dry tread touching the
            // feet. The normal movement checks still own the step.
            // Whoever has just picked up the bench on a stair of its own can have slid that far, too.
            if ((rescue || bench != null) && current != NavigationRoute.Surface.DANGER && lipRetries++ < 2) {
                for (var dir : Direction.Plane.HORIZONTAL) {
                    var back = here.relative(dir);
                    if (!p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(back))
                            || !Protection.permits(p, back) || tasks.claims().building(back)) continue;
                    var tread = terrain.at(new NavigationRoute.Cell(back.getX(), back.getZ()));
                    if (!tread.level(p.getY())) continue;
                    regaining = true;
                    landing = here.getY();
                    return Walk.climbToSafety(back, 0.20);
                }
            }
            return fail("unstable footing");
        }
        Direction[] courses = {heading, heading.getClockWise(), heading.getCounterClockWise(), heading.getOpposite()};
        BlockPos side = null;
        BlockPos back = null;
        tried.add(here.immutable());
        own.stands(here);
        // A dry shelf above a dead-end pocket gives us a way out without
        // cutting into the sculk. Once we have paid for the first step,
        // follow the visible lip instead of dropping back down.
        if (underSculk && lifts > 0 && current.jumpClear()
                && lifts < 8 && LedgeExit.material(p) != null && shelf(p, here))
            return lift(p, Excavate.pick(p, Blocks.STONE.defaultBlockState()));
        for (var dir : courses) {
            var base = here.relative(dir);
            var surface = terrain.at(new NavigationRoute.Cell(base.getX(), base.getZ()));
            if (!surface.reachableFrom(current, surface.y())) continue;
            if (underSculk || backSteps > 0 && steps == 0) {
                if (surface.y() != Math.rint(surface.y())) continue;
                var tread = base.atY((int)surface.y());
                if (tried.contains(tread) || !permitted(p, tread) || !permitted(p, tread.below())) continue;
                // A sculk seam can cover the last few existing treads as well
                // as the roof. Only walk back over witnessed solid treads.
                var support = p.level().getBlockState(tread.below());
                boolean exposed = natural(support) || Excavate.ore(support);
                // Injured miners take the short retreat along the dry rock
                // treads instead of exploring a new path across the sculk.
                if (!exposed && !(here.getY() < 0 && p.getHealth() > 12 && support.is(Blocks.SCULK))) continue;
                if (surface.level(here.getY() - 1) && backSteps < SCULK_RETREAT && steps == 0 && back == null)
                    back = tread;
                if (!exposed && backSteps > 0 && lifts == 0 && surface.y() > here.getY()) continue;
            }
            // Not up again to where water has just turned it back.
            if (surface.level(here.getY() + 1) && !(here.getY() + 1 >= boxed && tried.contains(base.above())) && !blockedSteps.contains(base) && Protection.permits(p, base.above())
                    && terrain.clear(base.getX() + 0.5, base.getY() + 3.06, base.getZ() + 0.5)) {
                // A cut below sand or gravel brings it down on whoever jumps in at once.
                if (falling(p, base)) {
                    actions--;
                    return new BuildRow.Settle();
                }
                foot = takeoff = here.immutable();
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
        if (!bank && !open && along == 0 && !underLeaves && !rockAbove(p, haul) && !(rescue && coveredExit(p))
                && !(haul && here.equals(oreLanding) && underBank(p))
                && (miner || targetY - here.getY() > 3)) return fail("lost sight of the cave ceiling");
        // Follow witnessed natural treads back to a rock wall and turn away
        // from the blocked ledge. An untouched uphill tread takes priority.
        if (back != null) {
            backSteps++;
            landing = back.getY();
            for (var dir : courses) if (back.equals(here.relative(dir).below())) heading = dir;
            Olympus.LOG.info("event=mine_detour agent={} back={}", p.getScoreboardName(), back.toShortString());
            return step(back);
        }
        if (side != null && !underSculk && (backSteps == 0 || steps > 0) && !here.equals(checked)) {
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
        // A full hand cannot take the usual bare-handed first cut after
        // an interruption. Make space and replace a snapped pick first.
        // A wooden pick cannot clear a copper or iron cap. Upgrade it at
        // the same dry bench used after a snapped pick when stone is ready.
        boolean upgrade = rescue && pick >= 0 && inv.getItem(pick).is(Items.WOODEN_PICKAXE)
                && Prospect.stone(p) >= 3 && inv.countItem(Items.STICK) >= 2;
        if (rescue && (pick < 0 || upgrade) && !bank
                && (steps >= nextPickRise || inv.getFreeSlot() < 0 && !madePickSpace)) {
            boolean packed = inv.getFreeSlot() < 0;
            if (packed && !madePickSpace) {
                var merge = MineStore.makeRoom(p, tasks);
                if (merge != null) return merge;
            }
            // Somebody with a log and no sticks is not left to dig through a mountain by hand.
            var handle = pick < 0 && !packed ? Workshop.handle(tasks, p) : null;
            if (handle != null) return handle;
            var craft = Workshop.rescuePick(tasks, p, heading, !madePickSpace);
            if (packed && inv.getFreeSlot() >= 0) madePickSpace = true;
            nextPickRise = steps + (craft == null ? 1 : 4);
            if (craft != null) return craft;
        }
        var ways = here.getY() < boxed ? courses : new Direction[]{heading};
        if (along > 0) {
            var on = along(p, here, ways, current, terrain, pick);
            if (on != null) return on;
            along = 0;
        }
        if (rescue && side == null && underTrunk(p)) {
            var bypass = bypassCap(p, here, courses, pick);
            if (bypass != null) return bypass;
        }
        if (!current.jumpClear()) {
            // A two-high branch needs one exposed ceiling cut before a normal jump.
            var roof = here.above(2);
            var point = Vec3.atBottomCenterOf(roof).add(0, 0.01, 0);
            if (rescue && side == null) {
                // Even a three-high pocket leaves too little clearance for
                // a full jump. Move under bare soil before opening the roof.
                var ceiling = Sight.ray(p, point.add(0, 1.05, 0), 4, ClipContext.Fluid.ANY);
                if ((Sight.hits(ceiling, roof) || Sight.hits(ceiling, roof.above()))
                        && (p.level().getBlockState(ceiling.getBlockPos()).is(Blocks.FARMLAND)
                        || fenceCap(p, ceiling.getBlockPos(), p.level().getBlockState(ceiling.getBlockPos())))) {
                    var bypass = bypassCap(p, here, courses, pick);
                    if (bypass != null) return bypass;
                }
            }
            if (miner && permitted(p, here)
                    && Sight.hits(Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY), roof)) {
                var cap = p.level().getBlockState(roof);
                if (permitted(p, roof) && diggable(p, cap)) return cut(p, roof, cap, point, pick);
                if (rescue && side == null && (cap.is(Blocks.COBBLESTONE) || cap.is(Blocks.COBBLED_DEEPSLATE)
                        || here.getY() < 0 && sculk(cap))) {
                    var bypass = bypassCap(p, here, courses, pick);
                    if (bypass != null) return bypass;
                }
            }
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
            bench = here.immutable();
            return Workshop.craft(tasks, p, heading, stone ? "stone_pickaxe" : "wooden_pickaxe", 1);
        }
        // Leave the supporting block in place, clear only the exposed side ahead.
        for (boolean wet : new boolean[]{false, true}) for (var dir : ways) {
            if (wet && lake) {
                var down = lower(p, here);
                if (down != null) return down;
            }
            var base = here.relative(dir);
            if (blockedSteps.contains(base) || backSteps > 0 && tried.contains(base.above())) continue;
            // Beside water only when every other side has been refused.
            if (besideWater(p, base) != wet) continue;
            if (besideLava(base.above()) || besideLava(base.above(2)) || besideLava(base.above(3))) continue;
            var point = Vec3.atCenterOf(base).subtract(dir.getUnitVec3().scale(0.46));
            if (!permitted(p, base) || !Sight.hits(Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY), base)
                    || !(natural(p.level().getBlockState(base)) || rescue && Excavate.ore(p.level().getBlockState(base)))) continue;
            for (int y = 1; y <= 3; y++) {
                var pos = base.above(y);
                if (!permitted(p, pos) || plugged.contains(pos)) break;
                var face = y == 1 ? Vec3.atCenterOf(pos) : Vec3.atBottomCenterOf(pos).add(0, 0.06, 0);
                var hit = Sight.ray(p, face, Sight.RANGE, ClipContext.Fluid.ANY);
                if (hit == null) break;
                if (hit.getType() == HitResult.Type.MISS && p.level().getBlockState(pos).isAir()) continue;
                if (!Sight.hits(hit, pos)) break;
                var state = p.level().getBlockState(pos);
                if (!diggable(p, state)) break;
                heading = dir;
                return cut(p, pos, state, face, pick);
            }
        }
        // A three-high shaft can be tall enough for a jump but still
        // too low to place the next support. Look for the same level
        // side exit used under a two-high patch before trying to lift.
        if (rescue && side == null && exitCuts < 4) {
            var cap = here.above(3);
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(cap).add(0, 0.05, 0), 4, ClipContext.Fluid.ANY);
            if (permitted(p, cap) && Sight.hits(hit, cap) && hit.getDirection() == Direction.DOWN) {
                var state = p.level().getBlockState(cap);
                // A patch of crops over a pocket needs the same horizontal
                // escape as a path. Never lift through or mine the farmland.
                if (state.is(Blocks.FARMLAND) || state.is(Blocks.COBBLESTONE) || fenceCap(p, cap, state)
                        || state.is(Blocks.COBBLED_DEEPSLATE) || Excavate.loose(state)
                        || here.getY() < 0 && sculk(state)) {
                    var bypass = bypassCap(p, here, courses, pick);
                    if (bypass != null) return bypass;
                }
            }
        }
        return stranded(p, side, pick);
    }

    /**
     * One tread on the level, two blocks high. The bottom of a lake is flat for many blocks, and a stair that is tried at every side of every tread only
     * opens and shuts it. Each cut is looked at for water and lava as on the stair, and a side that showed some is not taken. Null when no side is left.
     */
    private Skill along(EntityPlayerMPFake p, BlockPos here, Direction[] courses, NavigationRoute.Surface current, NavigationTerrain terrain, int pick) {
        if (!rescue && !haul || under >= FAR) return null;
        for (var dir : courses) {
            var foot = here.relative(dir);
            if (plugged.contains(foot) || plugged.contains(foot.above())) {
                var back = dir == courses[0] ? lower(p, here) : null;
                if (back != null) return back;
                continue;
            }
            if (tried.contains(foot) || blockedSteps.contains(foot)) continue;
            var surface = terrain.at(new NavigationRoute.Cell(foot.getX(), foot.getZ()));
            if (surface.level(here.getY()) && surface.reachableFrom(current, surface.y()) && permitted(p, foot)) {
                under++;
                along--;
                heading = dir;
                landing = here.getY();
                return step(foot);
            }
            var cut = alcove(p, here, dir, pick);
            if (cut != null) return cut;
        }
        return here.getY() >= boxed ? lower(p, here) : null;
    }

    /** Back towards the last of the own treads that is lower, one a call. It has a block more over it, and from there it goes on. Null when there is none. */
    private Skill lower(EntityPlayerMPFake p, BlockPos here) {
        var back = under >= FAR ? null : own.back(here, Math.min(boxed, here.getY()));
        if (back == null) return null;
        boxed = Math.min(boxed, here.getY());
        under++;
        along = ALONG + 1;
        landing = back.getY();
        steps = Math.min(steps, landing - startY);
        Olympus.LOG.info("event=stair_lower agent={} at={} back={}", p.getScoreboardName(), here.toShortString(), back.toShortString());
        return step(back);
    }

    // The cap may be another player's path or the tread above us. Open a
    // level alcove in visible rock instead. The next tick must see a dry,
    // walkable floor before stepping into the opening.
    private Skill bypassCap(EntityPlayerMPFake p, BlockPos here, Direction[] courses, int pick) {
        if (exitCuts >= 4 || sidesteps >= 6) return null;
        for (var dir : courses) {
            if (tried.contains(here.relative(dir))) continue;
            var step = alcove(p, here, dir, pick);
            if (step == null) continue;
            if (step instanceof Excavate) exitCuts++;
            return step;
        }
        return null;
    }

    /** The next cut of a level opening two blocks high on this side, or null. */
    private Skill alcove(EntityPlayerMPFake p, BlockPos here, Direction dir, int pick) {
        var foot = here.relative(dir);
        if (!permitted(p, foot) || !permitted(p, foot.above())) return null;
        if (besideLava(foot) || besideLava(foot.above())) return null;
        var low = Vec3.atCenterOf(foot).subtract(dir.getUnitVec3().scale(0.45)).add(0, 0.25, 0);
        if (!Sight.hits(Sight.ray(p, low, Sight.RANGE, ClipContext.Fluid.ANY), foot)) return null;
        var wall = p.level().getBlockState(foot);
        if (!natural(wall)) return null;
        var high = low.add(0, 0.85, 0);
        var hit = Sight.ray(p, high, Sight.RANGE, ClipContext.Fluid.ANY);
        if (hit == null) return null;
        if (Sight.hits(hit, foot.above())) {
            var upper = p.level().getBlockState(foot.above());
            if (!natural(upper)) return null;
            heading = dir;
            return cut(p, foot.above(), upper, high, pick);
        }
        if (hit.getType() != HitResult.Type.MISS || !p.level().getBlockState(foot.above()).isAir()) return null;
        var room = roomForCut(p, wall);
        if (room != null) return room;
        heading = dir;
        return Excavate.sideExit(tasks.claims(), here, foot, wall, low, pick);
    }

    private boolean diggable(EntityPlayerMPFake p, BlockState state) {
        return natural(state) || (haul || rescue) && state.is(Blocks.DRIPSTONE_BLOCK) && Excavate.pick(p, state) >= 0
                || rescue && Excavate.ore(state) && Excavate.pick(p, state) >= 0;
    }

    // The bottom of a one-block pocket may have no usable step in any direction.
    // Pay for one support at a time, then check again for a walkable way out.
    private Skill stranded(EntityPlayerMPFake p, BlockPos side, int pick) {
        if (!rescue || side != null && sidesteps < sideLimit()) return sidestep(side);
        var crossing = crossShelf(p);
        if (crossing != null) return crossing;
        return lift(p, pick, side == null);
    }

    static final class SupportPickup {
        private final BlockPos feet;
        private int remaining = 30;

        SupportPickup(BlockPos feet) { this.feet = feet.immutable(); }

        static boolean suitable(BlockState floor, BlockState clearance, BlockState cap) {
            return natural(floor) && clearance.isAir() && cap.is(Blocks.DIRT);
        }

        Outcome observe(BlockPos here, boolean ready, boolean dirt) {
            if (!ready || !feet.equals(here) || remaining == 0) return Outcome.FAILED;
            if (dirt) return Outcome.SUCCESS;
            return --remaining > 0 ? Outcome.RUNNING : Outcome.FAILED;
        }
    }

    /** Recheck each span on foot. A newly raised rim may need one
     * support to reach the visible bank across a single empty cell. */
    private Skill crossShelf(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        boolean rimGap = raiseAfterSlip && rim && steps > 0 && shelfSpans == 0;
        if ((!rimGap && here.getY() >= 0) || shelfSpans >= 3 || !Farm.ready(p) || !permitted(p, here.below())
                || !Sight.sees(p, here.below()) || p.hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS))
            return null;
        var ground = p.level().getBlockState(here.below());
        if (rimGap ? !passageWall(ground) : !ground.is(Blocks.SCULK) && shelfSpans == 0) return null;
        var material = LedgeExit.material(p);
        if (material == null) return null;
        var terrain = new NavigationTerrain(p, false, true);
        for (var dir : Direction.Plane.HORIZONTAL) {
            var foot = here.relative(dir);
            var support = foot.below();
            var bank = foot.relative(dir);
            if (tried.contains(bank) || !permitted(p, foot) || !permitted(p, support) || !permitted(p, bank)
                    || !permitted(p, bank.below()) || !terrain.at(new NavigationRoute.Cell(bank.getX(), bank.getZ())).level(p.getY())
                    || rimGap && (LavaWatch.visible(p, foot, 2) != null || !natural(p.level().getBlockState(bank.below())))
                    || !terrain.clear(foot.getX() + 0.5, here.getY() - 0.1, foot.getZ() + 0.5)
                    || !p.level().getBlockState(support).isAir()
                    || !terrain.clear(foot.getX() + 0.5, here.getY() + 0.1, foot.getZ() + 0.5)
                    || !terrain.clear(foot.getX() + 0.5, here.getY() + 1.9, foot.getZ() + 0.5)) continue;
            heading = dir;
            shelfSpans++;
            return new BridgeReach(tasks.claims(), support, dir, material);
        }
        return null;
    }

    /** A two-block shelf in a sculk chamber needs one paid step before
     * its top becomes visible. Require the wall and clear lip first. The
     * normal walking check must still witness the landing after the jump. */
    private boolean shelf(EntityPlayerMPFake p, BlockPos here) {
        if (!rescue || here.getY() >= 0 || p.hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS)) return false;
        var view = new NavigationTerrain(p, false, true);
        for (var dir : Direction.Plane.HORIZONTAL) {
            var at = here.relative(dir).above();
            if (!permitted(p, at) || !permitted(p, at.above()) || !permitted(p, at.above(2))
                    || !Sight.hits(Sight.ray(p, Vec3.atCenterOf(at), 3, ClipContext.Fluid.ANY), at)) continue;
            var wall = p.level().getBlockState(at);
            if (!wall.is(Blocks.SCULK)) continue;
            var lip = Vec3.atBottomCenterOf(at.above()).subtract(dir.getUnitVec3().scale(0.44));
            if (view.clear(lip.x, lip.y + 0.16, lip.z) && view.clear(lip.x, lip.y + 1.65, lip.z)
                    && view.clear(lip.x, lip.y + 2.25, lip.z)) {
                heading = dir;
                return true;
            }
        }
        return false;
    }

    // Only the witnessed underside of one dirt block in a three-high
    // recess can supply the missing step. Leave the floor intact.
    private Skill firstSupport(EntityPlayerMPFake p, int pick, BlockState floor) {
        var here = p.blockPosition();
        var cap = here.above(3);
        var aim = Vec3.atBottomCenterOf(cap).add(0, 0.05, 0);
        var hit = Sight.ray(p, aim, 4, ClipContext.Fluid.ANY);
        if (!permitted(p, here.above(2)) || !permitted(p, cap)
                || !Sight.hits(hit, cap) || hit.getDirection() != Direction.DOWN)
            return fail("no permitted overhead face for the first lift");
        var dirt = p.level().getBlockState(cap);
        if (!SupportPickup.suitable(floor, p.level().getBlockState(here.above(2)), dirt)
                || falling(p, here) || LavaWatch.exposed(p, cap) != null)
            return fail("no safe dirt for the first lift");
        var dig = cut(p, cap, dirt, aim, pick);
        if (dig instanceof Excavate) pickup = new SupportPickup(here);
        return dig;
    }

    private Skill lift(EntityPlayerMPFake p, int pick) {
        return lift(p, pick, false);
    }

    private Skill lift(EntityPlayerMPFake p, int pick, boolean noSide) {
        var here = p.blockPosition();
        var material = LedgeExit.material(p);
        boolean first = material == null && noSide && rescue && !bank && !rim && !raiseAfterSlip && !siteBank
                && reconnect == null && pickup == null && lifts == 0 && steps == 0 && here.getY() == startY
                && p.getInventory().getFreeSlot() >= 0;
        if (material == null && !first || lifts >= 8 || !permitted(p, here) || !permitted(p, here.below())
                || !Sight.sees(p, here.below()) || !p.level().getBlockState(here).isAir())
            return fail("no dry support or spare climbing block");
        var support = p.level().getBlockState(here.below());
        if (first) return firstSupport(p, pick, support);
        if (pickup != null && lifts == 0 && (!natural(support) || falling(p, here)))
            return fail("unstable first lift");
        if (!passageWall(support) && !(support.is(Blocks.SCULK) && shelf(p, here)))
            return fail("unverified climbing surface");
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
            if (pickup != null && lifts == 0) return fail("first lift obstructed after the cut");
            if (rim) {
                if (highBank && Sight.hits(hit, pos) && hit.getDirection() == Direction.DOWN) {
                    var cap = p.level().getBlockState(pos);
                    // The first layer of soil needs a new stack. Free a real
                    // slot, then use collected dirt for the next paid support.
                    if ((cap.is(Blocks.DIRT) || cap.is(Blocks.GRASS_BLOCK))
                            && !MenuActions.hasRoom(p, new ItemStack(Items.DIRT, 4))
                            && p.getInventory().countItem(Items.SHIELD) == 0 && carried.isEmpty()
                            && carried.hold(p, MineStore.stack(p))) return new BuildRow.Settle();
                    if ((!powderColumn && natural(cap) || Excavate.snowCap(cap)) && ++haulCuts <= rimSteps + 1)
                        return rescue ? cut(p, pos, cap, aim, Excavate.pick(p, Blocks.STONE.defaultBlockState()))
                                : Excavate.haul(tasks.claims(), pos, cap, aim);
                }
                var opening = new CanopyStep(tasks.claims());
                return Sight.hits(hit, pos) && opening.overhead(p, rise) ? opening : fail("blocked above the rim");
            }
            if (!Sight.hits(hit, pos) || !diggable(p, p.level().getBlockState(pos)))
                return fail("overhead obstruction at " + pos.toShortString() + " "
                        + (Sight.hits(hit, pos) ? p.level().getBlockState(pos).getBlock().getDescriptionId() : "occluded"));
            return cut(p, pos, p.level().getBlockState(pos), aim, pick);
        }
        centers = 0;
        checked = here.immutable();
        lifts++;
        return tasks.place(material, here).toStepOn().escapeStep();
    }

    private int sideLimit() { return shelfSpans == 0 ? 6 : 16; }

    private Skill sidestep(BlockPos side) {
        if (side == null || ++sidesteps > sideLimit()) return fail("no visible natural stair face");
        landing = side.getY();
        return step(side);
    }

    private boolean permitted(EntityPlayerMPFake p, BlockPos pos) {
        return (reconnect == null || !reconnect.tread(pos))
                && Protection.permits(p, pos) && !tasks.claims().inYard(pos) && !tasks.claims().building(pos)
                && !tasks.claims().building(pos.above());
    }
}
