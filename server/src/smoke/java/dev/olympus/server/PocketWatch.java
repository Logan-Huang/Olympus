package dev.olympus.server;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Measures how long each body stands in a pocket it cannot walk out of, and where that pocket came from. Reads the
 * whole world, so it belongs to the tests alone. A pocket is ground from which steps of one block up and falls of
 * three blocks reach fewer than {@link #ROOM} places, with walls on every side. A pillar or a treetop, where the way
 * out is only a longer fall, is counted apart. The first look at each chunk is kept, so a pocket can be told to be
 * natural ground, dug by somebody, or closed by blocks that were put down later.
 */
final class PocketWatch {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    /** Places a body must be able to reach before it counts as out in the open. */
    static final int ROOM = 48;
    private static final int EVERY = 5, PATCH = 200;
    private static PocketWatch current;

    /** What a flood over the ground found. */
    record Room(int cells, boolean drop) {
        boolean pit() { return cells < ROOM && !drop; }
        boolean perch() { return cells < ROOM && drop; }
    }

    static final class Trap {
        final String who;
        final BlockPos at;
        final int since, cells;
        final String cause;
        int ticks;
        boolean open = true;
        Trap(String who, BlockPos at, int since, int cells, String cause) {
            this.who = who; this.at = at; this.since = since; this.cells = cells; this.cause = cause;
        }
    }

    private static final class Body {
        Trap trap;
        int free, pit, perch, seen, patch, still, longest;
        BlockPos anchor, stay;
    }

    private final int low, high;
    private final Map<String, Body> bodies = new TreeMap<>();
    private final List<Trap> traps = new ArrayList<>();
    private final Map<Long, int[]> before = new HashMap<>();
    private final Map<BlockPos, String> digs = new HashMap<>();
    private int now;

    /** Remember the ground between these two heights. */
    PocketWatch(int low, int high) {
        this.low = low;
        this.high = high;
        if (current == null) PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, entity) -> {
            if (current != null) current.digs.put(pos.immutable(), player.getScoreboardName() + "@" + current.now);
        });
        current = this;
    }

    void tick(ServerLevel world, String who, ServerPlayer p, int tick, String doing) {
        now = tick;
        if (p.level() != world || !p.isAlive()) return;
        remember(world, p.chunkPosition());
        var body = bodies.computeIfAbsent(who, key -> new Body());
        body.seen++;
        var feet = p.blockPosition();
        if (body.anchor == null || Math.abs(feet.getX() - body.anchor.getX()) > 2 || Math.abs(feet.getZ() - body.anchor.getZ()) > 2
                || Math.abs(feet.getY() - body.anchor.getY()) > 3) {
            body.anchor = feet.immutable();
            body.still = 0;
        } else if (++body.still == PATCH) body.patch += PATCH;
        else if (body.still > PATCH) body.patch++;
        if (body.still > body.longest) {
            body.longest = body.still;
            body.stay = body.anchor;
        }
        if (body.trap != null) body.trap.ticks++;
        if ((tick + who.hashCode()) % EVERY != 0 || !p.onGround() && !p.isInWater()) return;
        // Somebody who leans over a hole stands on its rim, not at its bottom.
        var rim = p.getOnPos().above();
        boolean leaning = p.onGround() && Double.isNaN(stand(world::getBlockState, feet)) && !Double.isNaN(stand(world::getBlockState, rim));
        var room = flood(world::getBlockState, leaning ? rim : feet);
        if (room.perch()) body.perch += EVERY;
        if (!room.pit()) {
            if (body.trap != null && ++body.free >= 2) {
                body.trap.open = false;
                LOG.info("HOLES out agent={} at={} from={} ticks={} cause=\"{}\"", who, feet.toShortString(),
                        body.trap.at.toShortString(), body.trap.ticks, body.trap.cause);
                body.trap = null;
            }
            return;
        }
        body.free = 0;
        body.pit += EVERY;
        if (body.trap == null) {
            body.trap = new Trap(who, feet.immutable(), tick, room.cells(), cause(world, feet));
            traps.add(body.trap);
            LOG.info("HOLES in agent={} at={} tick={} cells={} cause=\"{}\" doing=\"{}\"", who, feet.toShortString(), tick,
                    room.cells(), body.trap.cause, doing);
        }
    }

    boolean trapped(String who) { return bodies.containsKey(who) && bodies.get(who).trap != null; }
    int pit(String who) { return bodies.containsKey(who) ? bodies.get(who).pit : 0; }
    /** Percent of its time this body spent within one small patch, counted from ten seconds in the same one. */
    int patch(String who) { return bodies.containsKey(who) ? bodies.get(who).patch * 100 / Math.max(1, bodies.get(who).seen) : 0; }

    /** Blocks that players broke in this box. */
    int dug(net.minecraft.world.phys.AABB box) { return (int) digs.keySet().stream().filter(at -> box.contains(net.minecraft.world.phys.Vec3.atCenterOf(at))).count(); }

    void report(String when) {
        int total = 0, seen = 0, patch = 0, longest = 0;
        for (var e : bodies.entrySet()) {
            var b = e.getValue();
            total += b.pit;
            seen += b.seen;
            patch += b.patch;
            LOG.info("HOLES agent={} when={} ticks={} trapped={} perched={} patch={} longestStay={}@{} pockets={}", e.getKey(), when, b.seen, b.pit,
                    b.perch, b.patch, b.longest, b.stay == null ? "-" : b.stay.toShortString(), traps.stream().filter(t -> t.who.equals(e.getKey())).count());
        }
        var causes = new TreeMap<String, Integer>();
        for (var t : traps) {
            longest = Math.max(longest, t.ticks);
            causes.merge(t.cause.split(" ")[0], t.ticks, Integer::sum);
            if (t.ticks >= 200) LOG.info("HOLES pocket agent={} at={} tick={} cells={} ticks={} out={} cause=\"{}\"", t.who,
                    t.at.toShortString(), t.since, t.cells, t.ticks, !t.open, t.cause);
        }
        LOG.info("HOLES total when={} agents={} ticks={} trapped={} share={}% patch={}% pockets={} over200={} longest={} causes={}",
                when, bodies.size(), seen, total, String.format(Locale.ROOT, "%.1f", 100.0 * total / Math.max(1, seen)),
                patch * 100L / Math.max(1, seen), traps.size(), traps.stream().filter(t -> t.ticks >= 200).count(), longest, causes);
    }

    /** Every pocket in this box, as the ground first was and as it is now. Tells a cave under a site from the crew's own holes. */
    void map(ServerLevel world, net.minecraft.world.phys.AABB box) {
        var from = BlockPos.containing(box.minX, box.minY, box.minZ);
        var to = BlockPos.containing(box.maxX - 1, box.maxY - 1, box.maxZ - 1);
        for (boolean first : new boolean[]{true, false}) {
            Function<BlockPos, BlockState> view = first ? pos -> { var s = earlier(world, pos); return s == null ? world.getBlockState(pos) : s; }
                    : world::getBlockState;
            var done = new HashSet<BlockPos>();
            int count = 0;
            for (var cell : BlockPos.betweenClosed(from, to)) {
                if (done.contains(cell) || Double.isNaN(stand(view, cell))) continue;
                var room = new HashSet<BlockPos>();
                if (!flood(view, cell.immutable(), room).pit()) continue;
                done.addAll(room);
                // A cave far under a roof of rock is no trap for somebody who walks on the site.
                boolean open = room.stream().anyMatch(at -> {
                    for (int up = 2; up < 14; up++) if (!clear(view, at.above(up))) return false;
                    return true;
                });
                if (!open) continue;
                count++;
                LOG.info("HOLES map when={} at={} cells={} cause=\"{}\"", first ? "before" : "now", cell.toShortString(), room.size(),
                        first ? "natural" : cause(world, cell.immutable()));
            }
            LOG.info("HOLES map when={} pockets={}", first ? "before" : "now", count);
        }
    }

    /** Natural ground, a hole somebody dug, or a way out that somebody closed. With the diggers of the nearest cells. */
    private String cause(ServerLevel world, BlockPos feet) {
        String cause;
        var old = earlier(world, feet);
        if (old == null) cause = "unknown";
        else if (!flood(pos -> { var s = earlier(world, pos); return s == null ? world.getBlockState(pos) : s; }, feet).pit())
            cause = "changed";
        else cause = "natural";
        int dug = 0, placed = 0;
        var who = new HashSet<String>();
        for (var pos : BlockPos.betweenClosed(feet.offset(-3, -1, -3), feet.offset(3, 3, 3))) {
            var was = earlier(world, pos);
            if (was == null) continue;
            boolean solid = !was.getCollisionShape(EmptyBlockGetter.INSTANCE, pos).isEmpty();
            boolean is = !world.getBlockState(pos).getCollisionShape(world, pos).isEmpty();
            if (solid && !is) {
                dug++;
                if (digs.containsKey(pos)) who.add(digs.get(pos).split("@")[0]);
            } else if (is && !solid) placed++;
        }
        boolean hole = old != null && !old.getCollisionShape(EmptyBlockGetter.INSTANCE, feet).isEmpty();
        if (cause.equals("changed")) cause = hole ? "dug" : placed > 0 ? "closed" : "opened";
        return cause + " removed=" + dug + " added=" + placed + (who.isEmpty() ? "" : " by=" + who)
                + (digs.containsKey(feet) ? " here=" + digs.get(feet) : "");
    }

    private void remember(ServerLevel world, ChunkPos at) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int cx = at.x() + dx, cz = at.z() + dz;
            long key = ChunkPos.pack(cx, cz);
            if (before.containsKey(key) || !world.hasChunk(cx, cz)) continue;
            var chunk = world.getChunk(cx, cz);
            var ids = new int[256 * (high - low + 1)];
            var pos = new BlockPos.MutableBlockPos();
            for (int y = low, i = 0; y <= high; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                ids[i++] = Block.getId(chunk.getBlockState(pos.set(cx * 16 + x, y, cz * 16 + z)));
            before.put(key, ids);
        }
    }

    private BlockState earlier(ServerLevel world, BlockPos pos) {
        var ids = before.get(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
        if (ids == null || pos.getY() < low || pos.getY() > high) return null;
        return Block.stateById(ids[((pos.getY() - low) * 16 + (pos.getZ() & 15)) * 16 + (pos.getX() & 15)]);
    }

    static Room flood(Function<BlockPos, BlockState> world, BlockPos from) { return flood(world, from, new HashSet<>()); }

    private static Room flood(Function<BlockPos, BlockState> world, BlockPos from, HashSet<BlockPos> seen) {
        var open = new ArrayDeque<BlockPos>();
        boolean drop = false;
        // A body on the edge of a block has its feet over the next cell.
        var start = from;
        for (int k = 0; k < 3 && Double.isNaN(stand(world, start)); k++) start = start.below();
        open.add(start);
        seen.add(start);
        while (!open.isEmpty() && seen.size() < ROOM) {
            var at = open.poll();
            double here = stand(world, at);
            if (Double.isNaN(here)) here = at.getY();
            if (climbs(world.apply(at))) for (var next : List.of(at.above(), at.below()))
                if (!Double.isNaN(stand(world, next)) && seen.add(next)) open.add(next);
            sides: for (var side : Direction.Plane.HORIZONTAL) {
                var column = at.relative(side);
                for (int dy = 1; dy >= -3; dy--) {
                    var next = column.above(dy);
                    if (dy < 0 && !clear(world, next.above(2))) continue sides;
                    double y = stand(world, next);
                    if (Double.isNaN(y)) {
                        if (dy <= 0 && !clear(world, next)) continue sides;
                        continue;
                    }
                    if (y - here > 1.25 || y - here > 0.6 && !clear(world, at.above(2))) continue;
                    if (seen.add(next.immutable())) open.add(next.immutable());
                    continue sides;
                }
                if (clear(world, column) && clear(world, column.above())) drop = true;
            }
        }
        return new Room(seen.size(), drop);
    }

    private static boolean climbs(BlockState s) { return s.is(BlockTags.CLIMBABLE) || !s.getFluidState().isEmpty(); }

    private static boolean clear(Function<BlockPos, BlockState> world, BlockPos pos) {
        var s = world.apply(pos);
        return s.getBlock() instanceof DoorBlock && s.is(BlockTags.WOODEN_DOORS)
                || s.getCollisionShape(EmptyBlockGetter.INSTANCE, pos).isEmpty();
    }

    /** The height a body stands at with its feet in this cell, or NaN. */
    private static double stand(Function<BlockPos, BlockState> world, BlockPos feet) {
        if (!clear(world, feet.above())) return Double.NaN;
        var s = world.apply(feet);
        if (!clear(world, feet)) {
            double top = s.getCollisionShape(EmptyBlockGetter.INSTANCE, feet).max(Direction.Axis.Y);
            return top < 0.99 ? feet.getY() + top : Double.NaN;
        }
        if (climbs(s)) return feet.getY();
        var below = world.apply(feet.below()).getCollisionShape(EmptyBlockGetter.INSTANCE, feet.below());
        return !below.isEmpty() && below.max(Direction.Axis.Y) >= 0.99 && below.max(Direction.Axis.Y) <= 1.01 ? feet.getY() : Double.NaN;
    }
}
