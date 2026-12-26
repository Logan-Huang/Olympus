package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class KitchenTimberTest {
    private static final BlockPos FEET = new BlockPos(0, 64, 0);
    private static final BlockPos AISLE = FEET.east(58);
    private static ServerPlayer cook;
    private final Claims claims = new Claims(null);

    @BeforeAll static void bodyForLeases() throws ReflectiveOperationException {
        // Use the existing serverless player, with a dimension for the real GlobalPos claim keys.
        var bench = new ClickBench();
        var body = ClickBench.class.getDeclaredField("body");
        body.setAccessible(true);
        cook = (ServerPlayer) body.get(bench);
        var dimension = Level.class.getDeclaredField("dimension");
        dimension.setAccessible(true);
        dimension.set(cook.level(), Level.OVERWORLD);
    }

    private void seen(String id, BlockPos at) {
        claims.vision.forage.remember(id, at.getX(), at.getY(), at.getZ(), 100);
    }

    @Test void ordinaryDropsNeedNoRepackingOrPayment() {
        var bag = new SimpleContainer(41);
        assertTrue(KitchenTimber.incidental(bag));
        bag.setItem(0, new ItemStack(Items.BONE));
        assertTrue(KitchenTimber.incidental(bag));
        bag.setItem(1, new ItemStack(Items.FEATHER));
        bag.setItem(2, new ItemStack(Items.PHANTOM_MEMBRANE));
        bag.setItem(3, new ItemStack(Items.GUNPOWDER));
        bag.getItem(0).setCount(7);
        assertTrue(KitchenTimber.incidental(bag));
        assertEquals(7, bag.getItem(0).getCount());
        bag.getItem(0).set(DataComponents.CUSTOM_NAME, Component.literal("Keep"));
        assertFalse(KitchenTimber.incidental(bag));
    }

    @Test void carryingWorkStockFoodGearOrAnOffhandItemStillDisqualifiesTheFallback() {
        var bag = new SimpleContainer(41);
        bag.setItem(0, new ItemStack(Items.BONE));
        for (var item : List.of(Items.OAK_LOG, Items.SPRUCE_PLANKS, Items.CRAFTING_TABLE, Items.STICK,
                Items.WHEAT, Items.WHEAT_SEEDS, Items.BREAD, Items.BONE_MEAL, Items.COAL, Items.CHICKEN,
                Items.ROTTEN_FLESH, Items.DIRT, Items.IRON_AXE, Items.SHIELD, Items.SPRUCE_SAPLING)) {
            bag.setItem(35, new ItemStack(item));
            assertFalse(KitchenTimber.incidental(bag), item.toString());
        }
        bag.setItem(35, ItemStack.EMPTY);
        bag.setItem(36, new ItemStack(Items.IRON_BOOTS));
        assertFalse(KitchenTimber.incidental(bag));
        bag.setItem(36, ItemStack.EMPTY);
        bag.setItem(40, new ItemStack(Items.FEATHER));
        assertFalse(KitchenTimber.incidental(bag));
    }

    @Test void logAndFullHarvestMustFitWithoutCountingEmptyEquipmentSlots() {
        var bag = new SimpleContainer(41);
        for (int i = 0; i < 31; i++) bag.setItem(i, new ItemStack(Items.BONE));
        assertTrue(KitchenTimber.incidental(bag));
        bag.setItem(31, new ItemStack(Items.BONE));
        assertFalse(KitchenTimber.incidental(bag));
        assertFalse(KitchenTimber.incidental(new SimpleContainer(9)));
    }

    @Test void directAndIndirectProjectInputsStayWithTheCrew() {
        var cargo = Set.of("feather", "bone");
        var recipes = VanillaBook.RECIPES;
        assertTrue(KitchenTimber.spareCargo(cargo, Map.of("spruce_log", 9), recipes));
        assertFalse(KitchenTimber.spareCargo(cargo, Map.of("feather", 1), recipes));
        assertFalse(KitchenTimber.spareCargo(cargo, Map.of("bone_block", 1), recipes));
        assertFalse(KitchenTimber.spareCargo(Set.of("gunpowder"), Map.of("tnt", 1), recipes));
        // The pinned book also allows dyeing stairs. A possible white dye input remains protected.
        var stairs = Map.of("white_wool_stairs", 2);
        assertFalse(KitchenTimber.spareCargo(Set.of("bone"), stairs, recipes));
        assertTrue(KitchenTimber.spareCargo(Set.of("phantom_membrane"), stairs, recipes));
    }

    private Gather offer(BlockPos witnessed) {
        var site = new CrewBalance.Site(9, 12, Map.of("spruce_log", 1), Map.of("spruce_log", 9, "mangrove_slab", 2),
                Map.of("spruce_log", 1), Map.of(), false);
        var reserve = AgentManager.kitchenReserve(List.of(site));
        return KitchenTimber.find(claims, cook, FEET, AISLE, 110, (at, log) -> witnessed == null || at.equals(witnessed),
                (log, boards) -> !reserve.contains(log) && !reserve.contains(boards));
    }

    @Test void refusesOnlyProjectTimberAndCanLookPastItForAnUnreservedFamily() {
        seen("spruce_log", FEET.north(4));
        seen("mangrove_log", FEET.south(5));
        assertNull(offer(null));
        seen("birch_log", FEET.east(6));
        var gather = offer(null);
        assertNotNull(gather);
        assertTrue(gather.local());
        assertEquals(0, gather.collected());
        assertTrue(claims.availableStation(cook, AISLE));
    }

    @Test void hintsHiddenWoodAndRemoteLogsNeverDispatch() {
        seen("oak_leaves", FEET.north(4));
        seen("mangrove_roots", FEET.south(6));
        seen("bamboo_block", FEET.west(4));
        seen("crimson_stem", FEET.east(4));
        seen("jungle_log", FEET.east(17));
        seen("cherry_log", FEET.north(16).above());
        assertNull(offer(null));
        seen("birch_log", FEET.east(8));
        assertNull(offer(FEET.west(8)));
        assertNotNull(offer(FEET.east(8)));
    }

    @Test void movementToTheWitnessedTreeMustStillLeaveAPortableFieldShift() {
        var yard = FEET.west(12);
        assertTrue(KitchenTimber.portable(FEET.north(6), yard, AISLE, 9));
        assertFalse(KitchenTimber.portable(FEET.north(6), FEET.south(60), AISLE, 9));
        assertFalse(KitchenTimber.portable(FEET.west(6), yard, FEET.east(110), 9));
        assertFalse(KitchenTimber.portable(FEET.above(3), yard, FEET.below(38), 9));
        assertFalse(KitchenTimber.portable(FEET.north(6), yard, FEET.north(9), 9));
    }

    @Test void aBusyAisleOrLeasedColumnStopsPreparationUntilItsActualOwnerReleases() {
        var log = FEET.north(6);
        seen("oak_log", log);
        var other = Gather.localTree(claims, FEET, "oak");
        var rival = Gather.localTree(claims, FEET, "oak");
        assertTrue(claims.acquire(cook, AISLE, other));
        assertFalse(claims.acquire(cook, AISLE, rival));
        assertNull(offer(log));
        claims.release(rival);
        assertNull(offer(log));
        claims.release(other);
        assertTrue(claims.acquire(cook, log.above(), other));
        assertTrue(claims.availableStation(cook, log));
        assertNull(offer(log));
        claims.release(other);
        assertNotNull(offer(log));
        assertTrue(claims.availableStation(cook, AISLE));
    }
}
