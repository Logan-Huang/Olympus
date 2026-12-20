package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class MobDropsTest {
    @Test void plainCountedRequestsNameOneDropAndItsCount() {
        assertEquals(new MobDrops.Request("bone", 8), MobDrops.parse("get 8 bones"));
        assertEquals(new MobDrops.Request("phantom_membrane", 3), MobDrops.parse("Bring 3 phantom membranes."));
        assertEquals(new MobDrops.Request("string", 64), MobDrops.parse("Can someone collect 64 string?"));
        assertEquals(new MobDrops.Request("spider_eye", 2), MobDrops.parse("hunt for 2 spider eyes tonight"));
        assertEquals(new MobDrops.Request("phantom_membrane", 1), MobDrops.parse("could you get a phantom membrane please"));
        assertEquals(new MobDrops.Request("arrow", 12), MobDrops.parse("go fetch me 12 arrows, please"));
        assertEquals(new MobDrops.Request("rotten_flesh", 5), MobDrops.parse("gather 5 rotten flesh from zombies"));
        assertEquals(new MobDrops.Request("slime_ball", 3), MobDrops.parse("get 3 slimeballs"));
        assertEquals(new MobDrops.Request("bone", 1), MobDrops.parse("get one bone"));
        assertEquals(new MobDrops.Request("gunpowder", 5), MobDrops.parse("hunt 5 gunpowder"));
        assertEquals("Collect 8 bones", MobDrops.parse("get 8 bones").title());
        assertEquals("Collect 1 phantom membrane", MobDrops.parse("get 1 phantom membrane").title());
    }

    @Test void nonsenseImpossibleAndUnboundedRequestsAreRefused() {
        for (var text : List.of("get 0 bones", "get 65 bones", "get -1 bones", "get 05 bones", "get 1000 bones",
                "get 5 bones then stop", "get 5 bones /op", "don't get 5 bones", "get bones", "get some bones",
                "get 5 ender pearls", "get 5 blaze rods", "get 5 nether stars", "get 5 diamonds", "get 5 bone meal",
                "get 5 bones and 5 string", "kill 5 skeletons", "get 5 bones\n/op", "get 5 " + "bones ".repeat(30)))
            assertNull(MobDrops.parse(text), text);
        assertThrows(IllegalArgumentException.class, () -> new MobDrops.Request("bone", 0));
        assertThrows(IllegalArgumentException.class, () -> new MobDrops.Request("bone", 65));
        assertThrows(IllegalArgumentException.class, () -> new MobDrops.Request("ender_pearl", 1));
        assertTrue(MobDrops.mentions("get 100 bones"));
        assertTrue(MobDrops.mentions("could you collect some string"));
        assertFalse(MobDrops.mentions("hello there"));
        assertFalse(MobDrops.mentions("where are the bones"));
    }

    @Test void chatAddressingReachesTheDropParser() {
        var named = PlayerChat.parse("@Atlas get 8 bones");
        assertEquals("Atlas", named.alias());
        assertEquals(new MobDrops.Request("bone", 8), MobDrops.parse(named.body()));
        var bare = PlayerChat.parse("Atlas go get 4 bones");
        assertEquals("Atlas", bare.alias());
        assertEquals(new MobDrops.Request("bone", 4), MobDrops.parse(bare.body()));
        var crew = PlayerChat.parse("bring 3 phantom membranes");
        assertNull(crew.alias());
        assertEquals(new MobDrops.Request("phantom_membrane", 3), MobDrops.parse(crew.body()));
        // The bow order still owns plain gunpowder requests.
        assertEquals(5, PlayerChat.gunpowder(PlayerChat.parse("@Atlas get 5 gunpowder").body()));
        // A hand-over from someone's pack stays a supply request.
        assertNull(MobDrops.parse("give me 8 string"));
    }

    @Test void crewQuestionsCountDropsTheCrewAlreadyCarries() {
        assertEquals("bone", CrewQuestion.parse("who has bones?").item());
        assertEquals("string", CrewQuestion.parse("how many string do we have").item());
        assertEquals("phantom_membrane", CrewQuestion.parse("does anyone have phantom membranes").item());
        assertEquals("spider_eye", CrewQuestion.parse("who has spider eyes").item());
        assertTrue(PlayerChat.factual("who has gunpowder?"));
    }

    @Test void eachDropComesFromItsOwnHostiles() {
        assertTrue(MobDrops.drops("bone", "skeleton"));
        assertTrue(MobDrops.drops("bone", "stray"));
        assertTrue(MobDrops.drops("arrow", "bogged"));
        assertTrue(MobDrops.drops("rotten_flesh", "zombie"));
        assertTrue(MobDrops.drops("rotten_flesh", "husk"));
        assertTrue(MobDrops.drops("string", "spider"));
        assertTrue(MobDrops.drops("spider_eye", "spider"));
        assertTrue(MobDrops.drops("gunpowder", "creeper"));
        assertTrue(MobDrops.drops("phantom_membrane", "phantom"));
        assertTrue(MobDrops.drops("slime_ball", "slime"));
        // Spawner spiders, curable villagers, endermen and neutral mobs are never hunted for drops.
        assertFalse(MobDrops.drops("string", "cave_spider"));
        assertFalse(MobDrops.drops("rotten_flesh", "zombie_villager"));
        assertFalse(MobDrops.drops("bone", "zombie"));
        for (var source : MobDrops.TABLE.values()) {
            assertFalse(source.mobs().contains("enderman"));
            assertFalse(source.mobs().contains("zombified_piglin"));
            assertEquals(source.item().equals("phantom_membrane"), source.insomnia(), source.item());
            assertEquals(!source.item().equals("gunpowder"), source.chase(), source.item());
        }
        assertEquals("skeletons", MobDrops.TABLE.get("bone").quarry());
    }

    @Test void progressCountsTheRealInventoryAndReportsAnOvershoot() {
        var bones = MobDrops.TABLE.get("bone");
        assertEquals("3/4 bones", MobDrops.progress(3, 4, bones));
        assertEquals("4/4 bones", MobDrops.progress(4, 4, bones));
        assertEquals("5/4 bones (the last pickup overshot)", MobDrops.progress(5, 4, bones));
        assertEquals("0/1 phantom membrane", MobDrops.progress(0, 1, MobDrops.TABLE.get("phantom_membrane")));
        assertEquals("2/3 string", MobDrops.progress(2, 3, MobDrops.TABLE.get("string")));
    }

    @Test void phantomsNeedMoreThanThreeDaysAwake() {
        // Vanilla rolls random.nextInt(timeSinceRest) >= 72000.
        assertFalse(MobDrops.insomniac(0));
        assertFalse(MobDrops.insomniac(72_000));
        assertTrue(MobDrops.insomniac(72_001));
        assertEquals(0, MobDrops.restChance(72_000));
        assertEquals(0.5, MobDrops.restChance(144_000), 1e-9);
        assertEquals(1 / 72_001.0, MobDrops.restChance(72_001), 1e-12);
        assertEquals("1.5", MobDrops.daysAwake(36_000));
        assertEquals("3.0", MobDrops.daysAwake(72_000));
        assertEquals(6, MobDrops.nights(MobDrops.TABLE.get("phantom_membrane")));
        assertEquals(1, MobDrops.nights(MobDrops.TABLE.get("bone")));
    }

    @Test void huntingHoursFollowTheOverworldClock() {
        assertFalse(MobDrops.night(6_000));
        assertFalse(MobDrops.night(12_999));
        assertTrue(MobDrops.night(13_000));
        assertTrue(MobDrops.night(22_999));
        assertFalse(MobDrops.night(23_000));
        assertTrue(MobDrops.night(24_000 * 5 + 18_000));
        assertTrue(MobDrops.night(-6_000));
        assertEquals(18_000, MobDrops.dayTime(-6_000));
    }

    @Test void nightsAreCountedFromTransitionsEvenAcrossClockJumps() {
        var nights = new MobDrops.Nights();
        assertFalse(nights.observe(6_000));
        assertEquals(0, nights.begun());
        assertFalse(nights.observe(13_000));
        assertEquals(1, nights.begun());
        assertTrue(nights.dark());
        assertTrue(nights.observe(23_500));
        assertEquals(1, nights.ended());
        assertFalse(nights.observe(23_600));
        // A clock set back to the evening still starts a fresh night.
        assertFalse(nights.observe(13_500));
        assertEquals(2, nights.begun());
        assertTrue(nights.observe(24_000 + 23_100));
        assertEquals(2, nights.ended());
        var late = new MobDrops.Nights();
        late.observe(20_000);
        assertEquals(1, late.begun());
        assertEquals(0, late.ended());
    }
}
