package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Re-plan from the actual pack after each normal survival step. Never take a stranger's supplies. */
final class WaterDelivery extends JobSteps {
    private final Tasks tasks;
    private final Agent agent;
    private final DeliveryStore store;
    private final boolean deposit;
    private final MineTrail trail = new MineTrail();
    private int steps;
    private int stage;

    @Override public int step() { return stage; }
    private BlockPos box;
    private BlockPos bank;
    private boolean installing;
    private boolean delivering;
    private boolean delivered;
    private HouseTrip home;
    private String activity = "Preparing water bucket";

    WaterDelivery(Tasks tasks, Agent agent, DeliveryStore store, boolean deposit) {
        this.tasks = tasks;
        this.agent = agent;
        this.store = store;
        this.deposit = deposit;
    }

    private static int count(EntityPlayerMPFake p, String id) {
        return MenuActions.inventory(p).stream().filter(s -> s.id().equals(id)).mapToInt(CraftPlan.Stack::count).sum();
    }

    static int score(EntityPlayerMPFake p, boolean deposit, DeliveryStore store) {
        int bucket = count(p, "water_bucket") > 0 ? 85 : count(p, "bucket") > 0 ? 70 :
                count(p, "iron_ingot") >= 3 ? 55 : count(p, "raw_iron") >= 3 ? 30 : 0;
        return bucket + (deposit && (count(p, "chest") > 0 || store.nearby(p) != null) ? 15 : 0);
    }

    @Override String name() { return activity; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (delivered) return null;
        if (++steps > 88) return fail("resupply limit reached");
        if (!p.onGround() || p.isInLiquid()) return fail("need solid ground");
        if (bank == null) {
            bank = p.blockPosition().immutable();
            if (deposit) box = store.nearby(p);
        }
        boolean full = count(p, "water_bucket") > 0;
        boolean bucket = full || count(p, "bucket") > 0;
        if (!bucket && count(p, "iron_ingot") < 3) {
            if (p.level() != p.level().getServer().overworld()) return fail("need a bucket or three iron ingots here");
            var decision = Civilization.plan(agent, p, tasks, 0, 0, trail, true);
            activity = "Preparing iron · " + decision.goal().steps().get(decision.goal().current());
            return decision.action() == null ? fail("need three plain iron ingots") : decision.action();
        }
        var ascent = trail.retrace(tasks, p, false, true);
        if (ascent != null) {
            activity = "Retracing mine to the surface";
            return ascent.action();
        }
        if (!bucket) return supplies(p, "bucket", 0);
        // A finished house with storage takes the bucket. Only without one does a chest go up out here.
        boolean indoors = deposit && box == null && tasks.homes.takes(p, "water_bucket");
        if (deposit && box == null && !indoors && count(p, "chest") == 0) return supplies(p, "chest", 8);
        if (!full) {
            stage = 1;
            activity = "Collecting water";
            return new FillBucket(tasks.claims());
        }
        if (!deposit) {
            activity = "Water bucket in my pack";
            return null;
        }
        stage = 2;
        activity = "Delivering water bucket";
        if (indoors) {
            home = tasks.homes.deliver(agent, p, tasks, new HomeChest.Gift("water_bucket", 1));
            if (home != null) return home;
        }
        if (bank.distSqr(p.blockPosition()) > 9) return new Walk(bank, 1.5);
        if (box == null) {
            box = space(p);
            if (box == null) return fail("need room for a single chest on dry ground");
            installing = true;
            return tasks.place("chest", box);
        }
        if (!store.owns(p, box)) return fail("delivery chest changed or no longer visible");
        delivering = true;
        var transfer = tasks.transfer("water_bucket", 1, true, box);
        return new Skill() {
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                return store.owns(actor, box) ? transfer.tick(actor) : Outcome.FAILED;
            }
            @Override public String detail() { return transfer.detail() + " to " + box.toShortString(); }
            @Override public void stop(EntityPlayerMPFake actor) { transfer.stop(actor); }
        };
    }

    private Skill supplies(EntityPlayerMPFake p, String recipe, int cost) {
        activity = "Preparing " + recipe;
        boolean table = Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        int need = cost + (!table && count(p, "crafting_table") == 0 ? 4 : 0);
        int boards = 0, logs = 0;
        for (var s : MenuActions.inventory(p)) {
            if (s.id().contains(":")) continue;
            if (s.id().endsWith("_planks")) boards += s.count();
            if (s.id().endsWith("_log")) logs += s.count();
        }
        if (boards + 4 * logs < need) return tasks.nearbyWood(Math.ceilDiv(need - boards - 4 * logs, 4));
        if (boards < need) return tasks.craft("planks", Math.ceilDiv(need - boards, 4));
        return Workshop.craft(tasks, p, Civilization.heading(agent, 0), recipe, 1);
    }

    private BlockPos space(EntityPlayerMPFake p) {
        for (int i = 1; i <= 2; i++) for (var side : Direction.Plane.HORIZONTAL) {
            var pos = p.blockPosition().relative(side, i);
            if (tasks.claims().building(pos) || tasks.claims().inYard(pos) || !Protection.permits(p, pos)) continue;
            var view = Sight.ray(p, Vec3.atCenterOf(pos));
            if (view == null || view.getType() != HitResult.Type.MISS || !p.level().getBlockState(pos).isAir()) continue;
            var lid = Sight.ray(p, Vec3.atCenterOf(pos.above()));
            if (lid != null && lid.getType() == HitResult.Type.MISS && p.level().getBlockState(pos.above()).isAir()
                    && !Place.occupied(p, pos) && Place.support(p, pos, true) != null) return pos;
        }
        return null;
    }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) { return failed == home && Farm.ready(p) && steps < 80; }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child == home) {
            delivered = home.moved().containsKey("water_bucket");
            if (delivered) activity = "Put a water bucket into our storage at home";
        } else if (installing) {
            installing = false;
            if (!store.remember(p, box) || !tasks.storage().owns(p, box)) fail("could not verify the new chest");
        } else if (delivering) {
            delivered = true;
            activity = "Delivered a water bucket to chest at " + box.toShortString();
        }
    }
}
