package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Notices a body that gets nowhere because it stands in a hole, and has {@link HoleExit} take it out, whatever job it is on.
 * It goes by what the body does: the feet stay on the same few columns although a walk wants to go further, a job has just
 * failed there, or there is no job at all. Only then does it look, and only ground that leaves the feet nowhere to go
 * counts. Somebody who smelts, mines, hides or waits in a hole asks for no walk and is left alone.
 */
final class HoleWatch {
    private final Claims claims;

    HoleWatch(Claims claims) {
        this.claims = claims;
        clear();
    }

    /** How long the feet have been on the same few columns, and how much of that somebody wanted to go further. Pure. */
    static final class Stay {
        static final int COLUMNS = 6;
        /** Ticks of vain walking before a look, ticks without a job, and how soon after a failure. */
        static final int VAIN = 30, IDLE = 100, FAILED = 100, RECENT = 40;
        /** Ticks without a job where the way goes on out of view, as on a mine stair. The next job may just take it. */
        static final int UNSURE = 600;
        /** Ticks of vain walking on open ground before somebody else than the walk takes a few steps. */
        static final int FUTILE = 200;
        /** Pacing up and down in a hollow: ticks of vain walking inside a square this wide. */
        static final int PACING = 300, WIDE = 9;
        /** Walks refused inside such a square, how far apart they count, and over how long. A refused walk takes no time. */
        static final int REFUSALS = 4, APART = 10, BALKED = 200;
        private int minX, maxX, minZ, maxZ, paced;
        private int refusals, firstRefusal, lastRefusal, jobs;
        private int atX, atZ;
        private boolean roams;
        private final Set<Long> columns = new HashSet<>();
        private int since, wished, lastWish = Integer.MIN_VALUE / 2, failed = Integer.MIN_VALUE / 2, idle, last = Integer.MIN_VALUE / 2;

        void feet(int x, int z, int now) {
            long column = ((long) x << 32) | (z & 0xffffffffL);
            // Nobody walks that far in a tick. After a respawn or a portal nothing from before counts.
            if (!columns.isEmpty() && Math.max(Math.abs(x - atX), Math.abs(z - atZ)) >= WIDE) settle(now);
            atX = x;
            atZ = z;
            // A gap in the watch, as after a fight or a night, starts it afresh.
            if (now < last || now - last > 40 || !columns.contains(column) && columns.size() >= COLUMNS) reset(now);
            if (!roams || now - last > 40 || Math.max(maxX, x) - Math.min(minX, x) >= WIDE || Math.max(maxZ, z) - Math.min(minZ, z) >= WIDE) {
                minX = maxX = x;
                minZ = maxZ = z;
                paced = refusals = jobs = 0;
                roams = true;
            }
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z);
            maxZ = Math.max(maxZ, z);
            last = now;
            columns.add(column);
        }

        void reset(int now) {
            columns.clear();
            since = now;
            wished = idle = 0;
            failed = Integer.MIN_VALUE / 2;
        }

        void wish(int now) {
            if (now == lastWish) return;
            lastWish = now;
            wished++;
            paced++;
        }

        /** A fresh start: whatever was tried has been answered. */
        void settle(int now) {
            reset(now);
            roams = false;
        }

        /** A planned crossing has its own exit and timeout. Leave the failed
         * land approach behind when the swimmer takes over. */
        boolean crossing(int now, boolean deliberate, boolean urgent) {
            if (!deliberate || urgent) return false;
            settle(now);
            return true;
        }

        /** A walk was given up from here. Several legs of one plan fail at once and count once. */
        void refused(int now) {
            if (refusals > 0 && now >= lastRefusal && now - lastRefusal < APART) return;
            if (refusals++ == 0) firstRefusal = now;
            lastRefusal = now;
        }

        /** Not one walk of a job that goes on, as a builder's up on a scaffold, but the jobs themselves. */
        boolean hopeless(int now) { return balked(now) && jobs >= REFUSALS; }

        /** A walk got there: it is no bad place to start from. */
        void arrived() { refusals = jobs = 0; }

