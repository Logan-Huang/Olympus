package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.olympus.server.PeerPolicy.Supplies;
import static dev.olympus.server.PeerPolicy.Topic;
import static org.junit.jupiter.api.Assertions.*;

final class PeerPolicyTest {
    private final Agent atlas = new Agent("Atlas", "Atlas");
    private final Agent hermes = new Agent("Hermes", "Hermes");
    private final Agent ares = new Agent("Ares", "Ares");
    private final Agent athena = new Agent("Athena", "Athena");
    private final PeerPolicy policy = new PeerPolicy();
    private final Supplies shortfall = new Supplies(0, 0, false, "balanced");
    private final Supplies extra = new Supplies(9, 20, false, "balanced");

    @Test void offersAreBoundedByActualNeedExactItemAndReserve() {
        assertEquals(1, extra.offer(shortfall, "oak_log", 6));
        assertEquals(0, extra.offer(shortfall, "oak_log", 0));
        assertEquals(0, extra.offer(shortfall, "apple", 5));
        assertEquals(0, extra.offer(shortfall, "reserved:minecraft:oak_log", 1));
        assertEquals(0, extra.offer(extra, "oak_log", 5));
        assertEquals(0, extra.offer(new Supplies(0, 0, true, "tools"), "oak_log", 5));
        assertEquals(0, extra.offer(new Supplies(0, 0, false, "wood"), "oak_planks", 4));
        assertEquals(4, extra.offer(shortfall, "oak_planks", 14));
        assertEquals(2, extra.offer(new Supplies(2, 2, false, "balanced"), "oak_planks", 9));
        var reserve = new Supplies(8, 13, false, "wood");
        assertEquals(0, reserve.offer(shortfall, "spruce_log", 8));
        assertEquals(1, reserve.offer(shortfall, "spruce_planks", 13));
        assertEquals(new Supplies(3, 0, false, "wood"), Supplies.from(List.of(
                new CraftPlan.Stack("oak_log", 3), new CraftPlan.Stack("reserved:minecraft:oak_pickaxe", 1),
                new CraftPlan.Stack("reserved:minecraft:birch_planks", 20)), "wood"));
    }

    @Test void noSelfTalkRepeatLoopsOrAmbientSpam() {
        assertFalse(policy.allow(atlas, atlas, Topic.REQUEST, 0));
        assertNull(policy.discuss(atlas, shortfall, hermes, extra, 0, false, false, false));
        var message = policy.discuss(atlas, shortfall, hermes, extra, 0, false, false, true);
        assertEquals(Topic.REQUEST, message.topic());
        assertTrue(message.reply().contains("owner"));
        policy.complete(atlas, hermes, message.topic(), 0);
        assertFalse(policy.allow(ares, athena, Topic.SHELTER, 1199));
        assertTrue(policy.allow(ares, athena, Topic.SHELTER, 1200));
        assertFalse(policy.allow(hermes, ares, Topic.SHELTER, 2399));
        assertTrue(policy.allow(hermes, ares, Topic.SHELTER, 2400));
        assertFalse(policy.allow(hermes, atlas, Topic.REQUEST, 50000));
        assertNull(policy.discuss(atlas, shortfall, hermes, extra, 50000, false, false, true));
    }

    @Test void boundedAdviceRespectsFreshObservedResultsAndNeverQuotesPrivateDetails() {
        policy.observe(atlas, "consultation", "succeeded", 5);
        policy.observe(atlas, "gather", "cancelled", 5);
        assertNull(policy.discuss(atlas, shortfall, hermes, extra, 10, false, false, false));
        policy.observe(atlas, "gather", "failed", 50);
        var dialogue = policy.discuss(atlas, shortfall, hermes, extra, 100, false, false, false);
        assertEquals(Topic.RECOVERY, dialogue.topic());
        assertTrue(dialogue.reply().contains("spare a log"));
        assertNull(policy.discuss(atlas, shortfall, hermes, extra, 2450, false, false, false));
        policy.observe(atlas, "quarry", "succeeded", 2500);
        assertEquals(Topic.SUCCESS, policy.discuss(atlas, shortfall, hermes, extra, 2510, false, false, false).topic());
        policy.forget(atlas);
        assertNull(policy.discuss(atlas, shortfall, hermes, extra, 2511, false, false, false));
        assertEquals(Topic.SHELTER, policy.discuss(atlas, shortfall, hermes, extra, 3000, true, false, false).topic());
        assertEquals(Topic.NIGHT, policy.discuss(atlas, shortfall, hermes, extra, 3010, false, true, false).topic());
    }
}
