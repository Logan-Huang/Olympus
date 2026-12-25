package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Harden concrete powder the way a player does: two holes in the ground beside the worker, a bucket of water into the far
 * one, and then powder into the near one, where it sets at once, and out again with the pickaxe. At the end the water goes
 * back into the bucket and the earth into the holes.
 */
final class ConcreteBath implements Skill {
    private enum Step { FIND, DIG, POUR, SET, CUT, GATHER, SCOOP, FILL, COLLECT }
    /** How far the worker looks for a place, and the cells judged in one tick. */
    private static final int AROUND = 5, LOOKS = 6;
    /** Nearest first. */
    private static final java.util.List<BlockPos> CELLS = BlockPos.betweenClosedStream(-AROUND, 0, -AROUND, AROUND, 0, AROUND)
            .map(BlockPos::immutable).sorted(java.util.Comparator.comparingDouble(cell -> cell.distSqr(BlockPos.ZERO))).toList();
    private final Claims claims;
    private final Tasks tasks;
    private final BlockPos from, to;
    private final Item powder, concrete;
    private final Block hardened;
    private final int wanted;
    private Step step = Step.FIND;
    private Skill child;
    private BlockPos feet, near, far;
    private int cursor, ticks, wait, before, started, laid, misses, filled, looks;
    private String detail, broken;

