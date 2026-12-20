package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Visit known librarians first, then offer a workstation to an unemployed adult. */
final class MendingTrade extends JobSteps {
    private static final int ATTEMPTS = 12;
    private final Tasks tasks;
    private final Set<UUID> visited = new HashSet<>();
    private Villager candidate;
    private BlockPos station;
    private BlockPos stand;
    private BlockEntity ownership;
    private int walks;
    private int attempts;
    private int lecterns;
    private boolean recovering;
    private int stage;
    private int roomTries;
    private int waiting;
    private boolean settle;
    private String progress = "looking for a librarian";

    MendingTrade(Tasks tasks) { this.tasks = tasks; }

    @Override String name() { return progress; }
    @Override public int step() { return stage; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || !p.onGround()) return fail("need safe footing");
        if (recovering) {
            if (Progression.count(p, Items.LECTERN) < lecterns) return fail("lectern pickup unconfirmed");
            recovering = false;
            ownership = null;
            station = null;
            settle = true;
            return new Walk(stand, 0.13);
        }
        if (settle) {
            settle = false;
            return new Pause(20);
        }
        if (candidate == null) {
            var visible = TradeSight.nearby(p, Villager.class);
            candidate = visible.stream().filter(MendingTrade::librarian)
                    .filter(v -> !visited.contains(v.getUUID())).findFirst().orElse(null);
            if (candidate == null)
                candidate = visible.stream().filter(MendingTrade::available).findFirst().orElse(null);
            if (candidate == null) return fail(visited.isEmpty() ? "need a visible librarian or unemployed adult"
                    : "checked " + visited.size() + " librarians, no Mending or free apprentice");
            walks = 0;
        }
        if (!TradeSight.visible(p, candidate)) return fail("lost sight of villager");
        if (p.distanceToSqr(candidate) > 2.7 * 2.7 || !p.isWithinEntityInteractionRange(candidate, 0)) {
            if (++walks > 4) return fail("villager moved out of reach");
            progress = "walking to villager";
            return new Walk(candidate.blockPosition(), 1.65);
        }
        if (ownership != null && !librarian(candidate)) return fail("no librarian took the station");
        if (librarian(candidate)) {
            stage = 1;
            var offer = BookOffer.visit(p, candidate, tasks.claims(), this);
            if (offer.purchased()) { stage = 2; progress = offer.detail(); return null; }
            if (!offer.absent()) return fail(offer.detail());
            if (ownership == null) {
                visited.add(candidate.getUUID());
                candidate = null;
                return new Pause(2);
            }
            // Never disturb another workstation, a lectern with a book or a villager with prior trades.
            if (!offer.novice() || attempts >= ATTEMPTS)
                return fail("no Mending after " + attempts + " assignments, left lectern in place");
            if (TradeSight.nearby(p, Villager.class).size() != 1 || !ours(p)) return fail("station no longer exclusive");
            progress = "recovering my unused lectern";
            return Excavate.reclaim(tasks.claims(), station, p.level().getBlockState(station), ownership);
        }
        if (!available(candidate)) return fail("villager has another job");
        stage = 0;
        if (Progression.count(p, Items.LECTERN) == 0) return new LectureSupplies(tasks, 1, true);
        if (Progression.count(p, Items.BOOK) == 0 || Progression.count(p, Items.EMERALD) == 0)
            return fail("bring one book and emeralds before recruiting");
        if (station == null) {
            for (var dir : Direction.Plane.HORIZONTAL) {
                var pos = p.blockPosition().relative(dir);
                if (candidate.blockPosition().distSqr(pos) <= 9 && Progression.open(tasks, p, pos)) {
                    station = pos;
                    break;
                }
            }
        }
        if (station == null && attempts > 0 && roomTries++ < 6) return new Pause(10);
        if (station == null) return fail("need room for a lectern near the apprentice");
        roomTries = 0;
        progress = "setting up librarian " + (++attempts) + "/" + ATTEMPTS;
        lecterns = Progression.count(p, Items.LECTERN);
        stand = p.blockPosition().immutable();
        return tasks.place("lectern", station).lectern();
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Place) {
            if (!Sight.sees(p, station)) { fail("lost sight of new lectern"); return; }
            ownership = p.level().getBlockEntity(station);
            if (ownership == null || !ours(p)) { fail("new lectern unconfirmed"); return; }
            // A villager can defer a recently vacated point of interest for over a minute.
            waiting = 1800;
        } else if (child instanceof Excavate) {
            recovering = true;
            waiting = 140;
        }
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (waiting > 0) {
            if (!TradeSight.visible(p, candidate)) { fail("villager left view"); return Outcome.FAILED; }
            if (recovering) {
                Survival.inputs(p).stopMovement();
                if (waiting < 120 && Progression.count(p, Items.LECTERN) < lecterns && p.onGround()
                        && Protection.permits(p, station) && station.getY() == p.getBlockY()) {
                    var delta = net.minecraft.world.phys.Vec3.atBottomCenterOf(station).subtract(p.position());
                    var floor = new NavigationTerrain(p).at(new NavigationRoute.Cell(station.getX(), station.getZ()));
                    if (delta.horizontalDistance() > 0.84 && delta.horizontalDistance() <= 1.35
                            && floor.usable() && floor.y() == p.getY()) Navigator.steer(p, delta, true);
                }
            }
            boolean ready = recovering ? available(candidate) && Progression.count(p, Items.LECTERN) >= lecterns
                    : librarian(candidate);
            if (!ready) {
                if (--waiting == 0) { fail("waiting for pickup or work hours timed out"); return Outcome.FAILED; }
                return Outcome.RUNNING;
            }
            waiting = 0;
            return Outcome.RUNNING;
        }
        return super.tick(p);
    }

    private boolean ours(EntityPlayerMPFake p) {
        if (ownership == null || !Protection.permits(p, station) || !Sight.sees(p, station)) return false;
        var state = p.level().getBlockState(station);
        return state.is(Blocks.LECTERN) && !state.getValue(LecternBlock.HAS_BOOK)
                && p.level().getBlockEntity(station) == ownership;
    }

    private static boolean librarian(Villager v) {
        return v.getVillagerData().profession().is(VillagerProfession.LIBRARIAN);
    }

    private static boolean available(Villager v) {
        return v.getVillagerData().profession().is(VillagerProfession.NONE);
    }

    private static final class Pause implements Skill {
        private int ticks;
        Pause(int ticks) { this.ticks = ticks; }
        @Override public Outcome tick(EntityPlayerMPFake p) { return --ticks > 0 ? Outcome.RUNNING : Outcome.SUCCESS; }
        @Override public String detail() { return "checking another trade"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }
}
