package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;

import java.util.List;

/**
 * The nights before there is a house. Nearly everyone killed after dark in natural worlds stood in the open without a
 * shield, and whoever came back with nothing was often killed again before morning. The crew keeps at its walls. A
 * helper who only fetches timber and anybody with bare hands digs in until dawn.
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
        return new Civilization.Decision(new Civilization.Goal("Wait for daylight", List.of("Dig in", "Climb out at dawn"), 0,
                "No shield and no house yet", ""), new NightHole(tasks.claims()));
    }

    /** Under the night sky, trees included, with no house near and nothing to stop an arrow. */
    static boolean stays(Agent agent, EntityPlayerMPFake p, Claims claims, Settlement town) {
        return NightPlan.digsIn(Armory.armed(p), Combat.ownsShield(p), p.getArmorValue(), Civilization.miner(agent))
                && NightHole.wanted(p, claims) && p.level().getBrightness(LightLayer.SKY, p.blockPosition()) >= 8 && !CaveAscent.underBank(p) && !homeNear(p, town);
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
