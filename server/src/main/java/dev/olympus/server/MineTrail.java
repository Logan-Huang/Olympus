package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Remember only ground the miner stood on. Walk still has to see and validate every return step. */
final class MineTrail {
    private static final List<Direction> CARDINAL = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
    private final List<BlockPos> path = new ArrayList<>();
    private boolean returning;
    private boolean oreTrip;
    private BlockPos tunnelSide;
    private boolean restock;
    private int gemsAtDeparture = -1;
    private int uncutSteps;

    void explored(int y) {
        uncutSteps = y <= -46 ? Math.min(64, uncutSteps + 1) : 0;
    }
    void mined() { uncutSteps = 0; }
    boolean seekWall() { return uncutSteps >= 12; }
    boolean exhausted() { return uncutSteps >= 64; }
    private record Exit(BlockPos origin, Direction facing) {}
    private final LinkedHashSet<Exit> deadEnds = new LinkedHashSet<>();
    // A deeper stair is a wrong turn while searching for iron at Y 16,
    // not a failed passage. Forget this preference once the pick is ready.
    private final LinkedHashSet<Exit> ironTurns = new LinkedHashSet<>();

    void ironTurn(BlockPos origin, Direction facing) {
        ironTurns.add(new Exit(origin.immutable(), facing));
        while (ironTurns.size() > 16) ironTurns.removeFirst();
    }

    void deepShift() { ironTurns.clear(); }

    /** Three iron make the pickaxe and leave none for a shield. How long a miner looks for the fourth before it goes deeper. */
    static final int FOURTH_IRON = 1800;
    private int shieldUntil;

    boolean fourthIron(EntityPlayerMPFake p) {
        int tick = p.level().getServer().getTickCount();
        if (shieldUntil == 0) {
            shieldUntil = tick + FOURTH_IRON;
            Olympus.LOG.info("event=shield_iron agent={} at={}", p.getScoreboardName(), p.blockPosition().toShortString());
        }
        return tick < shieldUntil;
    }
    // Local to this expedition. An exposed lake below the staircase is a
    // reason to keep a level branch for a while, not forbid all deep mining.
    private final LinkedHashSet<BlockPos> hazards = new LinkedHashSet<>();

    void hazard(BlockPos seen) {
        if (seen.getY() > -46) return;
        hazards.add(seen.immutable());
        while (hazards.size() > 24) hazards.removeFirst();
    }

    int branchLevel(BlockPos here) {
        int level = Prospect.DIAMOND_LEVEL;
        for (var seen : hazards)
            if (seen.atY(here.getY()).distSqr(here) <= 24 * 24)
                level = Math.max(level, Math.min(-46, seen.getY() + 3));
        return level;
    }

    /** Remember failed approaches rather than spending the next shift walking back into the same gap. */
    void blocked(BlockPos origin, Direction facing) {
        deadEnds.add(new Exit(origin.immutable(), facing));
        while (deadEnds.size() > 128) deadEnds.removeFirst();
    }

    Direction branch(BlockPos origin, Direction preferred) {
        for (var dir : new Direction[]{preferred, preferred.getClockWise(), preferred.getCounterClockWise(),
                preferred.getOpposite()}) {
            if (avoidReturn(origin, dir)) continue;
            var next = origin.relative(dir);
            if (!path.contains(next) && !path.contains(next.above()) && !path.contains(next.below())) return dir;
        }
        return null;
    }

    void departure(int gems) {
        if (gemsAtDeparture < 0) gemsAtDeparture = gems;
        restock = false;
    }

    /** Gems to bring home for other people's first pickaxes, looked up once per decision. What came along from the
     * last trip found no chest, so on this one it is the miner's own. */
    void owe(int gems) { owed = gemsAtDeparture >= GemPlan.PICK ? 0 : gems; }
    int owed() { return owed; }
    private int owed;

    boolean newGems(int gems) { return gemsAtDeparture >= 0 && gems > gemsAtDeparture; }

    /** A short find can go straight to storage. Take a batch from a deep branch before climbing
     * hundreds of treads, unless food, health, free slots or remaining pick life demand a return. */
    boolean shouldBank(EntityPlayerMPFake p) {
        int gems = p.getInventory().countItem(Items.DIAMOND);
        if (!newGems(gems)) return false;
        if (owed > 0 && FieldKit.diamondPick(p)
                && gems - FieldKit.pickFund(p) - GemPlan.toolFund(FieldKit.gemKit(p)) >= owed) return true;
        var reserve = FieldKit.reserve(p, this);
        return returning || gems >= reserve.bankAt(FieldKit.diamondPick(p), p.getHealth(), p.getFoodData().getFoodLevel())
                || path.size() < 32 || nearLimit()
                // A heavy pack can first try the mine-side chest. Civilization
                // still orders the ascent if that does not free enough slots.
                || p.getHealth() <= 12 || p.getFoodData().getFoodLevel() <= 11
                || !reserve.canWorkBranch() && !(reserve.needsRockPick() && Prospect.stone(p) >= 3);
    }

    // Counted orders can require more than one vein. Do not trigger the
    // automatic trip home until the full amount is in hand.
    void partialLoad(int gems) {
        if (!returning && newGems(gems)) gemsAtDeparture = gems;
    }

    boolean avoidReturn(BlockPos feet, Direction facing) {
        var exit = new Exit(feet, facing);
        return deadEnds.contains(exit) || ironTurns.contains(exit);
    }

    void retry(BlockPos feet, Direction facing) {
        deadEnds.remove(new Exit(feet, facing));
        ironTurns.remove(new Exit(feet, facing));
    }

    void rejectBranch(int limit) {
        if (path.size() < 2) return;
        int first = Math.max(0, path.size() - limit);
        for (int i = first; i < path.size() - 1; i++) {
            var from = path.get(i);
            var to = path.get(i + 1);
            for (var direction : Direction.Plane.HORIZONTAL)
                if (from.relative(direction).atY(to.getY()).equals(to)) blocked(from, direction);
        }
    }
    private int spans;
    private BlockPos lastSpan;

    private static FieldNotes.Point point(BlockPos pos) {
        return new FieldNotes.Point(pos.getX(), pos.getY(), pos.getZ());
    }

