package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

/**
 * Copper turns green by itself. The first visit sets blocks down in the open, five steps apart so that none holds another
 * up, and {@link CrewFields} remembers the place. A later one picks up what has come far enough and scrapes off with an axe
 * what has gone too far. Nobody waits beside it.
 */
final class CopperYard implements Skill {
    private enum Step { FIND, WORK }
    /** The middle of the grid is looked for round the worker, one place in a tick, up or down one step of the ground. */
    private static final int AROUND = 12, STEP = 3, SLOPE = 2;
    private static final java.util.List<BlockPos> MIDDLES = BlockPos.betweenClosedStream(-AROUND / STEP, 0, -AROUND / STEP, AROUND / STEP, 0, AROUND / STEP)
            .map(cell -> new BlockPos(cell.getX() * STEP, 0, cell.getZ() * STEP))
            .sorted(java.util.Comparator.comparingDouble(cell -> cell.distSqr(BlockPos.ZERO))).toList();
    private final Claims claims;
    private final BlockPos from, to;
    private final int wanted;
    private final String wants;
    private final Item item, bright;
    private final boolean fresh;
    private boolean noted, more;
    private Step step;
    private Skill child;
    private BlockPos middle, column;
    private int cursor, cell, ticks, wait, misses, looks, tries, pause, laid, taken, lying;
    private String detail;

    /** {@code yard} is the middle of one that the crew has already, or null for a new one. */
    CopperYard(Tasks tasks, BlockPos yard, String item, int count, BlockPos from, BlockPos to) {
        if (CopperGrid.stage(item) < 1) throw new IllegalArgumentException("Expected weathered copper");
        wants = item;
        this.item = item(item);
        bright = item(CopperGrid.base(item));
        this.from = from;
        this.to = to;
        claims = tasks.claims();
        wanted = Math.clamp(count, 1, 64);
        fresh = yard == null;
        middle = yard;
        step = fresh ? Step.FIND : Step.WORK;
        detail = fresh ? "looking for open ground for the copper" : "walking to the crew's copper";
    }