    ConcreteBath(Tasks tasks, String output, int count, BlockPos from, BlockPos to) {
        if (!output.endsWith("_concrete")) throw new IllegalArgumentException("Expected concrete");
        this.tasks = tasks;
        this.claims = tasks.claims();
        this.from = from;
        this.to = to;
        powder = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(output + "_powder"));
        concrete = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(output));
        hardened = Block.byItem(concrete);
        wanted = Math.clamp(count, 1, 64);
        detail = "looking for a place to harden concrete";
    }

    String item() { return BuiltInRegistries.ITEM.getKey(concrete).getPath(); }
    /** What this worker holds at the end, for the crew's own count. */
    int outputCount(EntityPlayerMPFake p) { return p.getInventory().countItem(concrete) + Math.min(wanted - Math.min(wanted, laid), p.getInventory().countItem(powder)); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 6000 || !p.isAlive()) return end(p, "interrupted");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            var done = child;
            child = null;
            return finish(p, done, result);
        }
        if (!p.onGround() || !Farm.ready(p) || !MenuActions.canUseMenu(p) || p.containerMenu != p.inventoryMenu) return ++wait > 200 ? end(p, "no steady footing") : Outcome.RUNNING;
        // Somebody pushed the worker off the edge of the hole.
        if (step != Step.FIND && step != Step.DIG && step != Step.COLLECT && p.position().distanceToSqr(Vec3.atBottomCenterOf(feet)) > 0.5 * 0.5)
            return walk(feet, 0.25);
        return switch (step) {
            case FIND -> find(p);
            case DIG -> dig(p);
            case POUR -> pour(p);
            case SET -> set(p);
            case CUT -> { step = Step.GATHER; yield Outcome.RUNNING; }
            case GATHER -> gather(p);
            case SCOOP -> scoop(p);
            case FILL -> fill(p);
            case COLLECT -> collect(p);
        };
    }

    private Outcome walk(BlockPos to, double radius) {
        child = new Walk(to, radius);
        return Outcome.RUNNING;
    }

    private Outcome finish(EntityPlayerMPFake p, Skill done, Outcome result) {
        if (result == Outcome.SUCCESS) {
            if (done instanceof FieldCut || done instanceof Excavate cut && cut.target().equals(near) && step == Step.CUT) misses = 0;
            return Outcome.RUNNING;
        }
        if (++misses > 4) return end(p, done.detail());
        if (step == Step.DIG && done instanceof Walk) { step = Step.FIND; near = null; }
        return Outcome.RUNNING;
    }

    /** Level, natural ground in the open: a place to stand and two cells in a row, each with solid ground on every side that shows. */
    private Outcome find(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        for (int n = 0; n < LOOKS && cursor < CELLS.size() * 4; cursor++) {
            var spot = here.offset(CELLS.get(cursor / 4));
            var way = Direction.from2DDataValue(cursor % 4);
            if (!stands(p, spot)) { cursor |= 3; continue; }
            n++;
            var one = spot.relative(way).below();
            var two = one.relative(way);
            if (!ground(p, one) || !ground(p, two)) continue;
            boolean tight = true;
            for (var hole : new BlockPos[] {one, two}) for (var wall : Direction.Plane.HORIZONTAL) {
                var at = hole.relative(wall);
                if (at.equals(one) || at.equals(two)) continue;
                tight &= solid(p, at);
            }
            if (!tight) continue;
            feet = spot.immutable();
            near = one.immutable();
            far = two.immutable();
            step = Step.DIG;
            detail = "digging a bath for concrete";
            return p.position().distanceToSqr(Vec3.atBottomCenterOf(feet)) > 0.3 * 0.3 ? walk(feet, 0.25) : Outcome.RUNNING;
        }
        if (cursor < CELLS.size() * 4) return Outcome.RUNNING;
        cursor = 0;
        var away = misses++ > 2 || from == null ? null : SchematicSupply.away(p, from, to, 6);
        if (away == null) return end(p, "no level ground for a bath");
        child = away;
        return Outcome.RUNNING;
    }

    private static Vec3 top(BlockPos pos) { return Vec3.atBottomCenterOf(pos).add(0, 0.98, 0); }

    private boolean open(EntityPlayerMPFake p, BlockPos pos) {
        return p.level().getBlockState(pos).isAir() && p.level().getBlockState(pos.above()).isAir();
    }

    private boolean solid(EntityPlayerMPFake p, BlockPos pos) {
        return Sight.hits(Sight.ray(p, top(pos)), pos) && p.level().getBlockState(pos).isFaceSturdy(p.level(), pos, Direction.UP)
                && p.level().getBlockState(pos).isCollisionShapeFullBlock(p.level(), pos);
    }

    private boolean stands(EntityPlayerMPFake p, BlockPos spot) {
        return Protection.permits(p, spot) && open(p, spot) && (spot.equals(p.blockPosition()) || solid(p, spot.below()));
    }

    private boolean ground(EntityPlayerMPFake p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        return solid(p, pos) && open(p, pos.above()) && Excavate.allowed(state) && !Excavate.ore(state) && Protection.permits(p, pos)
                && !claims.building(pos) && !claims.inYard(pos) && !SchematicSupply.near(pos, from, to, 2) && !CaveLid.hollow(p, pos)
                && !Place.occupied(p, pos.above());
    }

    private Outcome dig(EntityPlayerMPFake p) {
        for (var hole : new BlockPos[] {near, far}) {
            var state = p.level().getBlockState(hole);
            if (state.isAir()) continue;
            if (!Excavate.allowed(state) || !Sight.hits(Sight.ray(p, top(hole)), hole)) return retry(p);
            child = new Excavate(claims, hole, state, top(hole));
            return Outcome.RUNNING;
        }
        // Both floors show now. Over a cave the water would run away.
        for (var hole : new BlockPos[] {near, far}) if (Sight.aim(p, hole.below(), top(hole.below())) == null
                || !p.level().getBlockState(hole.below()).isFaceSturdy(p.level(), hole.below(), Direction.UP)) return retry(p);
        // The hole itself belongs to each cut in turn. Its floor stands for the whole bath.
        if (!claims.acquire(p, near.below(), this) || !claims.acquire(p, far.below(), this)) return end(p, "the bath is taken");
        step = Step.POUR;
        return Outcome.RUNNING;
    }

    private Outcome retry(EntityPlayerMPFake p) {
        if (++misses > 4) return end(p, "no dry ground for a bath");
        step = Step.FIND;
        return Outcome.RUNNING;
    }

    private Outcome pour(EntityPlayerMPFake p) {
        if (source(p)) {
            started = before = p.getInventory().countItem(concrete);
            step = Step.SET;
            return Outcome.RUNNING;
        }
        var hit = Sight.aim(p, far.below(), top(far.below()));
        if (hit == null || hit.getDirection() != Direction.UP || !select(p, Items.WATER_BUCKET)
                || Sight.aim(p, far.below(), top(far.below())) == null) return end(p, "cannot pour the water");
        use(p);
        if (!source(p)) return ++misses > 3 ? end(p, "the water would not stay") : Outcome.RUNNING;
        detail = "hardening " + item();
        return Outcome.RUNNING;
    }

    private boolean source(EntityPlayerMPFake p) {
        var state = p.level().getBlockState(far);
        return state.is(Blocks.WATER) && state.getFluidState().isSource();
    }

    private Outcome set(EntityPlayerMPFake p) {
        if (laid >= wanted || p.getInventory().countItem(powder) == 0 || p.getInventory().getFreeSlot() < 0 || !source(p)) {
            step = Step.GATHER;
            wait = 0;
            return Outcome.RUNNING;
        }
        if (Excavate.pick(p, hardened.defaultBlockState()) < 0) return end(p, "the pickaxe is gone");
        var hit = Sight.aim(p, near.below(), top(near.below()));
        if (hit == null || hit.getDirection() != Direction.UP || !select(p, powder)) return ++misses > 8 ? end(p, "cannot set the powder") : Outcome.RUNNING;
        UseBlock.click(p, hit);
        if (!p.level().getBlockState(near).is(hardened)) return ++misses > 8 ? end(p, "the powder did not set") : Outcome.RUNNING;
        laid++;
        detail = "hardening " + item() + " " + laid + "/" + wanted;
        step = Step.CUT;
        child = Excavate.hardened(claims, near, hardened.defaultBlockState(), top(near));
        return Outcome.RUNNING;
    }

    /** The pieces float up beside the worker. More powder goes in meanwhile, but never far ahead of the pack. */
    private Outcome gather(EntityPlayerMPFake p) {
        if (p.level().getBlockState(near).is(hardened)) {
            child = Excavate.hardened(claims, near, hardened.defaultBlockState(), top(near));
            step = Step.CUT;
            return Outcome.RUNNING;
        }
        int missing = before + laid - p.getInventory().countItem(concrete);
        boolean more = laid < wanted && p.getInventory().countItem(powder) > 0 && p.getInventory().getFreeSlot() >= 0;
        if (more && missing <= 3) {
            wait = 0;
            step = Step.SET;
            return Outcome.RUNNING;
        }
        if (missing > 0 && ++wait < 60) return Outcome.RUNNING;
        wait = 0;
        // What has not come by now has drifted out of reach. It does not hold up the rest.
        if (missing > 0) before -= missing;
        step = more ? Step.SET : Step.SCOOP;
        return Outcome.RUNNING;
    }

    private Outcome scoop(EntityPlayerMPFake p) {
        if (!source(p)) {
            // The rest runs dry by itself.
            if (++wait < 40 && !p.level().getBlockState(near).isAir()) return Outcome.RUNNING;
            wait = 0;
            step = Step.FILL;
            return Outcome.RUNNING;
        }
        if (!select(p, Items.BUCKET)) { step = Step.FILL; return Outcome.RUNNING; }
        for (double up : new double[] {0.86, 0.5}) {
            if (Sight.aim(p, far, Vec3.atBottomCenterOf(far).add(0, up, 0), ClipContext.Fluid.SOURCE_ONLY) == null) continue;
            use(p);
            if (!source(p)) return Outcome.RUNNING;
        }
        if (++misses > 12) step = Step.FILL;
        return Outcome.RUNNING;
    }

    /** Nobody shall stumble into the holes. The earth of them is in the pack. */
    private Outcome fill(EntityPlayerMPFake p) {
        if (filled > 1) {
            step = Step.COLLECT;
            wait = 0;
            return Outcome.RUNNING;
        }
        var hole = filled++ == 0 ? far : near;
        claims.release(this);
        if (p.level().getBlockState(hole).isAir() && p.getInventory().countItem(Items.DIRT) > 0) child = tasks.place("dirt", hole);
        return Outcome.RUNNING;
    }

    /** Some pieces drift to the far side of the water. With the holes full of earth again they lie on the grass. */
    private Outcome collect(EntityPlayerMPFake p) {
        if (++wait < 12) return Outcome.RUNNING;
        ItemEntity nearest = null;
        if (looks++ < 8 && p.getInventory().getFreeSlot() >= 0) for (var piece : p.level().getEntitiesOfClass(ItemEntity.class,
                new AABB(near).inflate(4, 2, 4), d -> d.isAlive() && d.getItem().is(concrete) && Recovery.visible(p, d)))
            if (nearest == null || p.distanceToSqr(piece) < p.distanceToSqr(nearest)) nearest = piece;
        if (nearest == null) {
            Olympus.LOG.info("event=concrete_bath agent={} item={} laid={} gained={}", p.getScoreboardName(), item(), laid,
                    p.getInventory().countItem(concrete) - started);
            return over();
        }
        wait = 0;
        misses = 0;
        return walk(nearest.blockPosition(), .5);
    }

    private Outcome over() {
        if (broken != null) {
            detail = broken;
            return laid > 0 ? Outcome.SUCCESS : Outcome.FAILED;
        }
        detail = "hardened " + laid + " " + item();
        return laid > 0 ? Outcome.SUCCESS : Outcome.FAILED;
    }

    /** Whatever went wrong, the water goes back into the bucket first. */
    private Outcome end(EntityPlayerMPFake p, String reason) {
        if (broken != null || step == Step.FIND || step == Step.DIG || !p.isAlive() || ticks > 6000) {
            detail = broken != null ? broken : reason;
            return laid > 0 ? Outcome.SUCCESS : Outcome.FAILED;
        }
        broken = reason;
        misses = 0;
        wait = 0;
        step = Step.SCOOP;
        return Outcome.RUNNING;
    }

    private static boolean select(EntityPlayerMPFake p, Item item) {
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(item) && stack.getComponentsPatch().isEmpty()) return Craft.select(p, i);
        }
        return false;
    }

    private static void use(EntityPlayerMPFake p) {
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
    }

    @Override public String detail() { return child instanceof Walk ? "walking to a place for the concrete bath" : detail; }
    @Override public String skillName() { return "craft"; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        claims.release(this);
    }
}
