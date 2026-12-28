package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The pockets of one building site: who stands in one, whom a block would shut in, and which holes the crew stays out
 * of. A hole that caught one builder is known to all of them. Works from what the crew has seen, a few rooms a tick.
 */
final class SitePits {
    /** A minute. The ground on a site changes, so a hole is looked at again. */
    private static final int REMEMBER = 1200;
    private static final int FRESH = 10;
    /** At least so many places are looked at before a house counts as open. And at most, once in 100 ticks for each builder, or in 20 for one who knows no way out. */
    static final int HOUSE = 600, LARGE = 2048;
    private static final double NEAR = 12, HEIGHT = 8;
    /** Places of a gap in a wall, such as an open gable. A porch roof has more, and there a pillar beside it helps. */
    private static final int LEDGE = 3;

    private record Look(BlockPos feet, int tick, SitePocket.Room room) {}

    private final Supplier<Ground> ground;
    private final int house;
    private final Map<UUID, Look> looks = new HashMap<>();
    private final Map<BlockPos, Integer> marks = new HashMap<>();

    SitePits(Supplier<Ground> ground) { this(ground, HOUSE); }

    /** @param house more places than the house of this plan has, see {@link #places} */
    SitePits(Supplier<Ground> ground, int house) {
        this.ground = ground;
        this.house = house;
    }

    /**
     * How many places a house of this size has at most, with a floor every three blocks. With one number for all, a house of 19 by 34 had more on its first
     * floor alone, and whoever was shut in there seemed to stand in the open.
     */
    static int places(int width, int length, int height) { return Math.clamp((long) width * length * Math.max(1, height / 3), HOUSE, LARGE); }

    private static Cell cell(BlockPos pos) { return new Cell(pos.getX(), pos.getY(), pos.getZ()); }
    private static BlockPos pos(Cell cell) { return new BlockPos(cell.x(), cell.y(), cell.z()); }

    /** The ground this player can walk to. At most half a second old while the player stands still. */
    SitePocket.Room room(Player p, int now, boolean exact) {
        var feet = p.blockPosition();
        var last = looks.get(p.getUUID());
        if (last != null && last.feet.equals(feet) && now - last.tick < (exact ? 1 : FRESH)) return last.room;
        var room = SitePocket.room(ground.get(), cell(feet), p.onGround() ? p.getY() : Double.NaN);
        looks.put(p.getUUID(), new Look(feet, now, room));
        return room;
    }

    /** The narrow ledge this player is on, nearest place first, or nothing on wider ground. */
    List<BlockPos> ledge(Player p, int most) {
        return SitePocket.ledge(ground.get(), cell(p.blockPosition()), p.getY(), most).stream().map(SitePits::pos).toList();
    }

    /** The last place this player can walk to and the column behind it nobody has looked into, or null. */
    BlockPos[] unseen(Player p, int now) {
        var room = room(p, now, true);
        return room.edge() == null ? null : new BlockPos[]{pos(room.edge()), pos(room.beyond())};
    }

    /** The same inside a whole house, where the only door leads to ground nobody has looked at. Goes over the house once. */
    BlockPos[] outside(Player p) {
        var room = SitePocket.room(ground.get(), cell(p.blockPosition()), p.getY(), house);
        return room.edge() == null ? null : new BlockPos[]{pos(room.edge()), pos(room.beyond())};
    }

    /** The whole house this player is shut up in, or null with any way out that is known or not looked at yet. Goes over it once. */
    SitePocket.Room shutHouse(Player p) {
        var room = SitePocket.room(ground.get(), cell(p.blockPosition()), p.onGround() ? p.getY() : Double.NaN, house);
        return room.open() ? null : room;
    }

    boolean confined(Player p, int now) { return !room(p, now, false).open(); }

    /** The same, or the only way that may be one starts at the bottom of a hole. */
    boolean held(Player p, int now) {
        var room = room(p, now, false);
        return !room.open() || room.sunken(p.getBlockY());
    }

    /** Somebody a full block here would shut in, or null. Counts everybody on the site, also people who only visit. */
    Player shutsIn(Player builder, BlockPos block, int now, Predicate<Player> except) {
        var box = new AABB(block).inflate(NEAR, HEIGHT, NEAR);
        for (var other : builder.level().players()) {
            if (other.isSpectator() || !other.isAlive() || !box.contains(other.position()) || except.test(other)) continue;
            var room = room(other, now, true);
            if (SitePocket.closes(ground.get(), room, cell(other.blockPosition()), other.getY(), cell(block))) return other;
        }
        return null;
    }

