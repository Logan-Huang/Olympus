package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.tags.ItemTags;

import java.util.HashSet;
import java.util.Map;

import static dev.olympus.server.SupplyRoster.Duty;

/** Useful jobs for a free resident whose personal wood run would duplicate a crew search. */
final class SupplyWork {
    record Offer(Duty duty, String goal, Skill work) {}
    record Handoff(Skill give, Skill take) {}

    static int boards(EntityPlayerMPFake player) {
        int count = 0;
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(ItemTags.LOGS)) count += stack.getCount() * 4;
            if (stack.is(ItemTags.PLANKS)) count += stack.getCount();
        }
        return count;
    }

    static boolean request(Skill skill) {
        // An unfinished tree already owns work and a return route. Never discard it.
        return skill instanceof Gather gather ? gather.availableForCrew() : skill.skillName().equals("forage");
    }

    /** One two-log starter kit from a nearby worker with at least six logs' worth of lumber.
     * The normal WoodPool exchange checks sight, toss clearance and both inventory changes. */
    static Handoff starter(EntityPlayerMPFake donor, EntityPlayerMPFake recipient) {
        if (donor.level() != recipient.level() || donor.distanceToSqr(recipient) > 16 * 16
                || !donor.hasLineOfSight(recipient) || boards(donor) < 24) return null;
        var pool = new WoodPool();
        var order = pool.new Request(recipient);
        order.post(2, 8, true);
        var give = pool.offer(donor, () -> true);
        if (give == null) return null;
        return new Handoff(give, new Skill() {
            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (order.delivered()) return Outcome.SUCCESS;
                if (p != recipient || !order.holding() || !Farm.ready(p)) return Outcome.FAILED;
                Survival.inputs(p).stopMovement();
                return Outcome.RUNNING;
            }
            @Override public String detail() { return "receiving timber for tools"; }
            @Override public void stop(EntityPlayerMPFake p) { order.close(); }
        });
    }

    static Offer alternative(Agent agent, EntityPlayerMPFake p, Tasks tasks, Initiative initiative,
                             SupplyRoster roster, SupplyRoster.Needs needs) {
        if (!Farm.ready(p) || !p.onGround() || !Protection.permits(p, p.blockPosition())
                || p.getInventory().getFreeSlot() < 0 || CaveAscent.underBank(p)) return null;
        if (roster.open(needs, Duty.STOCK) && boards(p) < 8 && !tasks.claims().inYard(p.blockPosition())) {
            var run = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<>(), new StockRun.Need(2, 8, Map.of()));
            if (run != null) return new Offer(Duty.STOCK, "Collect timber from shared storage", run);
        }
        if (roster.open(needs, Duty.FOOD)) {
            var work = initiative.foodShift(agent, p, tasks);
            if (work != null) return new Offer(Duty.FOOD, "Prepare food for the crew", work);
        }
        if (!MealPolicy.timberReady(p.getHealth(), p.getFoodData().getFoodLevel())) return null;
        if (roster.open(needs, Duty.STONE) && Prospect.stone(p) < 8 && FieldTools.level(p, "pickaxe") >= 1
                && !tasks.claims().inYard(p.blockPosition())) {
            var ore = ExposedOre.find(p, tasks.claims());
            if (ore != null) return new Offer(Duty.STONE, "Collect exposed ore", ore);
            var stone = tasks.claims().vision.locate(p, "stone", tasks.claims());
            if (stone != null && stone.distSqr(p.blockPosition()) <= 12 * 12)
                return new Offer(Duty.STONE, "Gather stone for tools", tasks.quarry(8 - Prospect.stone(p)));
        }
        if (roster.open(needs, Duty.SURVEY) && Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 11000L) {
            var center = initiative.surveyCenter(agent, p, tasks);
            var watch = tasks.claims().vision.patrol(p, center, tasks.claims());
            if (watch != null) return new Offer(Duty.SURVEY, "Share new sightings around camp", watch);
        }
        return null;
    }
}
