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

    /** Neither an axe nor a pickaxe. Everybody begins like this, and nothing else gets done before it ends. */
    static boolean bare(EntityPlayerMPFake p) {
        return FieldTools.level(p, "axe") == 0 && FieldTools.level(p, "pickaxe") == 0;
    }

    /** Three logs make a table, an axe and a pickaxe. Someone who has a tree before their eyes need not wait for the
     * timber crew, nor does someone with tools and no wood left for the next handle. It does not count as one of the
     * crew's searches, since nothing is searched for. */
    static Offer firstKit(EntityPlayerMPFake p, Tasks tasks) {
        boolean bare = bare(p);
        if (boards(p) >= (bare ? 12 : HANDLES) || !Farm.ready(p) || !p.onGround() || p.getInventory().getFreeSlot() < 0
                || CaveAscent.underBank(p) || !MealPolicy.timberReady(p.getHealth(), p.getFoodData().getFoodLevel())) return null;
        var work = tasks.firstWood(p, 3, bare);
        return work == null ? null : new Offer(null, bare ? "Make the first tools" : "Cut wood for spare handles", work);
    }
    private static final int HANDLES = 8;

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
        if (!Farm.ready(p) || !p.onGround() || p.getInventory().getFreeSlot() < 0 || CaveAscent.underBank(p)) return null;
        // Everybody starts on the protected ground around the spawn. Nothing can be done there but walk away from it.
        if (!Protection.permits(p, p.blockPosition())) return lookout(agent, p, tasks, initiative, roster, needs);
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
        return lookout(agent, p, tasks, initiative, roster, needs);
    }

    /** Nobody goes on looking for the first tree further than this from where the crew began. Others report theirs. */
    private static final int ASTRAY = 96;

    /** A short walk to a viewpoint. Those without any tool all go: the first tree one of them sees is theirs. */
    private static Offer lookout(Agent agent, EntityPlayerMPFake p, Tasks tasks, Initiative initiative,
                                 SupplyRoster roster, SupplyRoster.Needs needs) {
        if (!roster.open(needs, Duty.SURVEY) && !bare(p)
                || !MealPolicy.timberReady(p.getHealth(), p.getFoodData().getFoodLevel())
                || Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= 11000L) return null;
        var center = initiative.surveyCenter(agent, p, tasks);
        var view = tasks.claims().vision;
        var watch = view.patrol(p, center, tasks.claims());
        if (watch == null && bare(p)) watch = view.patrol(p, center, tasks.claims(), 14);
        if (watch != null) return new Offer(Duty.SURVEY, "Share new sightings around camp", watch);
        // On a steep hilltop there may be no such place in view. Any walk shows more than standing there.
        return bare(p) && p.blockPosition().closerThan(center, ASTRAY) ? new Offer(Duty.SURVEY, "Look for the first tree", new Relocate(tasks.claims())) : null;
    }
}