    /** Somebody up on the house whom a full block here would leave on a ledge with no way on foot, or null. A few places for each of them. */
    Player perches(Player builder, BlockPos block, Predicate<Player> except) {
        var box = new AABB(block).inflate(LEDGE + 1, HEIGHT, LEDGE + 1);
        for (var other : builder.level().players()) {
            if (other.isSpectator() || !other.isAlive() || !other.onGround() || !box.contains(other.position()) || except.test(other)) continue;
            if (SitePocket.perches(ground.get(), cell(other.blockPosition()), other.getY(), cell(block), LEDGE)) return other;
        }
        return null;
    }

    /** Whether somebody who lays this block from this footing is left on such a ledge. */
    boolean perches(BlockPos stance, BlockPos block) {
        var view = ground.get();
        double y = view.stand(cell(stance));
        return SitePocket.perches(view, cell(stance), Double.isNaN(y) ? stance.getY() : y, cell(block), LEDGE);
    }

    /** Whether this player stands on a few places with walls and deep falls round them. */
    boolean perched(Player p) { return p.onGround() && !ledge(p, LEDGE).isEmpty(); }

    /** Somebody who has no way out any more once this block is gone, or null. */
    Player strands(Player worker, BlockPos block, int now) {
        var box = new AABB(block).inflate(NEAR, HEIGHT, NEAR);
        for (var other : worker.level().players()) {
            if (other == worker || other.isSpectator() || !other.isAlive() || !box.contains(other.position())) continue;
            if (SitePocket.strands(ground.get(), room(other, now, true), cell(other.blockPosition()), other.getY(), cell(block))) return other;
        }
        return null;
    }

    /** Whether this player drops into a small hole with the block under the feet gone. */
    boolean sinks(Player p, BlockPos under, int now) {
        return SitePocket.sinks(ground.get(), room(p, now, true), cell(under));
    }

    /** Whether somebody working from this footing cuts away their own way out with this block. */
    boolean strands(BlockPos stance, double standing, BlockPos block) {
        var view = ground.get();
        var at = cell(stance);
        double y = Double.isNaN(view.stand(at)) ? standing : view.stand(at);
        return SitePocket.strands(view, SitePocket.room(view, at, y), at, y, cell(block));
    }

    /** Whether somebody working from this footing shuts themselves in with this block. */
    boolean shutsIn(BlockPos stance, BlockPos block) {
        if (stance.distManhattan(block) > 6) return false;
        var view = ground.get();
        var at = cell(stance);
        var room = SitePocket.room(view, at, Double.NaN);
        return SitePocket.closes(view, room, at, Double.isNaN(view.stand(at)) ? stance.getY() : view.stand(at), cell(block));
    }

    /** Where a player steps before this block goes in, or null. */
    BlockPos out(Player p, BlockPos block, int now) {
        var out = SitePocket.perches(ground.get(), cell(p.blockPosition()), p.getY(), cell(block), LEDGE)
                ? SitePocket.off(ground.get(), cell(p.blockPosition()), p.getY(), cell(block), LEDGE)
                : SitePocket.out(ground.get(), room(p, now, true), cell(p.blockPosition()), p.getY(), cell(block));
        return out == null ? null : pos(out);
    }

    /** Nobody goes down into these places for a while. A whole house is open again with one step before its door. */
    void mark(SitePocket.Room room, int now) {
        if (marks.size() > 4096) marks.values().removeIf(until -> until <= now);
        int until = now + (room.cells().size() > SitePocket.HOLE ? 2 * FRESH : REMEMBER);
        for (var at : room.cells()) marks.put(pos(at), until);
    }

    void mark(BlockPos feet, int now) { marks.put(feet.immutable(), now + REMEMBER); }

    /** A known hole, unless this player is in the same one. */
    boolean avoid(Player p, BlockPos feet, int now) {
        var until = marks.get(feet);
        if (until == null) return false;
        if (until > now) return !shares(p, feet, now);
        marks.remove(feet);
        // It may have been filled or bridged since.
        var room = SitePocket.room(ground.get(), cell(feet), Double.NaN);
        if (room.open()) return false;
        mark(room, now);
        return avoid(p, feet, now);
    }

    /** Look at a footing nobody has tried yet, and remember it if there is no way back up. */
    boolean trap(Player p, BlockPos feet, int now) {
        return !shares(p, feet, now) && pit(feet, now);
    }

    /** In the same hole. From the rim one also gets down there, but that is no reason to go. */
    private boolean shares(Player p, BlockPos feet, int now) {
        if (p.blockPosition().equals(feet)) return true;
        var room = room(p, now, false);
        return !room.open() && room.cells().contains(cell(feet));
    }

    /** No way out from here for anybody. */
    boolean pit(BlockPos feet, int now) {
        if (marks.getOrDefault(feet, 0) > now) return true;
        var room = SitePocket.room(ground.get(), cell(feet), Double.NaN);
        if (room.open()) return false;
        mark(room, now);
        return true;
    }
}
