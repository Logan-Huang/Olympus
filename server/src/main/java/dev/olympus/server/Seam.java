package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Digs one block after the other of the same kind, as a person does who keeps the button down, and gathers what fell out at
 * the end of the run. To walk after every single drop takes three times as long as the digging. It never leaves the
 * spot to dig, takes nothing below its own floor and looks only at cells beside those it has just opened.
 */
final class Seam implements Skill {
    /** The cut of this cell if the player sees the right block in it from here, can reach it and may take it. Otherwise null. */
    interface Face { Excavate cut(EntityPlayerMPFake p, BlockPos pos); }

    /** Blocks in one run, and the pause that a player's own client makes after each. */
    static final int RUN = 16, PAUSE = 5;
    /** Cells looked at in one tick, and cells kept in mind. */
    private static final int LOOKS = 5, OPEN = 64;
    /** How long a drop takes to lie still, how long it may take to get at one of them, and at all of them. */
    private static final int SETTLE = 12, ONE = 50, ALL = 200;

    private final Claims claims;
    private final Set<Item> drops;
    private int most;
    private final Face faces;
    private final Set<BlockPos> missed = new HashSet<>();
    private final Set<UUID> lost = new HashSet<>();
    private final Navigator walk = new Navigator().detour().lavaMargin();
    private PickupRoute pickup = new PickupRoute();
    private List<BlockPos> open = new ArrayList<>();
    private Excavate cut, next;
    private ItemEntity after;
    private int cuts, pause, sweep, spent, begun = -1, floor, lowest = Integer.MIN_VALUE;
    private boolean sweeping, crowded;
    private int clayStart = -1;
    private BlockPos bank, bed;
    private String detail;

    /** @param blocks how many of them are still wanted; {@code first} has been checked by the caller */
    Seam(Claims claims, Excavate first, int blocks, Set<Item> drops, Face faces) {
        this.claims = claims;
        this.cut = first;
        this.most = Math.clamp(blocks, 1, RUN);
        this.drops = drops;
        this.faces = faces;
        detail = first.detail();
    }

    /**
     * Leaves what has fallen below this height. In a pit that is a cave under the room, with no way back up. At a lodge of the 25th two were
     * down there, one of them with 53 stones that got to the fire 2,700 ticks later.
     */
    Seam above(int feet) {
        lowest = feet;
        return this;
    }

    int cuts() { return cuts; }
    /** The digging is over, and what fell out is picked up. */
    boolean gathering() { return sweeping; }
    /** Gathers what has come out, and that is it. */
    void enough() { most = cuts; }
    /** The last failure was that of a cut with somebody in the way. */
    boolean crowded() { return crowded; }

    /** Cells touching this one, the nearest first, and what is level with the player's floor after what stands above it. */
    static List<BlockPos> round(BlockPos last, int floor) {
        var cells = new ArrayList<BlockPos>();
        for (var at : BlockPos.betweenClosed(last.offset(-1, -1, -1), last.offset(1, 1, 1)))
            if (!at.equals(last) && at.getY() >= floor) cells.add(at.immutable());
        cells.sort(Comparator.<BlockPos>comparingInt(at -> at.getY() == floor ? 1 : 0).thenComparingDouble(at -> at.distSqr(last)));
        return cells;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (begun < 0) {
            begun = p.level().getServer().getTickCount();
            if (drops.contains(Items.CLAY_BALL)) clayStart = p.getInventory().countItem(Items.CLAY_BALL);
        }
        if (sweeping) return sweep(p);
        if (cut != null) {
            if (cuts == 0) {
                floor = p.getBlockY() - 1;
                if (cut.target().getY() < floor && clayStart >= 0) {
                    bank = p.blockPosition();
                    bed = cut.target();
                }
            }
            var result = cut.tick(p);
            detail = cut.detail();
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            var at = cut.target();
            var failed = cut;
            cut = null;
            if (result == Outcome.FAILED) {
                missed.add(at);
                crowded = failed.crowded();
                if (cuts == 0) return Outcome.FAILED;
            } else {
                cuts++;
                pause = PAUSE;
                var cells = round(at, floor);
                for (var old : open) if (cells.size() < OPEN && !cells.contains(old)) cells.add(old);
                open = cells;
            }
            return Outcome.RUNNING;
        }
        pause--;
        if (cuts < most && Farm.ready(p) && p.onGround() && room(p)) {
            for (int i = 0; i < LOOKS && next == null && !open.isEmpty(); i++) {
                var at = open.removeFirst();
                if (!missed.contains(at)) next = faces.cut(p, at);
            }
            if (next != null || !open.isEmpty()) {
                if (next != null && pause <= 0) {
                    cut = next;
                    next = null;
                }
                return Outcome.RUNNING;
            }
        }
        sweeping = true;
        return Outcome.RUNNING;
    }