    private static BlockPos position(FieldNotes.Point point) { return new BlockPos(point.x(), point.y(), point.z()); }

    FieldNotes snapshot(int turns, List<BlockPos> plots) {
        return new FieldNotes(1, path.stream().map(MineTrail::point).toList(),
                deadEnds.stream().map(e -> new FieldNotes.Exit(point(e.origin()), CARDINAL.indexOf(e.facing()))).toList(),
                gemsAtDeparture, returning, spans, lastSpan == null ? null : point(lastSpan), Math.floorMod(turns, 4),
                plots.stream().map(MineTrail::point).toList());
    }

    /** The stones of the crew that lie in this stair. */
    List<LaidStone> stones(net.minecraft.server.MinecraftServer server) { return TrailWalk.stones(server, path); }

    void restore(FieldNotes notes, BlockPos here) {
        var resume = notes.pathFrom(point(here));
        if (resume.isEmpty()) return;
        for (var p : resume) path.add(position(p));
        for (var e : notes.deadEnds()) blocked(position(e.from()), CARDINAL.get(e.facing()));
        gemsAtDeparture = notes.initialGems();
        returning = notes.returning();
        spans = notes.spans();
        lastSpan = notes.bridge() == null ? null : position(notes.bridge());
    }

    int remainingSpans() { return 8 - spans; }
    boolean canSpan() { return remainingSpans() > 0; }
    void crossed(BlockPos landing) {
        spans++;
        lastSpan = landing.immutable();
    }

    boolean nearBridge(BlockPos feet) {
        return lastSpan != null && feet.getY() == lastSpan.getY() && feet.distManhattan(lastSpan) < 3;
    }

    // A supply run or emergency retreat can end several blocks back along the same
    // tunnel. A distant landing reconnects only if it exactly matches a witnessed step.
    private void reconnect(BlockPos here) {
        if (path.isEmpty() || path.getLast().equals(here)) return;
        int previous = path.lastIndexOf(here);
        if (previous >= 0) path.subList(previous + 1, path.size()).clear();
        else if (path.getLast().distSqr(here) > 9) reset();
    }

    /** The first tread lies under open sky. Nobody has to cut a way up from there. */
    private boolean daylight;

    void record(EntityPlayerMPFake p, BlockPos pos) {
        record(pos);
        if (path.size() == 1) daylight = p.level().canSeeSky(pos);
    }

    void record(BlockPos pos) {
        if (lowest == Integer.MAX_VALUE || pos.getY() <= lowest - 4) {
            lowest = pos.getY();
            rounds = 0;
        }
        reconnect(pos);
        if (lastSpan != null && pos.distManhattan(lastSpan) > 3) { lastSpan = null; spans = 0; }
        int previous = path.lastIndexOf(pos);
        if (previous >= 0) path.subList(previous + 1, path.size()).clear();
        else {
            if (path.size() >= FieldNotes.TRAIL_LIMIT) {
                path.removeFirst();
                daylight = false;
            }
            path.add(pos.immutable());
        }
        if (path.size() == 1) daylight = false;
    }

    /** The way out that the crew knows from here, for somebody who has lost their own or whose own begins down in a cave. @param steps the first one first */
    void guide(List<Footpaths.Stand> steps) {
        reset();
        for (int i = Math.min(steps.size(), FieldNotes.TRAIL_LIMIT) - 1; i >= 0; i--) path.add(new BlockPos(steps.get(i).x(), steps.get(i).y(), steps.get(i).z()));
        daylight = false;
    }

    boolean active() { return !path.isEmpty(); }
    /** The tread to which the way home leads next. */
    BlockPos last() { return path.getLast(); }
    void miningOre(boolean ore) { oreTrip = ore; }
    boolean miningOre() { return active() && oreTrip; }
    List<BlockPos> witnessedSteps() { return List.copyOf(path); }
    BlockPos deepLanding(BlockPos here) {
        for (var at : path) if (at.getY() <= -46) return at;
        return here;
    }

    // A failed first cut leaves a single stance, not an underground expedition.
    // Keep its rejected headings, but permit a new entrance search on the surface.
    void leaveStart(BlockPos here) {
        if (path.size() == 1 && path.getFirst().equals(here) && !returning) {
            path.clear();
            oreTrip = false;
            gemsAtDeparture = -1;
        }
    }
    int length() { return path.size(); }
    /** Where this way comes out. */
    BlockPos entrance() { return path.getFirst(); }
    boolean nearLimit() { return length() >= FieldNotes.TRAIL_LIMIT - 80; }

    /** The last observed step, never a guessed tunnel direction. */
    Direction heading(BlockPos here) {
        if (path.size() < 2 || !here.equals(path.getLast())) return null;
        var previous = path.get(path.size() - 2);
        for (var side : CARDINAL)
            if (previous.relative(side).atY(here.getY()).equals(here)) return side;
        return null;
    }
    boolean reachesRavine() { return ravineLip != null && active() && path.contains(ravineLip); }
    private BlockPos ravineLip;
    void enterRavine(BlockPos lip) { ravineLip = lip.immutable(); }
    boolean returning() { return returning; }
    boolean restock() { return restock; }

    /** The recorded entrance can itself still be underground. A depleted
     * trail has no earlier waypoint to retry after a failed local search. */
    boolean blockedReturn(int attempts, String failure) {
        // Backtracking a spent branch also uses Ascent, but doesn't set returning.
        // Once a real walk and its retry both failed, don't send the miner back
        // toward the same absent landing, capped jump, or obstructed corridor.
        if (active() && failure.startsWith("returning from the mine")) {
            if (failure.endsWith(" flooded turn")) return true;
            if (attempts < 2) return false;
            return failure.endsWith(" UNSAFE") || failure.endsWith(" UNREACHABLE")
                    || failure.endsWith(" STUCK") || failure.contains(" steps stair to ")
                    || failure.endsWith(" displaced from the stair") || failure.endsWith(" missed the tread");
        }
        if (!failure.startsWith("following the stairs home")) return false;
        return returning && attempts >= 3 || restock && !active() && attempts > 0
                && failure.contains("no visible way out");
    }

    BlockPos tunnelSide() { return restock ? tunnelSide : null; }

    int returnCuts(int currentY) {
        return returnCuts(currentY, 0);
    }

