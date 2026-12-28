package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Digs a beach level with the water from one place, as far as the arm reaches, and what comes to light under the water that runs into the holes as well. The drops
 * float up there, and the digger wades in for them with the head above the water. The first layer alone gave 130 pieces of sand on a beach with 450, and every
 * drop in a flooded hole was waited for and left behind.
 */
final class BeachDig implements Skill {
    /** Blocks from one place, blocks to the side that the arm reaches, layers, and how far the water is looked for. */
    static final int MOST = 48, REACH = 4, LAYERS = 3, SHORE = 6;
    /** Cells looked at in one tick, two rays each. */
    private static final int LOOKS = 5;
    /** Until the last pieces have come to rest, for one of them, and for all together. */
    private static final int RISE = 12, ONE = 40, ALL = 500;
    /** For the way to one place on the bank, and until it is given up. */
    private static final int CLIMB = 80, OUT = 320;

    private final Claims claims;
    private final Set<Item> drops;
    private final Seam.Face faces;
    private int most;
    /** The feet at the start. */
    private final BlockPos bank;
    private final List<BlockPos> cells;
    private final Set<UUID> lost = new HashSet<>();
    private Excavate cut, next;
    private ItemEntity after;
    private WaterCrossing.Exits exits;
    private BlockPos exit;
    private int index, dug, before = -1, pause, sweep, spent, climb, had, begun = -1;
    private String detail = "digging on the beach";

    /** @param faces the cut of a cell that the player sees from here, through water as well, or null */
    BeachDig(Claims claims, EntityPlayerMPFake p, int blocks, Set<Item> drops, Seam.Face faces) {
        this.claims = claims;
        this.drops = drops;
        this.faces = faces;
        most = Math.clamp(blocks, 1, MOST);
        bank = p.blockPosition().immutable();
        cells = cells(bank);
    }

    /** One layer after the other from the ground that the player stands on, the nearest cells first. */
    static List<BlockPos> cells(BlockPos bank) {
        var cells = new ArrayList<BlockPos>();
        for (int y = 1; y <= LAYERS; y++) for (int x = -REACH; x <= REACH; x++) for (int z = -REACH; z <= REACH; z++)
            if ((x != 0 || z != 0) && x * x + z * z <= REACH * REACH) cells.add(bank.offset(x, -y, z));
        cells.sort(Comparator.<BlockPos>comparingInt(at -> -at.getY()).thenComparingDouble(at -> at.distSqr(bank)));
        return cells;
    }

    /** Whether water level with the ground lies close by, in sight. Looks at 48 cells at most. */
    static boolean shore(EntityPlayerMPFake p) {
        var ground = p.blockPosition().below();
        for (int far = 2; far <= SHORE; far += 2) for (int side = 0; side < 16; side++) {
            var at = ground.offset((int) Math.round(far * Math.cos(side * Math.PI / 8)), 0, (int) Math.round(far * Math.sin(side * Math.PI / 8)));
            if (p.level().getBlockState(at).is(Blocks.WATER) && Sight.hits(Sight.soil(p, Vec3.atBottomCenterOf(at).add(0, .8, 0)), at)) return true;
        }
        return false;
    }

