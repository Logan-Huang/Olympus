package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GroveChoiceTest {
    private static final BlockPos HOME = new BlockPos(200, -51, 200);
    private static final Vec3 START = Vec3.atBottomCenterOf(HOME);
    private static final BlockPos LEAF = HOME.south(13).above(3);
    private static final Vec3 LANDING = START.add(0, 0, 7);
    private static final BlockPos EAST = HOME.east(14).south(6).above(2);

    @BeforeAll static void tags() { ClickBench.start(); }

    private static BlockState spruce() {
        return Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 4);
    }

    @Test void noSecondPreferenceAtTheFirstVantage() {
        var survey = new Survey().ofWood("spruce");
        var scout = Scout.timber(24, new Claims(null));
        var hint = survey.timberHint(LEAF, false, spruce());
        assertFalse(scout.tryCrown(hint, START, START, false));
        scout.supply();
        assertFalse(scout.tryCrown(null, START, START, false)); // filtered or cooling down
        assertTrue(scout.tryCrown(hint, START, START, true)); // ordinary first choice even with cargo
        assertFalse(scout.tryCrown(hint, START, START, false));
        assertFalse(scout.tryCrown(survey.timberHint(EAST, false, spruce()), START, START, false));
    }

    private static Survey.TimberHint crown(BlockPos pos) {
        return new Survey().ofWood("spruce").timberHint(pos, false, spruce());
    }

    private static Scout afterFirst(Navigator.Result result) {
        var scout = Scout.timber(24, new Claims(null));
        scout.supply();
        assertTrue(scout.tryCrown(crown(LEAF), START, START, false));
        scout.crownLanding(1, result);
        return scout;
    }

    @Test void aSeparateEastCrownWinsOneLookAfterTheSouthLanding() {
        var scout = afterFirst(Navigator.Result.ARRIVED);
        assertTrue(scout.tryCrown(crown(EAST), LANDING, START, false));
        assertFalse(scout.tryCrown(crown(HOME.west(14)), LANDING, START, false));
        scout.crownLanding(2, Navigator.Result.ARRIVED);
        assertFalse(scout.tryCrown(crown(HOME.west(14)), LANDING, START, false));
    }

    @Test void noRetryForAnotherTipOnTheSameCrownOrAfterAFailedLanding() {
        var scout = afterFirst(Navigator.Result.ARRIVED);
        assertFalse(scout.tryCrown(crown(LEAF.east(6).above(4)), LANDING, START, false));
        assertFalse(scout.tryCrown(crown(EAST), LANDING, START, false));
        for (var result : Navigator.Result.values()) if (result != Navigator.Result.ARRIVED)
            assertFalse(afterFirst(result).tryCrown(crown(EAST), LANDING, START, false));
    }

    @Test void aBirchLoadStillAllowsTheSecondSpruceLook() {
        var birch = new ItemStack(Items.BIRCH_LOG);
        var mixed = List.of(birch, new ItemStack(Items.OAK_LOG, 14));
        var scout = afterFirst(Navigator.Result.ARRIVED);
        assertTrue(scout.tryCrown(crown(EAST), LANDING, START,
                Scout.carryingTarget(spruce(), ItemStack.EMPTY, List.of(birch))));
        assertFalse(Scout.carryingTarget(spruce(), birch, mixed));
        assertFalse(Scout.carryingTarget(spruce(), ItemStack.EMPTY, List.of(new ItemStack(Items.SPRUCE_PLANKS))));
        assertFalse(scout.tryCrown(crown(HOME.west(14)), LANDING, START, false));
    }

    @Test void matchingCargoInEitherHandOrPackKeepsChartFallback() {
        var birch = new ItemStack(Items.BIRCH_LOG);
        var log = new ItemStack(Items.SPRUCE_LOG);
        assertFalse(afterFirst(Navigator.Result.ARRIVED).tryCrown(crown(EAST), LANDING, START,
                Scout.carryingTarget(spruce(), log, List.of(birch))));
        assertFalse(afterFirst(Navigator.Result.ARRIVED).tryCrown(crown(EAST), LANDING, START,
                Scout.carryingTarget(spruce(), birch, List.of(birch, log))));
        var darkOak = Blocks.DARK_OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 3);
        assertFalse(Scout.carryingTarget(darkOak, new ItemStack(Items.OAK_LOG), List.of(log)));
        assertTrue(Scout.carryingTarget(darkOak, ItemStack.EMPTY, List.of(new ItemStack(Items.DARK_OAK_LOG))));
    }

    @Test void noExtraPreferenceWithTargetLogsOrAfterARefusal() {
        var scout = afterFirst(Navigator.Result.ARRIVED);
        assertFalse(scout.tryCrown(crown(EAST), LANDING, START, true));
        scout = afterFirst(Navigator.Result.ARRIVED);
        scout.pickedUp(Items.SPRUCE_LOG);
        assertFalse(scout.tryCrown(crown(EAST), LANDING, START, false));
        scout = afterFirst(Navigator.Result.ARRIVED);
        scout.reject(EAST.east(2));
        assertFalse(scout.tryCrown(crown(EAST), LANDING, START, false));
    }

    @Test void aFilteredOrDistantSecondLookDropsStraightBackToChartDispatch() {
        var scout = afterFirst(Navigator.Result.ARRIVED);
        assertFalse(scout.tryCrown(null, LANDING, START, false));
        assertFalse(scout.tryCrown(crown(EAST), LANDING, START, false));
        assertFalse(afterFirst(Navigator.Result.ARRIVED).tryCrown(crown(HOME.east(21)), LANDING, START, false));
        assertFalse(afterFirst(Navigator.Result.ARRIVED).tryCrown(crown(HOME.east(15).south(19)), LANDING, START, false));
    }

    @Test void stalePlantedOrDetachedLeavesCannotDivertTheScout() {
        var survey = new Survey().ofWood("spruce");
        var birch = Blocks.BIRCH_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 2);
        assertNull(survey.timberHint(LEAF, false, birch));
        assertNull(survey.timberHint(LEAF, false, Blocks.AIR.defaultBlockState()));
        assertNull(survey.timberHint(LEAF, false, spruce().setValue(BlockStateProperties.PERSISTENT, true)));
        assertFalse(survey.timberHint(LEAF, false, spruce().setValue(BlockStateProperties.DISTANCE, 7)).namedCrown());
        assertFalse(new Survey().timberHint(LEAF, false, spruce()).namedCrown());
        assertTrue(new Survey().ofWood("birch").timberHint(LEAF, false, birch).namedCrown());
    }

    @Test void requireBothLocalViewAndOriginalLeashAndKeepTrunksSeparate() {
        var survey = new Survey().ofWood("spruce");
        var scout = Scout.timber(24, new Claims(null));
        scout.supply();
        var trunk = survey.timberHint(LEAF, true, Blocks.SPRUCE_LOG.defaultBlockState());
        assertNotNull(trunk);
        assertFalse(scout.tryCrown(trunk, START, START, false));
        assertNull(survey.timberHint(LEAF, true, Blocks.BIRCH_LOG.defaultBlockState()));
        var farther = survey.timberHint(HOME.south(25).above(3), false, spruce());
        assertFalse(scout.tryCrown(farther, START.add(0, 0, 12), START, false));
        var hint = survey.timberHint(LEAF, false, spruce());
        assertFalse(scout.tryCrown(hint, START.add(0, 0, -9), START, false));
        assertTrue(scout.tryCrown(hint, START, START, false));
    }
}