    int returnCuts(int currentY, int kits) {
        // A long branch follows a tunnel the miner already cleared. Budget
        // repairs for the descent and bridges without pricing every flat
        // section as another staircase. Keep the full path for the walk.
        return MiningReserve.returnCuts(path.isEmpty() ? currentY : path.getFirst().getY(), Math.min(length(), 216), spans, kits, daylight && active());
    }

    // Packing a table can leave the miner one step back along the tunnel. Resume from
    // the last witnessed face before choosing a branch or the way ahead looks visited.
    Skill resume(BlockPos here) {
        if (returning || path.size() < 2 || !here.equals(path.get(path.size() - 2))
                || here.distSqr(path.getLast()) > 2) return null;
        return new Walk(path.getLast(), 0.41, true);
    }

    // The solid block below each remembered position is part of the route home.
    boolean tread(BlockPos block) { return path.contains(block.above()); }

    /**
     * Where to back off to from seen lava: the first earlier tread, walking back at most 12, that is at
     * least {@code clearance} blocks from it. Lava keeps spreading after it is seen, so one tread is not
     * enough. Without such a tread, the farthest earlier tread that is further from the lava than here.
     */
    Skill retreat(Tasks tasks, BlockPos here, BlockPos lava, int clearance) {
        int at = path.lastIndexOf(here);
        var away = new double[path.size()];
        for (int i = 0; i < away.length; i++) away[i] = path.get(i).distSqr(lava);
        int pick = LavaClearance.retreat(away, at < 0 ? path.size() : at, here.distSqr(lava), clearance);
        if (pick < 0) return null;
        int steps = path.size() - pick;
        rejectBranch(steps);
        // A direct walk to a point two or more treads above us cannot see
        // through the ceiling of a stair. Climb each known tread in order.
        if (path.get(pick).getY() != here.getY()) return new Ascent(tasks, steps);
        return new Walk(path.get(pick), 0.4);
    }

    /** How often this trip has come upon the deep dark. */
    private int dark;
    /** The lowest tread so far, and how often the miner has backed up since. */
    private int lowest = Integer.MAX_VALUE, rounds;

    /**
     * Away from sculk. The deep dark is wide, and a turn a few steps back leads into more of it on every side. From the third
     * time on it is a long way back, to where a new stair comes down somewhere else.
     */
    Skill leaveDark(Tasks tasks, BlockPos here, BlockPos seen) {
        if (++dark < 3 || path.size() < 2) return retreat(tasks, here, seen, 12);
        int at = path.lastIndexOf(here);
        var away = new double[path.size()];
        for (int i = 0; i < away.length; i++) away[i] = path.get(i).distSqr(seen);
        int pick = LavaClearance.before(away, at < 0 ? path.size() : at, dark < 5 ? 32 : 64);
        int steps = path.size() - pick;
        rejectBranch(steps);
        Olympus.LOG.info("event=deep_dark_left at={} to={} steps={} times={}", here.toShortString(), path.get(pick).toShortString(), steps, dark);
        return new Ascent(tasks, steps);
    }