    /** Gathers what has come out, and that is it. */
    void enough() { most = dug; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.getHealth() <= 6) return Outcome.FAILED;
        if (begun < 0) {
            begun = p.level().getServer().getTickCount();
            had = held(p);
        }
        if (cut != null) {
            var result = cut.tick(p);
            detail = cut.detail();
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            if (result == Outcome.SUCCESS) {
                dug++;
                pause = Seam.PAUSE;
            }
            return Outcome.RUNNING;
        }
        pause--;
        if (sweep == 0 && dug < most && Farm.ready(p) && p.onGround() && p.blockPosition().equals(bank) && room(p)) {
            for (int i = 0; i < LOOKS && next == null && index < cells.size(); i++) next = open(p, cells.get(index++));
            // The water has come into the holes meanwhile, and what lies below them can be dug.
            if (next == null && index >= cells.size() && dug > before) {
                before = dug;
                index = 0;
            }
            if (next != null && pause <= 0) {
                cut = next;
                next = null;
            }
            if (cut != null || next != null || index < cells.size()) return Outcome.RUNNING;
        }
        return dug == 0 ? Outcome.FAILED : gather(p);
    }

    /** Below the own ground only under water. Out of a dry hole two deep there would be no way up. */
    private Excavate open(EntityPlayerMPFake p, BlockPos at) {
        return at.getY() < bank.getY() - 1 && !p.level().getBlockState(at.above()).is(Blocks.WATER) ? null : faces.cut(p, at);
    }

    private int held(EntityPlayerMPFake p) { return drops.stream().mapToInt(p.getInventory()::countItem).sum(); }

    private boolean room(EntityPlayerMPFake p) { return drops.stream().allMatch(item -> MenuActions.hasRoom(p, new ItemStack(item))); }

    /** Straight to one piece after the other, through the holes and the water in them. */
    private Outcome gather(EntityPlayerMPFake p) {
        detail = "gathering what fell out";
        boolean wet = p.isInWater();
        if (++sweep <= RISE && !wet) return Outcome.RUNNING;
        if (after == null || !after.isAlive() || ++spent > ONE || spent % 10 == 0 && !open(p, after)) {
            if (after != null && after.isAlive()) lost.add(after.getUUID());
            after = sweep > ALL || !room(p) || p.isUnderWater() ? null : nearest(p);
            spent = 0;
        }
        if (after == null) return leave(p, wet);
        toward(p, after.position(), wet);
        return Outcome.RUNNING;
    }

    /** Forward, and up at every edge. In water the key stays down, so that nobody sinks into a hole. */
    private static void toward(EntityPlayerMPFake p, Vec3 goal, boolean wet) {
        Swim.wading(p);
        var delta = goal.subtract(p.position()).horizontal();
        boolean on = delta.length() > .3;
        if (on) Navigator.steer(p, delta, true);
        var inputs = Survival.inputs(p);
        if (!on) inputs.setForward(0);
        inputs.setSprinting(false).setSneaking(false).start(ActionType.JUMP, wet || p.onGround() && p.horizontalCollision ? Action.continuous() : null);
    }

    /**
     * Up on the beach again, and not back to the pillar in the middle if there is any other place. Nobody stays in a hole that is still dry: in a scene
     * the water came five of six people to the feet there, and that was the end of their trip.
     */
    private Outcome leave(EntityPlayerMPFake p, boolean wet) {
        detail = "climbing out";
        boolean up = !wet && p.onGround() && p.getBlockY() == bank.getY();
        if (up && (exits != null && exits.exhausted() || !island(p, p.blockPosition())) || ++climb > OUT) {
            release(p);
            Olympus.LOG.info("event=beach_dig agent={} from={} at={} dug={} held={} lost={} ticks={} gather={} climb={}", p.getScoreboardName(), bank.toShortString(),
                    p.blockPosition().toShortString(), dug, held(p) - had, lost.size(), p.level().getServer().getTickCount() - begun, sweep - climb, climb);
            return Outcome.SUCCESS;
        }
        if (exits == null) {
            exits = new WaterCrossing.Exits(p, bank.getY() - 1, Vec3.ZERO);
            exits.refuse(bank);
        }
        if (exit == null || climb % CLIMB == 0) {
            exit = exits.search(p);
            if (exit != null && island(p, exit)) exit = null;
            if (exit == null && exits.exhausted()) exit = bank;
        }
        toward(p, exit == null ? p.position() : Vec3.atBottomCenterOf(exit), wet);
        return Outcome.RUNNING;
    }

    /** What somebody has dug around and left. The next way from there leads through the water again. */
    private static boolean island(EntityPlayerMPFake p, BlockPos exit) {
        int firm = 0;
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var at = exit.below().relative(side);
            if (p.level().getBlockState(at).isCollisionShapeFullBlock(p.level(), at)) firm++;
        }
        return firm < 2;
    }

    /** Pieces of this dig that float or lie in sight, with nothing but own holes, safe water and level ground on the way. */
    private ItemEntity nearest(EntityPlayerMPFake p) {
        var pieces = new ArrayList<ItemEntity>();
        int age = p.level().getServer().getTickCount() - begun + 1;
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), p.getBoundingBox().inflate(8, 2, 8),
                d -> d.isAlive() && drops.contains(d.getItem().getItem()) && d.getAge() <= age && !lost.contains(d.getUUID()) && d.getY() > bank.getY() - 2.6
                        && Recovery.visible(p, d) && Salvage.unclaimed(d) && !claims.salvage.protectedDrop(d), pieces, 64);
        pieces.sort(Comparator.comparingDouble(p::distanceToSqr));
        for (var piece : pieces) if (open(p, piece)) return piece;
        return null;
    }

    private boolean open(EntityPlayerMPFake p, ItemEntity piece) {
        var delta = piece.position().subtract(p.position());
        if (piece.position().subtract(Vec3.atBottomCenterOf(bank)).horizontalDistance() > REACH + SHORE) return false;
        for (var cell : Sweep.cells(p.getX(), p.getZ(), delta.x, delta.z, .3)) if (!open(p, cell.x(), cell.z())) return false;
        return true;
    }

    /** Ground level with the bank, a hole one deep, or water. */
    private boolean open(EntityPlayerMPFake p, int x, int z) {
        var level = p.level();
        var ground = new BlockPos(x, bank.getY() - 1, z);
        if (!Protection.canWalk(p, ground.above())) return false;
        for (var room : new BlockPos[] {ground.above(), ground.above(2)})
            if (!level.getBlockState(room).getCollisionShape(level, room).isEmpty() || !level.getFluidState(room).isEmpty()) return false;
        for (var at : new BlockPos[] {ground, ground.below()}) {
            var state = level.getBlockState(at);
            if (state.is(Blocks.WATER)) return WaterCrossing.safeWater(p, at, state);
            if (!state.isAir()) return state.isCollisionShapeFullBlock(level, at) && !state.is(Blocks.MAGMA_BLOCK);
        }
        return false;
    }

    private static void release(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement().start(ActionType.JUMP, null); }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "dig"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (cut != null) return cut.yieldForRetreat(p);
        stop(p);
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        if (sweep > 0) release(p);
    }
}
