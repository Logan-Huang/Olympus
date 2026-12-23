package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;

import java.util.List;

/**
 * Nights without a shield. Nearly everyone killed after dark in natural worlds stood in the open without one, and
 * whoever came back with nothing was often killed again before morning. The crew keeps at its walls. A helper who only
 * fetches timber and anybody with bare hands digs in until dawn. With a house near, the work at it goes on, but nobody
 * leaves it for timber, seeds or a round of the fields.
 */
final class NightDuty {
    private static final int PATIENCE = 1_200;

    private NightDuty() {}

    static Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement town, int retries) {
        if (!Farm.ready(p) || !stays(agent, p, tasks.claims(), town)) return null;
        // The wood for an axe is in the pack already. That comes first.
        if (retries == 0 && Armory.axe(tasks, p) != null) return null;
        Olympus.LOG.info("event=night_duty agent={} at={} armed={} health={}", agent.alias(), p.blockPosition().toShortString(),
                Armory.armed(p), p.getHealth());
        return digIn(tasks);
    }

    private static Civilization.Decision digIn(Tasks tasks) {
        return new Civilization.Decision(new Civilization.Goal("Wait for daylight", List.of("Dig in", "Climb out at dawn"), 0,
                "Too dark to go out without a shield", ""), new NightHole(tasks.claims()));
    }

    /** The job the scheduler chose for somebody at home. Null unless it leads out into the dark. */
    static Civilization.Decision instead(Agent agent, EntityPlayerMPFake p, Tasks tasks, Skill job) {
        boolean outing = job instanceof Gather || job instanceof SurveyTrip || NightPlan.outing(job.skillName());
        // Fields and seeds can wait for the sun even behind a shield. One died among four skeletons on the way to a field.
        boolean shield = Combat.ownsShield(p) && !NightPlan.waitsForSun(job.skillName());
        if (!outing || !Farm.ready(p) || !exposed(agent, p, tasks.claims(), shield)) return null;
        Olympus.LOG.info("event=night_duty agent={} at={} armed={} health={} instead={}", agent.alias(),
                p.blockPosition().toShortString(), Armory.armed(p), p.getHealth(), job.skillName());
        return digIn(tasks);
    }

    /** Under the night sky, trees included, with no house near and nothing to stop an arrow. */
    static boolean stays(Agent agent, EntityPlayerMPFake p, Claims claims, Settlement town) {
        return exposed(agent, p, claims) && !homeNear(p, town);
    }

    static boolean exposed(Agent agent, EntityPlayerMPFake p, Claims claims) { return exposed(agent, p, claims, Combat.ownsShield(p)); }

    private static boolean exposed(Agent agent, EntityPlayerMPFake p, Claims claims, boolean shield) {
        return NightPlan.digsIn(Armory.armed(p), shield, p.getArmorValue(), Civilization.miner(agent))
                && NightHole.wanted(p, claims) && p.level().getBrightness(LightLayer.SKY, p.blockPosition()) >= 8 && !CaveAscent.underBank(p);
    }

    /** A vacancy on the walls waits a minute for somebody with a weapon. After that bare hands lay boards too. */
    static boolean unfit(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement town, int waited) {
        return tasks.skill(agent).equals("nighthole") || waited <= PATIENCE && !Armory.armed(p)
                && p.getInventory().countItem(Items.IRON_INGOT) == 0 && stays(agent, p, tasks.claims(), town);
    }

    /** Nobody took the place within that minute. The house comes first, so the nearest one in a dugout is called out. */
    static void call(List<Agent> nearest, Tasks tasks, int waited) {
        if (waited > PATIENCE) nearest.stream().filter(a -> tasks.skill(a).equals("nighthole")).findFirst().ifPresent(tasks::wake);
    }

    static boolean homeNear(EntityPlayerMPFake p, Settlement town) {
        for (var home : town.completed())
            if (new BlockPos(home.x() + home.width() / 2, p.getBlockY(), home.z() + home.depth() / 2)
                    .distSqr(p.blockPosition()) <= 32 * 32) return true;
        return false;
    }
}