    Skill backtrack(Tasks tasks, EntityPlayerMPFake p) {
        // A successful level lava retreat uses one Walk and can finish
        // several treads behind the face. Match the actual recorded landing
        // before treating the gap as a lost stair and digging up into the pool.
        if (!returning && path.size() > 1 && path.contains(p.blockPosition()))
            reconnect(p.blockPosition());
        if (returning || path.size() < 2 || path.getLast().distSqr(p.blockPosition()) > 9) return null;
        // Six steps can leave us above the same ravine. After multiple
        // rejected faces in that pocket, return to new ground in one walk.
        int nearby = 0;
        for (var end : deadEnds) if (end.origin().distSqr(p.blockPosition()) <= 100 && ++nearby >= 6) break;
        // At the depth of the diamonds itself there is nothing lower to find.
        if (p.getBlockY() > -46) rounds++;
        int limit = Math.min(LavaClearance.retrace(rounds, nearby >= 6 ? 18 : 6), path.size());
        if (rounds >= 5) Olympus.LOG.info("event=mine_retraced agent={} at={} steps={} times={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), limit, rounds);
        rejectBranch(limit);
        return new Ascent(tasks, limit);
    }

    void reset() {
        uncutSteps = 0;
        dark = rounds = 0;
        lowest = Integer.MAX_VALUE;
        path.clear();
        oreTrip = false;
        ravineLip = null;
        restock = false;
        tunnelSide = null;
        gemsAtDeparture = -1;
        deadEnds.clear();
        ironTurns.clear();
        hazards.clear();
        spans = 0;
        lastSpan = null;
        returning = refused = false;
        barred = null;
    }

    /** So far from the entrance a miner in the open walks over to it. */
    static final int OVER = 24;
    /** The entrance that cannot be reached over the ground from where this miner came out. */
    private BlockPos barred;

    /**
     * Out in the open at the height of the entrance and close to it, while the known way leads a long way round. A ravine is open to the sky
     * as well, so the height counts, and only who gets to the entrance on foot is home: from there the way to the site is known.
     */
    static boolean beside(BlockPos here, BlockPos entrance, int left) { return level(here, entrance) && left > 2 * far(here, entrance) + 8; }

    /** At the height of the entrance and close to it. */
    static boolean level(BlockPos here, BlockPos entrance) { return Math.abs(here.getY() - entrance.getY()) <= 4 && far(here, entrance) <= OVER; }

    /**
     * Out of the mine, and not in the shaft below its mouth, where the sky is just as bright: one miner three blocks under the entrance was taken for home,
     * lost the known way and stood there for the rest of a house.
     */
    static boolean out(BlockPos here, BlockPos entrance) { return level(here, entrance) && here.getY() >= entrance.getY() - 1; }

    private static double far(BlockPos here, BlockPos entrance) { return Math.hypot(here.getX() - entrance.getX(), here.getZ() - entrance.getZ()); }

    /** The way home has just come to nothing at a tread. */
    private boolean refused;

    /**
     * Out in the daylight at the height of the entrance is home, when the last treads cannot be reached. One miner tried the same tread two
     * blocks below 22 times, for 3,000 ticks, with the grass under the feet.
     */
    private boolean outside(EntityPlayerMPFake p) {
        if (!refused || !returning || path.isEmpty() || !p.onGround() || !out(p.blockPosition(), path.getFirst())
                || p.level().getBrightness(LightLayer.SKY, p.blockPosition()) < 10) return false;
        Olympus.LOG.info("event=mine_home agent={} at={} entrance={} steps={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                path.getFirst().toShortString(), path.size());
        path.clear();
        arrived();
        return true;
    }

    /** Out of the mine by another way than this one. */
    void leave(EntityPlayerMPFake p) {
        Olympus.LOG.info("event=mine_left agent={} at={} entrance={} steps={}", p.getScoreboardName(), p.blockPosition().toShortString(), path.getFirst().toShortString(), path.size());
        path.clear();
        arrived();
    }

    private void arrived() {
        refused = false;
        barred = null;
        oreTrip = false;
        if (returning) hazards.clear();
        ravineLip = null;
        restock = returning;
        uncutSteps = 0;
        dark = rounds = 0;
        lowest = Integer.MAX_VALUE;
        returning = false;
        gemsAtDeparture = -1;
        spans = 0;
        lastSpan = null;
    }

    // Resolve a spent one-cell trail before the scheduler selects a surface
    // return. Reopening a prospect at that same cell used to report success
    // forever with one or two slots available and never climb out.
    Civilization.Decision bankLoad(Tasks tasks, EntityPlayerMPFake p) {
        if (!returning && !(active() && Prospect.packHeavy(p))) return null;
        return retrace(tasks, p, newGems(p.getInventory().countItem(Items.DIAMOND)), true);
    }

    /**
     * Up here already, by another way than this trail, which begins in a cave far below. One miner had cut a stair to the open and then walked all the way
     * down to that entrance.
     */
    static boolean emerged(BlockPos here, BlockPos entrance, int sky) {
        return sky >= 10 && here.getY() >= HomeStores.SURFACE && entrance.getY() <= here.getY() - MinerCall.HIGHER && entrance.getY() < HomeStores.SURFACE;
    }

    Civilization.Decision retrace(Tasks tasks, EntityPlayerMPFake p, boolean diamond, boolean resupply) {
        if (outside(p)) return null;
        if (active() && emerged(p.blockPosition(), path.getFirst(), p.level().getBrightness(LightLayer.SKY, p.blockPosition()))) {
            leave(p);
            return null;
        }
        reconnect(p.blockPosition());
        if (path.isEmpty()) return null;
        if (!returning && !diamond && !resupply) return null;
        if (!returning && diamond && path.size() >= 2) {
            // Preserve the shared entrance and the entire descent. Retire only the spent branch.
            int turn = path.size() - 2;
            while (turn > 0 && turn > path.size() - 12 && path.get(turn - 1).getY() == path.get(turn).getY()) turn--;
            var mouth = path.get(turn);
            var first = path.get(turn + 1).atY(mouth.getY());
            for (var direction : Direction.Plane.HORIZONTAL)
                if (mouth.relative(direction).equals(first)) blocked(mouth, direction);
        }
        if (path.size() > 1) tunnelSide = path.get(1);
        returning = true;
        if (path.size() == 1 && p.blockPosition().equals(path.getFirst())) {
            path.clear();
            arrived();
            return null;
        }
        var goal = new Civilization.Goal(diamond ? "Bring the diamond back to the mine entrance" : "Return for supplies",
                List.of("Retrace the tunnel", "Reach the mine entrance"), path.size() > 2 ? 0 : 1,
                "Y " + p.getBlockY() + " · " + path.size() + " waypoints left", "");
        var repair = repairLip(p, tasks, path.getLast());
        return new Civilization.Decision(goal, repair != null ? repair : new Ascent(tasks, LEG, true));
    }

    /** A broken landing can put the miner directly below the final jump to
     * a saved step. Make room above the feet first, then pay for a support.
     * A repair never consumes a waypoint. Recheck it on the next decision. */
    private Skill repairLip(EntityPlayerMPFake p, Tasks tasks, BlockPos next) {
        var here = p.blockPosition();
        if (next.getY() != here.getY() + 2 || next.atY(here.getY()).distManhattan(here) != 1
                || !p.onGround() || !Farm.ready(p) || LedgeExit.material(p) == null) return null;
        var claims = tasks.claims();
        var lip = next.below();
        for (var cell : List.of(here, here.below(), lip, next))
            if (!Protection.permits(p, cell) || claims.inYard(cell) || claims.building(cell)) return null;
        if (!Sight.sees(p, lip)) return null;
        var wall = p.level().getBlockState(lip);
        if (!Excavate.stairRock(wall) && !Excavate.soil(wall)) return null;
        var repair = LedgeExit.repair(p, tasks);
        if (repair != null) return repair;
        if (!CaveAscent.minePassage(p)) return null;
        var aim = p.getEyePosition().add(0, 2.25, 0);
        var hit = Sight.ray(p, aim, 4, net.minecraft.world.level.ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK
                || hit.getDirection() != Direction.DOWN) return null;
        var cap = hit.getBlockPos();
        if (!(cap.equals(here.above(2)) || cap.equals(here.above(3))) || !Protection.permits(p, cap)
                || claims.inYard(cap) || claims.building(cap) || tread(cap)) return null;
        var rock = p.level().getBlockState(cap);
        int pick = Excavate.pick(p, rock);
        if (!Excavate.stairRock(rock) || pick < 0) return null;
        return Excavate.rescue(claims, cap, rock, net.minecraft.world.phys.Vec3.atBottomCenterOf(cap).add(0, 0.02, 0), pick);
    }

    /** After so many treads somebody hungry or hurt stops for the meal that the next decision may bring. */
    private static final int LEG = 12;

    /**
     * Whether the way home goes on without a stop. It used to end after every twelve treads, and the miner stood on the stair for 20 to 28 ticks
     * until the next round of decisions sent them on up the same stair, 7 to 12 times. An order and a stop end the way at any tread, as ever.
     */
    static boolean goesOn(int food, float health) { return food > 12 && health > 16; }

    private final StairQueue queue = new StairQueue();

    /** Ticks in one place on the way home until somebody else than the climb may help. */
    static final int STILL = 600;
    /** Kept from one climb to the next, or whoever fails again and again would never have stood still. */
    private BlockPos stood;
    private int still;
    private boolean inside;

    /** @param p on the way up, once a tick */
    private void moves(EntityPlayerMPFake p) {
        still = moved(stood, p.blockPosition()) ? 0 : still + 1;
        if (still == 0) stood = p.blockPosition();
        inside = p.getBlockY() < HomeStores.SURFACE || p.level().getBrightness(LightLayer.SKY, p.blockPosition()) < 10;
    }

    /** Farther than a step to and fro. */
    static boolean moved(BlockPos stood, BlockPos here) { return stood == null || stood.distManhattan(here) > 2; }

    private final class Ascent extends JobSteps {
        private final Tasks tasks;
        private final int limit;
        /** All the way to the entrance, not only a part of a branch. */
        private final boolean home;
        private int steps;
        private int stride = 1;
        /** Up to this tread each one is looked at by itself. */
        private int single;
        private boolean bypass;
        private boolean lowered;
        private BlockPos repaired;
        /** Ticks for the way back onto the stair from beside it. */
        private static final int BESIDE = 160;
        /** A tread that a single step does not reach, and the time spent on an ordinary walk to it. */
        private BlockPos beside;
        private int strayed;
        /** No single step since the last run. */
        private boolean ran;
        private BlockPos intermediate;
        private BlockPos walking;
        private boolean centering;
        private boolean recenter;
        private String obstruction;
        private Walk over;
        /** How often this tread has been tried again, because somebody got in the way or the body slid back by one. */
        private int again;
        private static final int AGAIN = 4;
        Ascent(Tasks tasks, int limit) { this(tasks, limit, false); }
        Ascent(Tasks tasks, int limit, boolean home) { this.tasks = tasks; this.limit = limit; this.home = home; }
        /** Treads that may still be taken in this leg. */
        private int left() { return home ? path.size() : Math.min(limit - steps, path.size()); }
        @Override String name() { return "returning from the mine · " + steps + " steps"; }
        /**
         * The walls of a stair are no hole. Six miners stood before a dam on their own stair, were taken for trapped after 20 to 50 ticks, and cut a shaft beside
         * it for 1,000 to 1,500 ticks, up to 30 blocks off the trail. Near the surface, by daylight, a pit is one all the same, and so is a stair on which
         * nobody has moved for half a minute.
         */
        @Override public boolean leavesHoles() { return inside && still < STILL; }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            moves(p);
            // Commit each crossed tread as it is reached. If a knockback or a
            // cave-in interrupts a sprint, the next stair is still accurate.
            if (walking != null && stride > 1 && p.onGround() && path.getLast().equals(p.blockPosition())) {
                path.removeLast();
                stride--;
                steps++;
            }
            if (walking != null && p.onGround() && walking.getY() > p.getBlockY() + 1) {
                // Pushed back by one tread, it goes on from there.
                if (walking.getY() == p.getBlockY() + 2 && walking.atY(p.getBlockY()).distManhattan(p.blockPosition()) <= 2 && again++ < AGAIN) {
                    drop(p);
                    forgetStep();
                    return Outcome.RUNNING;
                }
                // A fall during a walk invalidates its target. Stop before walking into
                // the gap. The next decision replans from our actual footing.
                return refuse(p, "displaced from the stair", walking);
            }
            var tread = walking;
            if (tread != null && tread.equals(beside) && ++strayed > BESIDE) return refuse(p, "no way back onto the stair", tread);
            var result = super.tick(p);
            return result == Outcome.FAILED ? refuse(p, null, tread) : result;
        }
        private void forgetStep() {
            walking = intermediate = null;
            lowered = bypass = centering = false;
            stride = 1;
        }
        /** Whoever fills the next tread, or one of the two corners of a turn whose tread is missing in the notes. */
        private Player ahead(EntityPlayerMPFake p, BlockPos next) {
            var here = p.blockPosition();
            var mate = StairQueue.on(p, next);
            if (mate != null || next.getY() != here.getY() + 2 || Math.abs(next.getX() - here.getX()) != 1 || Math.abs(next.getZ() - here.getZ()) != 1) return mate;
            mate = StairQueue.on(p, new BlockPos(here.getX(), here.getY() + 1, next.getZ()));
            return mate != null ? mate : StairQueue.on(p, new BlockPos(next.getX(), here.getY() + 1, here.getZ()));
        }
        private boolean waits(EntityPlayerMPFake p, Player mate, BlockPos next) {
            return !StairQueue.first(p.position(), mate.position(), next) && queue.waits(mate.getUUID(), mate.blockPosition(), p.level().getServer().getTickCount());
        }
        /** Keys up behind somebody. Whoever comes after does the same, and the whole stair goes on when the first one does. */
        private final class Behind implements Skill {
            private final BlockPos next;
            private final String who;
            Behind(BlockPos next, Player mate) { this.next = next; who = mate.getScoreboardName(); }
            @Override public Outcome tick(EntityPlayerMPFake p) {
                var mate = ahead(p, next);
                return mate != null && waits(p, mate, next) ? Outcome.RUNNING : Outcome.SUCCESS;
            }
            @Override public String detail() { return "behind " + who; }
            @Override public void stop(EntityPlayerMPFake p) {}
        }
        /** The reason of a walk is one word. What the eyes meet at the tread says the rest. */
        private Outcome refuse(EntityPlayerMPFake p, String reason, BlockPos tread) {
            if (reason != null) fail(reason);
            if (refused) return Outcome.FAILED;
            refused = true;
            if (tread != null) Olympus.LOG.info("event=tread_refused agent={} at={} own={} wet={} fire={} hp={} tread={} floor={} feet={} head={} over={} left={} ran={} why=\"{}\"", p.getScoreboardName(),
                    p.blockPosition().toShortString(), p.getInBlockState().getBlock().getDescriptionId(), p.isInWater(), p.isOnFire(), p.getHealth(), tread.toShortString(),
                    visible(p, tread.below()), visible(p, tread), visible(p, tread.above()), visible(p, p.blockPosition().above(2)), path.size(), ran, detail());
            return Outcome.FAILED;
        }
        @Override Skill next(EntityPlayerMPFake p) {
            if (obstruction != null) return fail(obstruction);
            if (recenter) {
                recenter = false;
                centering = true;
                return new Walk(p.blockPosition(), 0.15, true);
            }
            if (path.isEmpty() || steps >= limit && !(home && goesOn(p.getFoodData().getFoodLevel(), p.getHealth()))) return null;
            if (returning && p.onGround() && !path.getFirst().equals(barred) && beside(p.blockPosition(), path.getFirst(), path.size())
                    && p.level().getBrightness(LightLayer.SKY, p.blockPosition()) >= 10) {
                Olympus.LOG.info("event=mine_left agent={} at={} entrance={} steps={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                        path.getFirst().toShortString(), path.size());
                over = new Walk(path.getFirst(), 2);
                return over;
            }
            var last = path.get(path.size() - (bypass ? 2 : 1));
            if (last.distSqr(p.blockPosition()) > 9) return fail("lost the trail");
            // A lava stream spreading across a bend is not a clear route,
            // even if the first tread remains dry. Stop before walking right
            // up to it. Check only directly visible, recorded positions.
            int lookahead = Math.min(3, left());
            for (int n = 1; n <= lookahead; n++) {
                var tread = path.get(path.size() - n);
                if (LavaWatch.visible(p, tread, 0) == null) continue;
                hazard(tread);
                return fail("flooded turn");
            }
            // Another miner may have cut the floor out of a level branch.
            // At the lower elevation follow a witnessed dry floor under
            // the old tread, keeping the saved point until actual arrival.
            if (!bypass && lowerFloor(p, last)) {
                lowered = true;
                walking = last.below();
                return new Walk(walking, 0.41, true);
            }
            // The capped jump check applies only to a one-block rise. A setback can
            // leave two stairs to the next saved point. Do not pop it on the first jump.
            var middle = point(p.blockPosition()).middleStair(point(last));
            intermediate = middle == null ? null : position(middle);
            // A missing tread at a turn leaves the next recorded landing two
            // above and one diagonal away. Use a witnessed side step only.
            // Do not fill an inferred corner or pop either waypoint yet.
            if (intermediate == null) intermediate = corner(p, last);
            if (intermediate != null) last = intermediate;
            // A tread on which somebody stands is not gone. If they do not go on for a while, the way ends here as at any other obstacle.
            var mate = ahead(p, last);
            if (mate != null && !StairQueue.first(p.position(), mate.position(), last))
                return waits(p, mate, last) ? new Behind(last, mate) : fail("stair to " + last.toShortString() + " is taken by " + mate.getScoreboardName());
            // Somebody has filled this tread, and we stand on top of it.
            if (!bypass && intermediate == null && path.size() > 1 && p.onGround() && p.blockPosition().equals(last.above())) {
                path.removeLast();
                last = path.getLast();
            }
            // The block under this tread is gone, and we stand in its place. Nobody can walk up from there.
            // The same with the next tread, when the one between has gone altogether.
            if (!bypass && intermediate == null && p.onGround() && (p.blockPosition().equals(last.below()) || twoUp(p.blockPosition(), last)) && !last.equals(repaired)
                    && Pillar.material(p) >= 0) {
                repaired = last;
                return Pillar.shaft(p.blockPosition(), tasks.claims());
            }
            if (!bypass && falling(p, last)) return new Settle(last);
            if (!bypass && dammed(p, last)) return fail("flooded turn");
            var filled = bypass ? null : reopen(p, last);
            if (filled != null) return filled;
            if (!bypass && !last.equals(repaired)) {
                var fix = repair(p, last);
                if (fix != null) {
                    // The centre can be on dry ground while the player's toes still
                    // project into the gap and would invalidate a vanilla placement.
                    if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(last.below()))) {
                        if (centering) return fail("no room to repair the stair");
                        centering = true;
                        return new Walk(p.blockPosition(), 0.15, true);
                    }
                    repaired = last;
                    return fix;
                }
            }
            if (!bypass && intermediate == null && steps >= single && p.onGround() && StairRun.clear(p, path, p.blockPosition())) {
                walking = null;
                return new StairRun(path, p.blockPosition(), left());
            }
            // One-block waypoints used to stop and face away from the route
            // every tread. On a straight, witnessed level tunnel keep moving.
            stride = !bypass && intermediate == null && steps >= single ? corridor(p, last) : 1;
            walking = stride > 1 ? path.get(path.size() - stride) : last;
            if (stride > 1) return new Walk(walking, 0.5);
            return last.equals(beside) ? new Walk(last, 0.41) : new Walk(last, 0.41, true);
        }

        private boolean lowerFloor(EntityPlayerMPFake p, BlockPos saved) {
            if (!returning || path.size() < 2 || !p.onGround() || saved.getY() != p.getBlockY() + 1
                    || saved.below().distManhattan(p.blockPosition()) != 1) return false;
            var next = path.get(path.size() - 2);
            if (next.getY() != saved.getY() || next.distManhattan(saved) != 1
                    || !Protection.permits(p, saved.below()) || !Protection.permits(p, saved.below(2))) return false;
            var view = new NavigationTerrain(p, false, true).lavaMargin();
            return view.at(new NavigationRoute.Cell(saved.getX(), saved.getZ())).level(p.getY());
        }

        private int corridor(EntityPlayerMPFake p, BlockPos first) {
            var here = p.blockPosition();
            int count = Math.min(9, left());
            if (count < 3 || here.getY() != first.getY() || here.distManhattan(first) != 1) return 1;
            var along = first.subtract(here);
            var terrain = new NavigationTerrain(p, false);
            int run = 0;
            for (int i = 1; i <= count; i++) {
                var pos = path.get(path.size() - i);
                if (!pos.equals(here.offset(along.getX() * i, 0, along.getZ() * i))
                        || !Protection.permits(p, pos) || !Protection.permits(p, pos.below())
                        || !terrain.at(new NavigationRoute.Cell(pos.getX(), pos.getZ())).level(p.getY())) break;
                run++;
            }
            return run >= 3 ? run : 1;
        }

        private BlockPos corner(EntityPlayerMPFake p, BlockPos goal) {
            var here = p.blockPosition();
            if (goal.getY() != here.getY() + 2 || Math.abs(goal.getX() - here.getX()) != 1
                    || Math.abs(goal.getZ() - here.getZ()) != 1) return null;
            var view = new NavigationTerrain(p, false, true);
            var ground = view.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
            for (var pos : List.of(new BlockPos(here.getX(), here.getY() + 1, goal.getZ()),
                    new BlockPos(goal.getX(), here.getY() + 1, here.getZ()))) {
                if (pos.equals(path.getLast()) || !Protection.permits(p, pos) || !Protection.permits(p, pos.below())) continue;
                var step = view.at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
                if (step.level(pos.getY()) && step.reachableFrom(ground, pos.getY())) return pos;
            }
            return null;
        }

        /** Blocks that this climb takes out of the way, gravel by itself, and the last of them until the climb has looked what is behind it. */
        private static final int STONES = 4, GRAVEL = 12, DAM = 8;
        private int reopened, shovelled, undammed;
        private BlockPos opened;

        /**
         * Somebody of the crew has laid a stone or earth where the way goes, to get up on it or to cross the stair. Two miners who found one on a tread cut
         * stairs of their own for 3,000 ticks. It comes out again, from the tread, over it and over the head that has to jump, with the bare hand if there is
         * no pick, and with a full pack it is left lying. A stone that was laid for anything else stays: most of those down here hold back water. Gravel and
         * sand that have come down go too, but not from over the own head.
         */
        private Skill reopen(EntityPlayerMPFake p, BlockPos feet) {
            var here = p.blockPosition();
            var hole = opened;
            opened = null;
            if (hole != null && p.level().getBlockState(hole).isAir() && (LavaWatch.exposed(p, hole) != null || LavaWatch.water(p, hole) != null)) {
                // It held something back after all. Shut again it is a dam, and nobody takes it out a second time.
                reopened = STONES;
                shovelled = GRAVEL;
                for (var stone : List.of("cobblestone", "cobbled_deepslate"))
                    if (p.getInventory().countItem(stone.equals("cobblestone") ? Items.COBBLESTONE : Items.COBBLED_DEEPSLATE) > 0) return tasks.place(stone, hole);
            }
            if (!p.onGround() || !next(here, feet)) return null;
            for (var pos : room(here, feet)) {
                var state = p.level().getBlockState(pos);
                if (state.getCollisionShape(p.level(), pos).isEmpty()) continue;
                if (tasks.claims().dams.has(pos)) {
                    var dam = undammed < DAM ? OpenDam.at(p, tasks.claims(), pos) : null;
                    if (dam != null) undammed++;
                    return dam;
                }
                boolean gravel = Excavate.loose(state);
                if (gravel ? shovelled >= GRAVEL || pos.getY() > here.getY() + 1 && pos.getX() == here.getX() && pos.getZ() == here.getZ() || p.getBlockY() >= HomeStores.SURFACE && !Walk.roofed(p)
                        : reopened >= STONES || !TrailWalk.isStep(p, pos, state) || !Excavate.breachable(state) || Excavate.ore(state)) return null;
                var aim = net.minecraft.world.phys.Vec3.atCenterOf(pos);
                if (tasks.claims().building(pos) || tasks.claims().inYard(pos) || !Protection.permits(p, pos)
                        || !Sight.hits(Sight.ray(p, aim, 4, net.minecraft.world.level.ClipContext.Fluid.ANY), pos)) return null;
                if (gravel) shovelled++;
                else reopened++;
                opened = pos;
                return Excavate.breach(tasks.claims(), pos, state, aim).waste();
            }
            return null;
        }

        private static boolean twoUp(BlockPos here, BlockPos tread) { return tread.getY() == here.getY() + 2 && tread.atY(here.getY()).distManhattan(here) == 1; }

        private static boolean next(BlockPos here, BlockPos feet) { return feet.atY(here.getY()).distManhattan(here) == 1 && Math.abs(feet.getY() - here.getY()) <= 1; }

        /** What has to be open to get there. */
        private static List<BlockPos> room(BlockPos here, BlockPos feet) {
            return feet.getY() > here.getY() ? List.of(feet, feet.above(), here.above(2)) : List.of(feet.above(), feet);
        }

        /** Somebody has looked behind this dam, and the water is still there. */
        private boolean dammed(EntityPlayerMPFake p, BlockPos feet) {
            var here = p.blockPosition();
            if (!p.onGround() || !next(here, feet)) return false;
            for (var pos : room(here, feet)) if (tasks.claims().dams.tight(pos) && !p.level().getBlockState(pos).getCollisionShape(p.level(), pos).isEmpty()) return true;
            return false;
        }

        /** Gravel is on its way down over this tread. One look at the four cells over it. */
        private static boolean falling(EntityPlayerMPFake p, BlockPos tread) {
            return !p.level().getEntities(p, new net.minecraft.world.phys.AABB(tread).expandTowards(0, 3, 0),
                    e -> e instanceof net.minecraft.world.entity.item.FallingBlockEntity && p.hasLineOfSight(e)).isEmpty();
        }

        /** Keys up until it lies. Two seconds at most, as nothing falls longer than that in a mine. */
        private static final class Settle implements Skill {
            private final BlockPos tread;
            private int ticks;
            Settle(BlockPos tread) { this.tread = tread; }
            @Override public Outcome tick(EntityPlayerMPFake p) { return ++ticks < 40 && falling(p, tread) ? Outcome.RUNNING : Outcome.SUCCESS; }
            @Override public String detail() { return "waiting for the gravel"; }
            @Override public void stop(EntityPlayerMPFake p) {}
        }

        // Only a recorded tread or the single step between us and the recorded landing.
        // Check the exposed gap, then pay for a normal supported click. Walk rechecks the landing.
        private Skill repair(EntityPlayerMPFake p, BlockPos feet) {
            var here = p.blockPosition();
            if (feet.atY(here.getY()).distManhattan(here) != 1 || Math.abs(feet.getY() - here.getY()) > 1)
                return null;
            var target = feet.below();
            if (tasks.claims().building(target) || tasks.claims().inYard(target) || !Protection.permits(p, target))
                return null;
            var terrain = new NavigationTerrain(p);
            if (feet.equals(intermediate)) {
                for (int i = 0; i < 2; i++) {
                    var room = feet.above(i);
                    if (!Protection.permits(p, room) || tasks.claims().building(room) || tasks.claims().inYard(room)
                            || !terrain.clear(room.getX() + 0.5, room.getY() + 0.5, room.getZ() + 0.5)) return null;
                }
            }
            if (!terrain.clear(feet.getX() + 0.5, feet.getY() - 0.15, feet.getZ() + 0.5)
                    || !p.level().getBlockState(target).isAir()
                    || terrain.at(new NavigationRoute.Cell(feet.getX(), feet.getZ())) == NavigationRoute.Surface.DANGER
                    || Place.support(p, target, false) == null) return null;
            if (p.getInventory().countItem(Items.COBBLESTONE) > 0) return tasks.place("cobblestone", target).toStepOn();
            if (p.getInventory().countItem(Items.COBBLED_DEEPSLATE) > 0) return tasks.place("cobbled_deepslate", target).toStepOn();
            return null;
        }

        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
            if (failed == over) {
                // The known way it is, then.
                barred = path.getFirst();
                over = null;
                return true;
            }
            var target = walking;
            walking = null;
            lowered = false;
            // A run ends wherever the body has got to on the tread, and a single step wants to begin in the middle.
            if (ran && target != null && stride == 1 && p.onGround()) {
                ran = false;
                intermediate = null;
                centering = false;
                recenter = true;
                return true;
            }
            // In plain view and free, but no single step gets there: two cells beside the stair, or a gap in the notes. An ordinary walk may, and looks for itself.
            if (target != null && stride == 1 && !bypass && !target.equals(beside) && p.onGround() && failed.obstructed()
                    && visible(p, target).equals("clear") && visible(p, target.above()).equals("clear")) {
                beside = target;
                strayed = 0;
                intermediate = null;
                centering = false;
                return true;
            }
            if (target != null && stride == 1 && p.onGround() && ahead(p, target) != null && again++ < AGAIN) {
                intermediate = null;
                centering = false;
                return true;
            }
            if (stride > 1) {
                // A changed corridor is no longer a run. Resume at a recorded
                // footfall and inspect each tread individually from there.
                int i = path.lastIndexOf(p.blockPosition());
                if (i >= path.size() - stride) path.subList(i + 1, path.size()).clear();
                stride = 1;
                single = steps + LEG;
                return p.onGround() && failed.obstructed();
            }
            // A station or fallen gravel might block a corner. Try a real route to the next
            // witnessed tread once. Do not consume either waypoint until arrival succeeds.
            if (target == null || bypass || !failed.obstructed() || path.size() < 2
                    || p.blockPosition().distSqr(path.get(path.size() - 2)) > 9) return false;
            var here = p.blockPosition();
            // On a straight staircase a two-rise bypass would pick the exact
            // same failed tread. Change viewpoint once, then report what we see.
            if (point(target).equals(point(here).middleStair(point(path.get(path.size() - 2))))) {
                var view = new NavigationTerrain(p, false, true);
                var start = new NavigationRoute.Cell(here.getX(), here.getZ());
                var floor = view.at(start);
                double offset = start.distance(p.getX(), p.getZ());
                if (!centering && p.onGround() && floor.level(p.getY()) && offset > 0.15 && offset < 0.20) {
                    recenter = true;
                    return true;
                }
                var landing = view.at(new NavigationRoute.Cell(target.getX(), target.getZ()));
                String reason = !floor.level(here.getY()) ? "unstable footing"
                        : !floor.jumpClear() ? "takeoff blocked " + visible(p, here.above(2)) + "/" + visible(p, here.above(3))
                        : landing == NavigationRoute.Surface.DANGER ? "unsafe landing"
                        : !landing.usable() ? "landing obscured or occupied " + visible(p, target) + "/" + visible(p, target.above())
                        : !landing.level(target.getY()) ? "landing height " + landing.y() : "no verified route";
                obstruction = "stair to " + target.toShortString() + " " + reason;
                return true;
            }
            bypass = true;
            return true;
        }

