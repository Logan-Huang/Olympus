package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AssemblyReturnTest {
    private static SchematicPlan plan;

    @BeforeAll static void setup() {
        ClickBench.start();
        var model = new SchematicFile.Model("schem", 1, 1, 1, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{1}, 1, 0, 0, 0, 1);
        plan = SchematicPlan.analyze("assembly.schem", model, List.of(), Map.of());
    }

    private static SchematicBuild reserve(Claims claims, BlockPos goal) {
        var site = new SchematicBuild(plan, goal, List.of(new Agent("Atlas", "Atlas")), null, null, List.of(), null);
        claims.reserveYard(site, site.area());
        assertEquals(goal, site.rally());
        return site;
    }

    @Test void theSameAssemblyIsUsefulAgainAfterTheYardCloses() {
        var yard = new BlockPos(200, -51, 200);
        var start = yard.east(560);
        var here = start.west(77);
        var claims = new Claims(null);
        assertFalse(Initiative.staleAssembly(claims, start, here, 56));
        var site = reserve(claims, yard);
        assertTrue(Initiative.staleAssembly(claims, start, here, 56));
        claims.releaseYard(site);
        assertFalse(Initiative.staleAssembly(claims, start, here, 56));
    }

    @Test void bothEastBankApproachesGainedGroundEvenWithDifferentLandings() {
        var claims = new Claims(null);
        reserve(claims, new BlockPos(-47, 107, 12));
        var bank = new BlockPos(513, 63, 8);
        assertTrue(Initiative.staleAssembly(claims, bank, new BlockPos(437, 63, -41), 56));
        assertTrue(Initiative.staleAssembly(claims, bank, new BlockPos(442, 66, 9), 56));
    }

    @Test void aLocalRallyOrSideTripStillRegroups() {
        var claims = new Claims(null);
        var yard = new BlockPos(200, 80, 200);
        reserve(claims, yard);
        var start = yard.east(560);
        assertFalse(Initiative.staleAssembly(claims, yard.east(128), yard.east(50), 56));
        assertFalse(Initiative.staleAssembly(claims, start, start.north(80), 56));
        assertFalse(Initiative.staleAssembly(claims, start, start.east(80), 56));
        assertFalse(Initiative.staleAssembly(claims, start, start.below(80), 56));
        assertFalse(Initiative.staleAssembly(claims, start, start.west(56).north(20), 56));
        assertTrue(Initiative.staleAssembly(claims, start, start.west(56).north(20), 24));
    }

    @Test void unrelatedAndCompetingYardsDoNotSelectADirection() {
        var claims = new Claims(null);
        var start = new BlockPos(513, 63, 8);
        var here = start.west(77);
        claims.reserveYard(new net.minecraft.world.phys.AABB(start.west(560)));
        assertFalse(Initiative.staleAssembly(claims, start, here, 56));
        claims.releaseYard();
        reserve(claims, start.west(560));
        reserve(claims, start.east(40));
        assertFalse(Initiative.staleAssembly(claims, start, here, 56));
    }
}
