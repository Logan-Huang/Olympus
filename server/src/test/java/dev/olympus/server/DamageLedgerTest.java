package dev.olympus.server;

import com.google.gson.Gson;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class DamageLedgerTest {
    private static final BlockPos CORNER = new BlockPos(-20, 64, 30);
    private static BlockState planks;

    @BeforeAll static void registry() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        planks = Blocks.SPRUCE_PLANKS.defaultBlockState();
    }

    private static DamageLedger.Site site(String id) { return new DamageLedger.Site(id, "Lodge.schem", CORNER, 40, 40, 40, true); }

    private static DamageLedger again(DamageLedger ledger) {
        return DamageLedger.load(new Gson().fromJson(new Gson().toJson(ledger.save()), DamageLedger.Saved.class));
    }

    @Test void damageSurvivesARestartWithStateCauseReasonAndTime() {
        var ledger = new DamageLedger();
        var stairs = Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, net.minecraft.core.Direction.WEST);
        var site = site("blueprint:-20,64,30:0123456789abcdef");
        assertTrue(ledger.lose(site, CORNER.offset(3, 2, 1), stairs, DamageLedger.Cause.BLAST, 900));
        assertTrue(ledger.lose(site, CORNER.offset(39, 39, 39), planks, DamageLedger.Cause.AFTER, 901));
        ledger.keep(site, CORNER.offset(5, 5, 5), 1000);
        ledger.hold(CORNER.offset(3, 2, 1), "no stairs in store", 5000);
        var back = again(ledger).site(site.id);
        assertEquals(new DamageLedger.Loss(stairs, DamageLedger.Cause.BLAST), back.lost.get(CORNER.offset(3, 2, 1)));
        assertEquals(new DamageLedger.Loss(planks, DamageLedger.Cause.AFTER), back.lost.get(CORNER.offset(39, 39, 39)));
        assertEquals(new DamageLedger.Held("no stairs in store", 5000), back.held.get(CORNER.offset(3, 2, 1)));
        assertEquals(java.util.Set.of(CORNER.offset(5, 5, 5)), back.kept);
        assertEquals(900, back.since);
    }

    @Test void onlyTheBlockOrAPersonEndsAnEntry() {
        var ledger = new DamageLedger();
        var site = site("house:0,0,0:7x7x5");
        var a = CORNER.offset(1, 1, 1);
        var b = CORNER.offset(2, 1, 1);
        ledger.lose(site, a, planks, DamageLedger.Cause.BLAST, 1);
        ledger.lose(site, b, planks, DamageLedger.Cause.BLAST, 1);
        assertTrue(ledger.restored(a));
        assertNull(ledger.missing(a));
        ledger.keep(site, b, 1000);
        assertNull(ledger.missing(b));
        // What a person has changed is no damage later, not even after a restart.
        assertFalse(again(ledger).lose(site, b, planks, DamageLedger.Cause.SEEN, 2));
        ledger.unkeep(site.id, b);
        assertTrue(ledger.empty());
        assertTrue(ledger.lose(site, b, planks, DamageLedger.Cause.BLAST, 3));
    }

    @Test void aBuildingTakenApartByAPersonIsLeftAlone() {
        var ledger = new DamageLedger();
        var site = site("house:0,0,0:7x7x5");
        ledger.lose(site, CORNER.offset(9, 9, 9), planks, DamageLedger.Cause.BLAST, 1);
        for (int x = 0; x < 6; x++) ledger.keep(site, CORNER.offset(x, 0, 0), 10);
        assertTrue(ledger.site(site.id).released);
        assertNull(ledger.missing(CORNER.offset(9, 9, 9)));
        assertFalse(again(ledger).lose(site, CORNER.offset(9, 9, 9), planks, DamageLedger.Cause.BLAST, 2));
    }

    @Test void theRecordIsBounded() {
        var ledger = new DamageLedger();
        for (int i = 0; i < DamageLedger.CELLS + 10; i++)
            ledger.lose(site("house:1,1,1:a"), CORNER.offset(i % 40, i / 1600, i / 40 % 40), planks, DamageLedger.Cause.BLAST, 1);
        assertEquals(DamageLedger.CELLS, ledger.lost());
        var small = new DamageLedger();
        for (int i = 0; i < DamageLedger.SITES + 5; i++)
            small.lose(site("house:" + i + ",1,1:a"), CORNER.offset(i % 40, i / 40, 0), planks, DamageLedger.Cause.BLAST, 1);
        assertEquals(DamageLedger.SITES, small.sites().size());
        assertFalse(ledger.lose(site("house:2,1,1:a"), CORNER.west(), planks, DamageLedger.Cause.BLAST, 1));
    }

    @Test void aFileItDoesNotKnowIsRefusedAndARenamedBlockLeftOut() {
        assertThrows(IllegalArgumentException.class, () -> DamageLedger.load(null));
        assertThrows(IllegalArgumentException.class, () -> DamageLedger.load(new DamageLedger.Saved(2, List.of())));
        var ledger = new DamageLedger();
        ledger.lose(site("house:1,1,1:a"), CORNER, planks, DamageLedger.Cause.BLAST, 1);
        ledger.lose(site("house:1,1,1:a"), CORNER.east(), Blocks.STONE.defaultBlockState(), DamageLedger.Cause.BLAST, 1);
        var json = new Gson().toJson(ledger.save()).replace("minecraft:stone", "minecraft:no_such_block");
        var back = DamageLedger.load(new Gson().fromJson(json, DamageLedger.Saved.class));
        assertEquals(java.util.Set.of(CORNER), back.site("house:1,1,1:a").lost.keySet());
        var outside = json.replace("\"width\":40", "\"width\":1").replace("\"height\":40", "\"height\":1");
        assertThrows(RuntimeException.class, () -> DamageLedger.load(new Gson().fromJson(
                outside.replace("\"length\":40", "\"length\":1"), DamageLedger.Saved.class)));
    }

    @Test void aSmallSeenGapBesideAPersonsBlockIsTheirWindow() {
        var ledger = new DamageLedger();
        var site = site("house:1,1,1:a");
        ledger.keep(site, CORNER.offset(5, 1, 0), 1000);
        ledger.lose(site, CORNER.offset(6, 1, 0), planks, DamageLedger.Cause.SEEN, 1);
        DamageAudit.opening(ledger, site.id, CORNER.offset(6, 1, 0), 1000);
        assertTrue(ledger.kept(site.id, CORNER.offset(6, 1, 0)));
        // What an explosion took beside it is damage all the same, and so is a gap larger than a window.
        ledger.lose(site, CORNER.offset(4, 1, 0), planks, DamageLedger.Cause.BLAST, 1);
        DamageAudit.opening(ledger, site.id, CORNER.offset(4, 1, 0), 1000);
        assertNotNull(ledger.missing(CORNER.offset(4, 1, 0)));
        for (int x = 7; x < 7 + DamageAudit.OPENING + 1; x++) ledger.lose(site, CORNER.offset(x, 1, 0), planks, DamageLedger.Cause.SEEN, 1);
        DamageAudit.opening(ledger, site.id, CORNER.offset(7, 1, 0), 1000);
        assertNotNull(ledger.missing(CORNER.offset(7, 1, 0)));
    }
}