        /** One try after the other, with a pause each time, and none gets away from here. */
        boolean balked(int now) {
            return refusals >= REFUSALS && lastRefusal - firstRefusal >= BALKED && now - lastRefusal <= FAILED;
        }

        boolean pacing(int now) { return paced >= PACING && now - lastWish <= RECENT; }

        /** The same where nothing holds the body. A walk that feels its way round a wall takes that long and gets there. */
        boolean lost(int now) { return paced >= 2 * PACING && now - lastWish <= RECENT; }

        /** Job after job that ends here is no better than walk after walk. */
        void failed(int now) {
            failed = now;
            jobs++;
            refused(now);
        }

        void job(boolean busy) { idle = busy ? 0 : idle + 1; }

        boolean vain(int now) { return wished >= VAIN && now - lastWish <= RECENT; }
        boolean futile(int now) { return wished >= FUTILE && now - lastWish <= RECENT; }
        boolean restless(int now) { return idle > 0 && (idle >= IDLE || now - failed <= FAILED); }
        int length(int now) { return now - since; }
    }

    /**
     * How often one body has had to be taken out of the same place. Two pits side by side that lead into each other are one
     * place, or whoever goes from one to the other and back would start anew each time. Pure.
     */
    static final class Rounds {
        /** The very same hole, even much later, and another one beside the first, soon after. */
        static final int SAME = 4, LATER = 12_000, BESIDE = 9, SOON = 600;
        private int firstX, firstY, firstZ, x, y, z, tick;
        private boolean any;
        private HolePlan.At lastLanding, repeatedLanding;
        private HolePlan.At firstTread;
        private HolePlan.Side extension;
        int count;

        /** Only completed exits count. A new attempt may itself be interrupted. */
        void finish(boolean held, BlockPos exit) {
            finish(held, exit, null);
        }

        void finish(boolean held, BlockPos exit, BlockPos opened) {
            var at = held && exit != null ? HoleSight.at(exit) : null;
            extension = null;
            if (count == 0) firstTread = at != null && opened != null ? HoleSight.at(opened) : null;
            // Two successes, both landing in fresh cuts. The second has extended the trench by one.
            if (count == 1 && firstTread != null && lastLanding != null && at != null && exit.equals(opened)) {
                for (var side : HolePlan.Side.values()) if (lastLanding.relative(side).equals(at)) extension = side;
            }
            repeatedLanding = at != null && at.equals(lastLanding) ? at : null;
            lastLanding = at;
        }

        HoleExit prepare(HoleExit way, Map<BlockPos, Integer> costs, boolean held, int room) {
            if (held && count == 2 && extension != null) way.trench(firstTread, lastLanding, extension);
            return way.avoiding(costs, held ? repeatedLanding : null).room(room);
        }

        /** @return whether this is the same place as last time. Otherwise it counts afresh. */
        boolean begins(int nx, int ny, int nz, int now) {
            int since = now - tick;
            boolean again = any && since >= 0 && (since < LATER && closer(nx - x, ny - y, nz - z, SAME)
                    || since < SOON && closer(nx - firstX, ny - firstY, nz - firstZ, BESIDE));
            if (!again || since >= SOON || count >= 2) {
                firstTread = null;
                extension = null;
            }
            if (!again) {
                lastLanding = repeatedLanding = null;
                firstX = nx;
                firstY = ny;
                firstZ = nz;
            }
            count = again ? count + 1 : 0;
            any = true;
            x = nx;
            y = ny;
            z = nz;
            tick = now;
            return again;
        }

        private static boolean closer(int dx, int dy, int dz, int than) { return dx * dx + dy * dy + dz * dz < than * than; }
    }

    private static final class Body {
        final Stay stay = new Stay();
        final Rounds rounds = new Rounds();
        final Detours detours = new Detours();
        final LinkedHashMap<BlockPos, Integer> exits = new LinkedHashMap<>();
        Vec3 goal;
        int goalTick = Integer.MIN_VALUE / 2, watched = Integer.MIN_VALUE / 2, quiet = Integer.MIN_VALUE / 2;
        /** Nothing to be done here for somebody without a job. One with a job may still have reason to leave. */
        int content = Integer.MIN_VALUE / 2;
        /** It has tried and found no way. The same for that. */
        int beaten = Integer.MIN_VALUE / 2;
        /** Where a way out ended without one, and when. */
        BlockPos shut;
        int shutTick;
        /** When a reflex last had the controls instead of the job. */
        int taken = Integer.MIN_VALUE / 2;
        int pinned = Integer.MIN_VALUE / 2, looked = Integer.MIN_VALUE / 2, pins, patience;
        /** What takes it out: {@link HoleExit}, {@link TreeDescent} from a crown nobody walks off, or {@link ShelfDescent} from a wall. */
        Skill exit;
        /** Where it has tried to step down from up here. */
        final Set<BlockPos> leapt = new HashSet<>();
        BlockPos hole;
        int holeTick, began, leaves = Integer.MIN_VALUE / 2;
        /** Walls hold it, not only a walk that gets nowhere. */
        boolean held;
        boolean urgent;
        /** The first try in this hole, in a yard of others, found nothing it may open. */
        boolean pressed;
    }

    // Walks have no agent and no job table. They leave a note here for the player they move, on the server thread.
    private static final Map<UUID, Body> BODIES = new HashMap<>();

    private record Trap(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> world, int y, int tick) {}
    /** Holes somebody of the crew has just had to climb out of and could not step or fill. By column, oldest first. */
    private static final java.util.LinkedHashMap<Long, Trap> TRAPS = new java.util.LinkedHashMap<>();
    private static final int MOST = 200, LASTING = 24_000;

    static void remember(EntityPlayerMPFake p, BlockPos feet) {
        long column = ((long) feet.getX() << 32) | (feet.getZ() & 0xffffffffL);
        TRAPS.putLast(column, new Trap(p.level().dimension(), feet.getY(), now(p)));
        if (TRAPS.size() > MOST) TRAPS.pollFirstEntry();
    }

    /** Whether the crew knows this floor for one nobody gets away from. No walk should drop into it. */
    static boolean trap(EntityPlayerMPFake p, int x, int z, double y) {
        if (TRAPS.isEmpty()) return false;
        var trap = TRAPS.get(((long) x << 32) | (z & 0xffffffffL));
        int now = now(p);
        return trap != null && trap.world() == p.level().dimension() && Math.abs(trap.y() - y) < 0.6 && now >= trap.tick() && now - trap.tick() < LASTING;
    }

    private static Body body(EntityPlayerMPFake p) { return BODIES.computeIfAbsent(p.getUUID(), id -> new Body()); }
    private static int now(EntityPlayerMPFake p) { return p.level().getServer().getTickCount(); }

    /** Recreating a Walk at the same shore should not replay the exact failed route.
     * Keep only the last local miss of each kind per worker. A new landing or
     * destination allows a fresh attempt. No terrain is inferred from a miss. */
    static final class Detours {
        // Taking one step sideways and back at the waterline is still the same attempt.
        static boolean samePatch(BlockPos from, BlockPos to) {
            return from.getY() == to.getY() && from.distSqr(to) <= 2;
        }

        private record Miss(BlockPos feet, Vec3 goal, int tick) {
            boolean recent(BlockPos from, Vec3 to, int now) {
                return now >= tick && now - tick < 400 && samePatch(feet, from) && goal.equals(to);
            }
        }

        private Miss trail, skirt;
        private boolean bothSides;

        boolean tryTrail(BlockPos feet, Vec3 goal, int now) {
            return trail == null || !trail.recent(feet, goal, now);
        }

        void missedTrail(BlockPos feet, Vec3 goal, int now) { trail = new Miss(feet.immutable(), goal, now); }

        int skirtSide(BlockPos feet, Vec3 goal, int now) {
            if (skirt == null || !skirt.recent(feet, goal, now)) return 1;
            return bothSides ? 0 : -1;
        }

        void missedSkirt(BlockPos feet, Vec3 goal, int now, int side) {
            bothSides = side == -1;
            skirt = new Miss(feet.immutable(), goal, now);
        }
    }

    static Detours detours(EntityPlayerMPFake p) { return body(p).detours; }

    /** A walk is under way to there. The furthest goal of a tick counts: the legs of a long walk are short. */
    static void wants(EntityPlayerMPFake p, Vec3 goal) {
        if (goal.subtract(p.position()).horizontalDistanceSqr() < 4) return;
        var body = body(p);
        int now = now(p);
        // The steps of a fight or a flight say nothing about the job. It has its turn only after the watch.
        if (body.watched != now) return;
        if (body.goalTick == now && body.goal != null && body.goal.distanceToSqr(p.position()) >= goal.distanceToSqr(p.position())) return;
        body.goal = goal;
        body.goalTick = now;
        body.stay.wish(now);
    }

    /** How a walk that led away from here ended. */
    static void walked(EntityPlayerMPFake p, Vec3 goal, boolean arrived, int ticks) {
        var body = BODIES.get(p.getUUID());
        if (body == null) return;
        if (arrived) {
            if (ticks > 20) body.stay.arrived();
        } else if (goal.subtract(p.position()).horizontalDistanceSqr() >= 4) body.stay.refused(now(p));
    }

    /**
     * A walk is about to give up. When the body is only in a hole and somebody watches it, the walk may wait: it will be
     * taken out and can go on.
     */
    static boolean holds(EntityPlayerMPFake p, Vec3 goal) {
        var body = BODIES.get(p.getUUID());
        int now = now(p);
        if (body == null || now - body.watched > 1 || now < body.watched || now < body.quiet || !p.onGround()
                || body.exit != null || !HoleExit.trapped(p)) return false;
        body.goal = goal;
        body.goalTick = now;
        return body.urgent = true;
    }

    /**
     * A reflex keeps the controls and gets nowhere: the swimmer finds no bank, or whoever retreats has no way to run. From
     * the bottom of a hole the way out of the hole is the way out of that.
     * @param patience ticks the reflex has for itself
     * @return whether the climb has the controls
     */
    boolean pinned(EntityPlayerMPFake p, int patience) {
        if (p.isInLava() || p.isOnFire()) return false;
        var body = body(p);
        // On the way out a dip under water is part of it.
        if (p.isUnderWater() && (body.exit == null || p.getAirSupply() < AIR)) return false;
        int now = now(p);
        if (body.exit != null) return body.held;
        if (now - body.pinned > 40 || now < body.pinned || body.stay.columns.isEmpty()) body.pins = body.patience = 0;
        body.pinned = now;
        // Whoever bobs sees the roof only now and then. The longest time asked for in one stay counts.
        patience = body.patience = Math.max(body.patience, patience);
        var feet = p.blockPosition();
        body.stay.feet(feet.getX(), feet.getZ(), now);
        if (++body.pins < patience || body.stay.length(now) < patience) return false;
        if (body.urgent) return true;
        // Whoever bobs is only now and then in a place to look from.
        if (now < body.quiet && body.quiet - now < 10_000 || now >= body.looked && now - body.looked < 20) return false;
        body.looked = now;
        if (!HoleExit.trapped(p)) return false;
        return body.urgent = true;
    }

    /** Somebody's own way out has the controls this tick. */
    static void leaves(EntityPlayerMPFake p) { body(p).leaves = now(p); }

    /** The job it was on ended without success. */
    void failed(EntityPlayerMPFake p) { body(p).stay.failed(now(p)); }

    /** Out of walls that held it, not only a few steps on. Whoever does that leaves the water to itself. */
    boolean climbs(UUID player) {
        var body = BODIES.get(player);
        return body != null && body.exit != null && body.held;
    }

    boolean leaving(UUID player) {
        var body = BODIES.get(player);
        return body != null && body.exit != null;
    }

    /** What it is doing to get out, or null. */
    String detail(UUID player) {
        var body = BODIES.get(player);
        return body == null || body.exit == null ? null : body.exit.detail();
    }

    /** It has looked for a way out of this very place lately and found none. */
    boolean shutIn(EntityPlayerMPFake p) {
        var body = BODIES.get(p.getUUID());
        return body != null && body.exit == null && body.shut != null && body.shut.closerThan(p.blockPosition(), 3)
                && now(p) >= body.shutTick && now(p) - body.shutTick < 2400;
    }

    /** The hole it was last in is here: nobody should be sent back into it. */
    boolean lately(EntityPlayerMPFake p, BlockPos pos) {
        var body = BODIES.get(p.getUUID());
        return body != null && body.hole != null && body.hole.closerThan(pos, 3) && now(p) - body.holeTick < 6000;
    }

    /** Every server starts with nothing remembered. */
    static void clear() {
        BODIES.clear();
        TRAPS.clear();
    }

    void stop(EntityPlayerMPFake p) {
        var body = BODIES.get(p.getUUID());
        if (body == null || body.exit == null) return;
        body.exit.stop(p);
        body.exit = null;
        body.stay.settle(now(p));
    }

    /** Columns of a hollow somebody can pace about in without finding the way out. */
    private static final int HOLLOW = 64;
    /** How much higher the job has to lie. A block up nobody needs help for. */
    private static final double RIM = 1.5;
    /** Ways out begun in one place without an end to any of them. */
    private static final int STARTS = 6;
    private static final int AIR = 120;
    /** Ticks until the second try in a yard of others. Nothing there changes by waiting. */
    private static final int PRESSED = 40;
    /** Ticks between two tries to step off a wall. */
    private static final int LEAP = 100;
    /** Ticks without a reflex before a climb begins. */
    private static final int CALM = 20;

    enum Turn { NONE, START, BUSY, OUT, AGAIN }

    /**
     * @param busy a job runs that is not only waiting in place
     * @return what the way out does with this tick. AGAIN: it is out, for the fourth time from the same hole.
     */
    Turn tick(EntityPlayerMPFake p, boolean busy) {
        var body = body(p);
        int now = now(p);
        if (now - body.watched > 1) body.taken = now;
        body.watched = now;
        if (body.exit != null) {
            var result = body.exit.tick(p);
            return result == Skill.Outcome.RUNNING ? Turn.BUSY : done(p, body, result, now);
        }
        if (body.stay.crossing(now, !p.isOnFire() && Swim.deliberate(p), body.urgent)) return Turn.NONE;
        var feet = p.blockPosition();
        body.stay.feet(feet.getX(), feet.getZ(), now);
        body.stay.job(busy);
        if (now < body.quiet && body.quiet - now < 10_000) {
            body.urgent = false;
            return Turn.NONE;
        }
        boolean idle = !busy && body.stay.restless(now);
        boolean pacing = body.stay.pacing(now);
        boolean balked = body.stay.balked(now);
        if (!body.urgent && !idle && !pacing && !balked && !body.stay.vain(now)) return Turn.NONE;
        boolean rests = !balked && now < body.content && body.content - now < 10_000 || now < body.beaten && body.beaten - now < 10_000;
        if (idle && rests && now - body.goalTick > Stay.FAILED) return Turn.NONE;
        // Between two blows a fight lets go for a moment. Nobody climbs then, unless the reflex itself has asked for it.
        if (now - body.taken < CALM && now >= body.taken && now != body.pinned) return Turn.NONE;
        // The job climbs out by itself.
        if (now >= body.leaves && now - body.leaves <= 5) return Turn.NONE;
        if (p.isSleeping() || p.isPassenger() || p.containerMenu != p.inventoryMenu || p.isUsingItem() || !p.onGround() && !p.isInWater()) return Turn.NONE;
        boolean urgent = body.urgent;
        body.urgent = false;
        if (!urgent && Math.floorMod(p.getId() + now, 5) != 0) return Turn.NONE;
        int room = pacing || balked ? HOLLOW : HolePlan.ROOM;
        var pocket = HoleExit.look(p, room);
        // The job may be about something in this very hole.
        boolean errand = now - body.goalTick <= Stay.FAILED && body.goal != null;
        boolean here = errand && !urgent && busy && near(pocket, body.goal);
        // With nothing to do and something out of view, look around first.
        boolean vain = errand && (body.stay.lost(now) || balked || body.stay.futile(now));
        // A way on that is out of view counts, unless a good while of walking about in here has not found it.
        boolean hole = pacing || balked ? !pocket.room() : pocket.hole();
        boolean free = !hole && vain, crown = !here && vain && !pocket.room() && TreeDescent.stranded(p);
        if (!crown && (!free && !hole || here || (!free || balked) && !body.stay.hopeless(now) && perch(p, pocket) || idle && !balked && pocket.doubt() && body.stay.length(now) < Stay.UNSURE)) {
            body.quiet = now + 20;
            return Turn.NONE;
        }
        // Without an errand a room with a closed door is as good a place as any, and so is any hole until morning. Whose jobs
        // all end here at once has one, and only does not get as far as a walk.
        if (!errand && !busy && !balked && (MobDrops.night(p.level().getOverworldClockTime()) || doors(p, pocket))) {
            body.content = now + 200;
            return Turn.NONE;
        }
        if (!body.rounds.begins(feet.getX(), feet.getY(), feet.getZ(), now)) {
            body.exits.clear();
            body.leapt.clear();
            body.pressed = false;
        }
        if (body.rounds.count >= STARTS) {
            // Something takes the controls away each time. Said once, and a rest for whatever that is.
            Olympus.LOG.info("event=hole_giveup agent={} from={} at={} ticks=0 cut=0 placed=0 detail=interrupted again and again", p.getScoreboardName(),
                    body.hole.toShortString(), feet.toShortString());
            body.rounds.count = 0;
            body.quiet = now + 600;
            return Turn.NONE;
        }
        body.hole = feet.immutable();
        body.holeTick = body.began = now;
        body.held = !crown && !free;
        // The careful way down has not worked from here. Next time the last resort is allowed too.
        var descent = body.rounds.count > 0 ? new TreeDescent(claims).bold() : new TreeDescent(claims);
        // The job lies higher and this is the floor of a wide pit: a few steps on it are still in there.
        boolean sunk = free && errand && body.goal.y - p.getY() >= RIM && HoleExit.sunk(p);
        var costs = exitCosts(body.exits, free && !sunk && body.rounds.count > 0);
        var rules = body.pressed ? HoleExit.pressed(claims) : HoleExit.ordinary(claims);
        var way = body.rounds.prepare(new HoleExit(claims, rules, errand ? body.goal : null), costs, body.held, room);
        body.exit = crown ? descent : sunk ? way.climb() : free ? way.stroll() : way;
        Olympus.LOG.info("event={} agent={} at={} cells={} busy={} waited={} again={}", crown ? "crown_found" : sunk ? "pit_found" : free ? "stuck_found" : "hole_found", p.getScoreboardName(), feet.toShortString(),
                pocket.cells().size(), busy, body.stay.length(now), body.rounds.count);
        return Turn.START;
    }

    /** The open-ground walk only checks REFUSED. A soft cost still leaves a
     * narrow pit's sole exit usable, but sends a stalled scout back in circles. */
    static Map<BlockPos, Integer> exitCosts(Map<BlockPos, Integer> exits, boolean repeatedStroll) {
        if (!repeatedStroll || exits.isEmpty()) return Map.copyOf(exits);
        var avoid = new HashMap<BlockPos, Integer>();
        for (var exit : exits.keySet()) avoid.put(exit, HolePlan.REFUSED);
        return Map.copyOf(avoid);
    }

    private static boolean doors(EntityPlayerMPFake p, HolePlan.Pocket pocket) {
        var sight = new HoleSight(p);
        for (var cell : pocket.cells()) for (var side : HolePlan.Side.values())
            if (sight.kind(cell.relative(side)) == HolePlan.Kind.DOOR) return true;
        return false;
    }

    /** Up on a post, a scaffold or in a crown. There are other ways down from those. */
    private static boolean perch(EntityPlayerMPFake p, HolePlan.Pocket pocket) {
        var under = HoleSight.feet(p).below();
        var state = p.level().getBlockState(under);
        if (state.is(net.minecraft.tags.BlockTags.LEAVES) || state.is(net.minecraft.tags.BlockTags.LOGS)) return pocket.brink() || pocket.doubt();
        return pocket.brink() && !HoleSight.earth(p, under, state);
    }

    private static boolean near(HolePlan.Pocket pocket, Vec3 goal) {
        var at = BlockPos.containing(goal);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (pocket.column(at.getX() + dx, at.getZ() + dz)) return true;
        return false;
    }

    /**
     * Not in a hole but up on a wall or in a window, with a drop on the open sides that no walk takes. Whoever is healthy
     * steps off as a person would, and has the bruises for it. One look over 24 edges, at each place below once.
     */
    private static boolean down(EntityPlayerMPFake p, Body body, int now) {
        if (p.level() != p.level().getServer().overworld()) return false;
        var leap = ShelfDescent.offHouse(p, body.leapt);
        if (leap == null) {
            body.leapt.clear();
            return false;
        }
        body.leapt.add(leap.landing());
        body.exit = leap;
        body.held = false;
        body.began = now;
        Olympus.LOG.info("event=wall_leap agent={} from={} to={} hp={}", p.getScoreboardName(), body.hole.toShortString(),
                leap.landing().toShortString(), p.getHealth());
        return true;
    }

    private Turn done(EntityPlayerMPFake p, Body body, Skill.Outcome result, int now) {
        body.exit.stop(p);
        boolean leaping = body.exit instanceof ShelfDescent;
        // A descent keeps no account of a hole.
        var exit = body.exit instanceof HoleExit way ? way : new HoleExit(claims, null);
        String detail = body.exit.detail();
        body.exit = null;
        body.stay.settle(now);
        boolean out = result == Skill.Outcome.SUCCESS;
        Olympus.LOG.info("event={} agent={} from={} at={} ticks={} cut={} placed={} detail={}", out ? "hole_exit" : "hole_giveup", p.getScoreboardName(),
                body.hole.toShortString(), p.blockPosition().toShortString(), now - body.began, exit.cuts(), exit.placed(), detail);
        body.shut = out ? null : p.blockPosition().immutable();
        body.shutTick = now;
        body.rounds.finish(body.held, out ? exit.exit() : null, exit.openedTread());
        if (out) {
            if (exit.exit() != null) {
                body.exits.merge(exit.exit(), HolePlan.REPEATED_EXIT, Integer::sum);
                if (body.exits.size() > STARTS) body.exits.pollFirstEntry();
            }
            // Back in the same hole after that: the way goes through it. Walks take another one from now on.
            if (body.rounds.count > 0 && !exit.climbed()) for (var cell : exit.hole()) remember(p, cell);
            body.quiet = now + 20;
            if (body.rounds.count < 3) return Turn.OUT;
            // Said once. The next job has a fresh start, and all others keep out of this hole.
            body.rounds.count = 0;
            return Turn.AGAIN;
        }
        if (detail.equals(HoleExit.SHUT) && down(p, body, now)) return Turn.BUSY;
        // Somebody may have stood below, or the floor was not what it seemed. Another side is worth a try soon.
        if (leaping) {
            body.quiet = now + LEAP;
            return Turn.NONE;
        }
        // Said once. The job goes on by its own means or gives up, and a later one may find things changed.
        int rest = body.rounds.count == 0 ? 600 : 2400;
        if (!body.pressed && detail.equals(HoleExit.SHUT) && claims.foreignYard(p.blockPosition(), p.getUUID())) {
            body.pressed = true;
            rest = PRESSED;
        }
        if (now - body.goalTick > now - body.began + Stay.FAILED) body.beaten = now + rest;
        else body.quiet = now + rest;
        return Turn.NONE;
    }
}