    private static Item item(String id) { return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 9000 || !p.isAlive()) return end("interrupted");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            boolean cut = child instanceof FieldCut;
            child = null;
            if (cut && result == Outcome.SUCCESS) { taken++; lying--; next(); }
            if (result == Outcome.FAILED && ++misses > 12) return over(p, "the copper is out of reach");
            return Outcome.RUNNING;
        }
        if (pause-- > 0) return Outcome.RUNNING;
        if (!p.onGround() || !Farm.ready(p) || p.containerMenu != p.inventoryMenu) return ++wait > 200 ? over(p, "no steady footing") : Outcome.RUNNING;
        wait = 0;
        if (step == Step.FIND) return find(p);
        if (!claims.acquire(p, middle.below(3), this)) return end("somebody is at the copper already");
        return work(p);
    }

    private static Vec3 top(BlockPos soil) { return Vec3.atBottomCenterOf(soil).add(0, .95, 0); }

    /** Where a block would lie in this column: on natural ground that shows, with nothing on it but grass. */
    private BlockPos room(EntityPlayerMPFake p, BlockPos around) {
        for (int n = 0; n <= 2 * SLOPE; n++) {
            var at = around.above((n & 1) == 0 ? n / 2 : -(n + 1) / 2);
            var hit = Sight.soil(p, top(at.below()));
            if (hit == null || !Sight.hits(hit, at.below()) || hit.getDirection() != Direction.UP) continue;
            var state = p.level().getBlockState(at);
            return Excavate.allowed(p.level().getBlockState(at.below())) && (state.isAir() || NavigationTerrain.cover(state))
                    && p.level().getBlockState(at.above()).isAir() && Protection.permits(p, at) && !claims.inYard(at) && !claims.building(at)
                    ? at.immutable() : null;
        }
        return null;
    }

    private Outcome find(EntityPlayerMPFake p) {
        if (cursor < MIDDLES.size()) {
            var spot = p.blockPosition().offset(MIDDLES.get(cursor++));
            if (from != null && SchematicSupply.near(spot, from, to, CopperGrid.SPAN + 6) || !claims.outsideFrontage(spot, CopperGrid.SPAN + 2)) return Outcome.RUNNING;
            int good = 0, bad = 0;
            for (var c : CopperGrid.CELLS) {
                if (room(p, spot.offset(c.x(), 0, c.z())) != null) good++;
                else if (++bad > CopperGrid.CELLS.size() - CopperGrid.LEAST) return Outcome.RUNNING;
            }
            if (good < CopperGrid.LEAST) return Outcome.RUNNING;
            middle = spot.immutable();
            step = Step.WORK;
            detail = "laying copper out at " + middle.toShortString();
            return Outcome.RUNNING;
        }
        cursor = 0;
        var away = ++looks > 4 || from == null ? null : SchematicSupply.away(p, from, to, 8 + 8 * looks);
        if (away == null) return end("no open ground for the copper");
        child = away;
        return Outcome.RUNNING;
    }

    /** The copper of this column, whatever has become of it, if the worker sees it. Its lower half first. */
    private BlockPos lies(EntityPlayerMPFake p, BlockPos around) {
        for (int dy = -SLOPE; dy <= SLOPE; dy++) {
            var at = around.above(dy);
            if (seen(p, at) != null && CopperGrid.base(wants).equals(CopperGrid.base(StudioHarvest.id(p.level().getBlockState(at))))) return at.immutable();
        }
        return null;
    }

    /** Where to look at it: its middle, its foot, or the side that a door or a hatch stands on. Null when all of that is hidden. */
    private static Vec3 seen(EntityPlayerMPFake p, BlockPos at) {
        var middle = Vec3.atCenterOf(at);
        for (var point : new Vec3[]{middle, middle.add(0, -.4, 0), middle.add(.45, 0, 0), middle.add(-.45, 0, 0), middle.add(0, 0, .45), middle.add(0, 0, -.45)})
            if (Sight.hits(Sight.ray(p, point), at)) return point;
        return null;
    }

    private void next() {
        cell++;
        tries = 0;
        column = null;
    }

    private Outcome work(EntityPlayerMPFake p) {
        if (cell >= CopperGrid.CELLS.size()) return over(p, null);
        var c = CopperGrid.CELLS.get(cell);
        var around = middle.offset(c.x(), 0, c.z());
        detail = fresh ? "setting copper out · " + laid : "collecting " + wants + " · " + taken + "/" + wanted;
        double dx = around.getX() + .5 - p.getX(), dz = around.getZ() + .5 - p.getZ();
        if (dx * dx + dz * dz > 3 * 3) {
            if (++tries > 3) { next(); return Outcome.RUNNING; }
            child = new Walk(around.atY(p.getBlockY()), 2.2).surfaceTrip(p.blockPosition());
            return Outcome.RUNNING;
        }
        if (++tries > 14) { next(); return Outcome.RUNNING; }
        var at = lies(p, around);
        if (at == null) {
            int slot = fresh ? Farm.slot(p, bright) : -1;
            var room = slot < 0 ? null : room(p, around);
            if (room == null) { next(); return Outcome.RUNNING; }
            var state = p.level().getBlockState(room);
            if (!state.isAir()) {
                var aim = Vec3.atBottomCenterOf(room).add(0, .1, 0);
                if (Sight.aim(p, room, aim) == null) { next(); return Outcome.RUNNING; }
                child = new Excavate(claims, room, state, aim);
                return Outcome.RUNNING;
            }
            var hit = p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(room)) ? null : Place.support(p, room, true);
            if (hit == null) {
                child = new Walk(room.relative(p.getDirection().getOpposite(), 2), .6);
                return Outcome.RUNNING;
            }
            if (!Craft.select(p, slot)) return over(p, "cannot hold the copper");
            UseBlock.click(p, hit);
            pause = 4;
            if (CopperGrid.stage(StudioHarvest.id(p.level().getBlockState(room))) < 0) return Outcome.RUNNING;
            laid++;
            lying++;
            next();
            return Outcome.RUNNING;
        }
        if (!at.equals(column)) {
            column = at;
            lying++;
        }
        var state = p.level().getBlockState(at);
        String block = StudioHarvest.id(state);
        var point = seen(p, at);
        if (taken >= wanted && CopperGrid.ripe(block, wants)) more = true;
        if (taken >= wanted || !CopperGrid.ripe(block, wants) || point == null || p.getInventory().getFreeSlot() < 0) { next(); return Outcome.RUNNING; }
        if (block.equals(wants)) {
            var cut = Excavate.worked(claims, at, state, point);
            child = new FieldCut(claims, cut, p, Block.byItem(item).asItem());
            return Outcome.RUNNING;
        }
        // Gone too far. An axe takes the last layer off again.
        int axe = FieldTools.best(p, "axe");
        var hit = Sight.aim(p, at, point);
        if (axe < 0 || hit == null || !Craft.select(p, axe)) { next(); return Outcome.RUNNING; }
        UseBlock.transform(p, hit);
        pause = 4;
        return Outcome.RUNNING;
    }

    private void note(EntityPlayerMPFake p) {
        noted = true;
        var fields = CrewFields.of(p.level().getServer());
        if (lying > 0) fields.set(middle, CopperGrid.base(wants), p.level().getGameTime() + (fresh ? CopperGrid.FIRST : more ? 0 : CopperGrid.AGAIN));
        else if (middle != null) fields.remove(middle);
        Olympus.LOG.info("event=copper_yard agent={} at={} item={} laid={} taken={} lying={}", p.getScoreboardName(),
                middle == null ? "" : middle.toShortString(), wants, laid, taken, lying);
    }

    private Outcome over(EntityPlayerMPFake p, String reason) {
        note(p);
        return end(reason != null ? reason : taken > 0 ? "collected " + taken + " blocks of copper" : fresh ? "set " + laid + " blocks of copper out" : "the copper is not green yet");
    }

    private Outcome end(String reason) {
        detail = reason;
        return laid + taken > 0 || !fresh && cell >= CopperGrid.CELLS.size() ? Outcome.SUCCESS : Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "craft"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        // Called away half way through. What lies there already goes on weathering, and the crew has to know.
        if (fresh && laid > 0 && !noted) note(p);
        claims.release(this);
    }
}