        private static String visible(EntityPlayerMPFake p, BlockPos pos) {
            var hit = Sight.ray(p, net.minecraft.world.phys.Vec3.atCenterOf(pos), 4,
                    net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (hit == null || !Protection.permits(p, pos)) return "unknown";
            if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
                // An empty center line can miss a thin wall or ceiling attachment.
                for (var side : Direction.values()) {
                    var face = net.minecraft.world.phys.Vec3.atCenterOf(pos).add(side.getUnitVec3().scale(0.49));
                    var edge = Sight.ray(p, face, 4, net.minecraft.world.level.ClipContext.Fluid.ANY);
                    if (Sight.hits(edge, pos)) { hit = edge; break; }
                }
                if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return "clear";
            }
            if (!Sight.hits(hit, pos)) return "occluded";
            return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(pos).getBlock()).getPath();
        }

        /** The run came to nothing at a tread. For a while each one is looked at by itself, and a missing one is laid. */
        @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
            if (!(failed instanceof StairRun run)) return false;
            ran(run);
            single = steps + LEG;
            return true;
        }

        private void ran(StairRun run) {
            steps += run.taken();
            if (run.taken() > 0) {
                refused = false;
                again = 0;
            }
            if (path.isEmpty()) arrived();
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (child instanceof StairRun run) {
                ran = true;
                ran(run);
                // The next tread needs a closer look.
                if (run.taken() == 0) single = steps + 1;
                return;
            }
            // Stones laid and taken out, and waiting. The tread is still ahead.
            if (!(child instanceof Walk)) return;
            ran = false;
            if (child == over) {
                path.clear();
                arrived();
                return;
            }
            if (centering && walking == null) {
                intermediate = null;
                return;
            }
            centering = false;
            walking = null;
            if (intermediate != null) {
                if (!p.onGround() || !intermediate.equals(p.blockPosition())) fail("missed intermediate stair");
                intermediate = null;
                return;
            }
            if (path.size() < stride || lowered && !p.onGround()) {
                fail("missed the tread");
                return;
            }
            var saved = path.get(path.size() - (bypass ? 2 : stride));
            if (!p.blockPosition().equals(lowered ? saved.below() : saved)) {
                fail("missed the tread");
                return;
            }
            lowered = false;
            if (bypass) path.removeLast();
            bypass = false;
            path.subList(path.size() - stride, path.size()).clear();
            refused = false;
            again = 0;
            if (path.isEmpty()) arrived();
            steps += stride;
            stride = 1;
        }
    }
}