    /** Clay drops four balls. A partial pickup is useful, but give the others time to rise. */
    static Outcome clayPickup(int gained, int cuts, int ticks, boolean bank, boolean stopped) {
        if (!stopped && ticks < (bank ? 64 : SETTLE) && gained < cuts * 4) return Outcome.RUNNING;
        return gained > 0 ? Outcome.SUCCESS : Outcome.FAILED;
    }

    /** A stack can take longer than one pursuit to float from the opened bed into pickup range. */
    static boolean waitAtBank(BlockPos bank, BlockPos bed, BlockPos feet, BlockPos drop, int ticks) {
        return ticks < ALL && bank.equals(feet) && bed.getY() == bank.getY() - 2
                && bed.atY(bank.getY()).distManhattan(bank) == 1
                && (drop.equals(bed) || drop.equals(bed.above()));
    }

    /** Whatever of it lies in sight around here goes into the pack. The last piece needs a moment to come to rest. */
    private Outcome sweep(EntityPlayerMPFake p) {
        boolean stopped = ++sweep > ALL || !Farm.ready(p) || !room(p);
        int gained = clayStart < 0 ? 0 : p.getInventory().countItem(Items.CLAY_BALL) - clayStart;
        if (stopped) return clayStart < 0 ? Outcome.SUCCESS : clayPickup(gained, cuts, sweep, bank != null, true);
        // It was still falling when it was chosen.
        if (after != null && after.getY() <= lowest - 0.5) spent = ONE;
        // A drop drifts while rising. Crouch toward the lip on the same
        // dry block so even the far side of the cut is within pickup range.
        if (bank != null && sweep <= 20 && p.onGround() && !p.isInLiquid()
                && p.blockPosition().equals(bank) && bed.atY(bank.getY()).distManhattan(bank) == 1
                && gained < 4) {
            var center = net.minecraft.world.phys.Vec3.atBottomCenterOf(bank);
            var edge = center.lerp(net.minecraft.world.phys.Vec3.atBottomCenterOf(bed.atY(bank.getY())), .43);
            var delta = edge.subtract(p.position());
            var input = Survival.inputs(p);
            input.setSneaking(true);
            Navigator.steer(p, delta, sweep > 1 && delta.horizontalDistance() > .07);
            return Outcome.RUNNING;
        }
        if (bank != null) Survival.inputs(p).stopMovement().setSneaking(false);
        if (after == null || !after.isAlive() || ++spent > ONE) {
            if (after != null && after.isAlive()) {
                // Let nearest recheck visibility, ownership and safety before waiting another interval.
                boolean rising = bank != null && gained < cuts * 4 && p.onGround() && Recovery.visible(p, after)
                        && after.isInWater() && waitAtBank(bank, bed, p.blockPosition(), after.blockPosition(), sweep);
                if (!rising) lost.add(after.getUUID());
            }
            after = nearest(p);
            pickup = new PickupRoute();
            spent = 0;
        }
        detail = "gathering what fell out";
        if (after == null) {
            walk.stop(p);
            if (clayStart >= 0) return clayPickup(gained, cuts, sweep, bank != null, false);
            return sweep < SETTLE ? Outcome.RUNNING : Outcome.SUCCESS;
        }
        // In arm's reach it comes by itself as soon as it may.
        if (p.getBoundingBox().inflate(1, 0.5, 1).intersects(after.getBoundingBox())) walk.stop(p);
        else if (after.onGround()) {
            // A submerged stack can touch bottom. Never follow it off the bank.
            if (bank != null && (!Recovery.visible(p, after) || after.isInWater())) {
                walk.stop(p);
                return Outcome.RUNNING;
            }
            var result = pickup.approach(p, walk, after, spent + 18);
            if (result != Navigator.Result.WALKING && result != Navigator.Result.ARRIVED) spent = ONE;
        }
        return Outcome.RUNNING;
    }

    private boolean room(EntityPlayerMPFake p) { return drops.stream().allMatch(item -> MenuActions.hasRoom(p, new ItemStack(item))); }

    private ItemEntity nearest(EntityPlayerMPFake p) {
        var lying = new ArrayList<ItemEntity>();
        int age = p.level().getServer().getTickCount() - begun + 1;
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), p.getBoundingBox().inflate(6, 3, 6),
                d -> d.isAlive() && d.getY() > lowest - 0.5 && drops.contains(d.getItem().getItem()) && d.getAge() <= age && !lost.contains(d.getUUID())
                        && Recovery.visible(p, d) && Salvage.unclaimed(d) && !claims.salvage.protectedDrop(d) && claims.salvage.safe(p, d), lying, 32);
        return lying.stream().min(Comparator.comparingDouble(p::distanceToSqr)).orElse(null);
    }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "dig"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (cut != null) return cut.yieldForRetreat(p);
        stop(p);
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        pickup.stop(p);
        walk.stop(p);
        if (bank != null) Survival.inputs(p).setSneaking(false);
    }
}
