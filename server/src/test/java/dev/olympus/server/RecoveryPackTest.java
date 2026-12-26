package dev.olympus.server;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RecoveryPackTest {
    @BeforeAll static void start() { ClickBench.start(); }

    private static List<ItemStack> full() {
        var pack = new ArrayList<ItemStack>();
        for (int i = 0; i < 36; i++) pack.add(new ItemStack(Items.DIORITE, 64));
        pack.set(1, new ItemStack(Items.COBBLED_DEEPSLATE, 25));
        pack.set(4, new ItemStack(Items.BIRCH_LOG, 5));
        pack.set(5, new ItemStack(Items.DIAMOND_AXE));
        pack.set(13, new ItemStack(Items.COBBLED_DEEPSLATE, 55));
        pack.set(16, new ItemStack(Items.STICK));
        pack.set(17, new ItemStack(Items.BIRCH_PLANKS, 4));
        pack.set(33, new ItemStack(Items.CRAFTING_TABLE));
        return pack;
    }

    private static PackRoom.Handles plan(List<ItemStack> pack) {
        return PackRoom.handles(pack.stream().map(MenuActions::read).toList());
    }

    @Test void fourBoardsIntoTheExistingStickStackLeaveAllOtherSlotsAlone() {
        var pack = full();
        var handles = plan(pack);
        assertEquals("birch", handles.family());
        assertEquals(new PackRoom("sticks", 2, "stick", 8), handles.plan());
        assertEquals(4, pack.get(17).getCount());
        pack.set(17, ItemStack.EMPTY);
        pack.get(16).grow(8);
        assertEquals(pack.stream().map(MenuActions::read).toList(), handles.after());
        assertNull(plan(pack));
    }

    @Test void preserveUnfinishedTimberCoursesEvenAwayFromTheSite() {
        assertFalse(RecoveryPack.reserved("birch", Map.of("spruce_log", 102, "spruce_stairs", 52,
                "mangrove_slab", 2, "torch", 1, "lantern", 3)));
        for (var item : List.of("birch_planks", "birch_log", "stripped_birch_wood", "birch_fence",
                "birch_slab", "crafting_table", "chest", "white_bed", "lectern", "campfire"))
            assertTrue(RecoveryPack.reserved("birch", Map.of(item, 1)), item);
        var large = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < 129; i++) large.put("block_" + i, 1);
        assertTrue(RecoveryPack.reserved("birch", large));
    }

    @Test void noSpecialInputsOrMissingReserveAndNeverMixTwoBoardStacks() {
        for (var slot : List.of(4, 16, 17, 33)) {
            var pack = full();
            pack.get(slot).set(DataComponents.CUSTOM_NAME, Component.literal("Kit"));
            assertNull(plan(pack));
        }
        var pack = full();
        pack.get(4).setCount(2);
        assertNull(plan(pack));
        pack.set(4, new ItemStack(Items.SPRUCE_LOG, 6));
        assertNull(plan(pack));
        pack = full();
        pack.set(0, new ItemStack(Items.SPRUCE_PLANKS, 2));
        assertNull(plan(pack));
        pack = full();
        pack.set(0, new ItemStack(Items.STICK));
        assertNull(plan(pack));
        pack = full();
        pack.get(17).setCount(3);
        assertNull(plan(pack));
        pack.get(17).setCount(2);
        assertEquals(new PackRoom("sticks", 1, "stick", 4), plan(pack).plan());
        pack.get(16).setCount(57);
        assertNull(plan(pack));
    }

    @Test void aPickupOrRenamedToolInvalidatesTheNextClick() {
        var pack = full();
        var expected = pack.stream().map(ItemStack::copy).toList();
        assertTrue(RecoveryPack.unchanged(expected, pack));
        pack.get(17).grow(1);
        assertFalse(RecoveryPack.unchanged(expected, pack));
        pack.get(17).shrink(1);
        pack.get(5).set(DataComponents.CUSTOM_NAME, Component.literal("Loan"));
        assertFalse(RecoveryPack.unchanged(expected, pack));
    }

    private static List<ItemStack> archer() {
        var pack = new ArrayList<ItemStack>();
        for (String line : """
                diamond_sword=1 diamond_pickaxe=1 stone_shovel=1 jungle_log=14 egg=4 stone=4
                cobbled_deepslate_stairs=39 gunpowder=5 leather=3 diamond_axe=1 dandelion=1 oak_log=14
                phantom_membrane=16 stone_sword=1 flint=17 iron_boots=1 smooth_basalt=4 raw_gold=9
                string=8 crafting_table=5 redstone=64 cobblestone=64 feather=2 coal=18 furnace=3 arrow=14
                dirt=29 oak_planks=1 grass_block=1 wooden_sword=1 wooden_axe=1 raw_iron=1 stick=24
                oak_sapling=24 bone=17 cobbled_deepslate=28""".split("\\s+")) {
            var parts = line.split("=");
            var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(parts[0]));
            pack.add(new ItemStack(item, Integer.parseInt(parts[1])));
        }
        return pack;
    }

    private static RecoveryPack.Arrows arrows(List<ItemStack> pack) {
        return RecoveryPack.Arrows.quote(pack.stream().map(MenuActions::read).toList());
    }

    private static RationBench.Kit kit(List<ItemStack> pack) {
        return RationBench.Kit.quote(pack.stream().map(MenuActions::read).toList());
    }

    @Test void portableUseRequiresOnePlainStackBeyondPersonalAndSiteNeeds() {
        var pack = archer();
        var kit = kit(pack);
        assertFalse(kit.reserved(Map.of("crafting_table", 4)));
        assertTrue(kit.reserved(Map.of("crafting_table", 5)));
        pack.get(19).setCount(1);
        assertNull(kit(pack));
        pack.get(19).setCount(2);
        assertNotNull(kit(pack));
        pack.set(1, new ItemStack(Items.CRAFTING_TABLE));
        assertNull(kit(pack));
        pack.set(1, ItemStack.EMPTY);
        assertNull(kit(pack));
        pack.set(1, new ItemStack(Items.DIAMOND_PICKAXE));
        pack.get(19).set(DataComponents.CUSTOM_NAME, Component.literal("Crew table"));
        assertNull(kit(pack));
    }

    @Test void selectingATableCannotDisplaceAnArrowInputOrItsOutputStack() {
        var pack = archer();
        int hand = 0;
        for (int slot : List.of(22, 25, 14, 32)) java.util.Collections.swap(pack, hand++, slot);
        var kit = kit(pack);
        assertEquals(4, kit.hand());
        var placed = kit.placed(pack);
        assertEquals(arrows(pack), arrows(placed));
        assertTrue(ItemStack.matches(pack.get(4), placed.get(19)));
        assertEquals(4, placed.get(4).getCount());
        assertEquals(5, pack.get(19).getCount());
        java.util.Collections.swap(pack, 19, 6);
        assertEquals(6, kit(pack).hand());
        assertEquals(4, kit(pack).placed(pack).get(6).getCount());
    }

    @Test void aCutAndAClaimedPickupWithoutMatchingStockCannotPayForTheVacancy() {
        for (int axe : List.of(2, 9)) {
            var pack = archer();
            java.util.Collections.swap(pack, 9, axe);
            // ClickBench strips the registry defaults. Supply an explicit tool durability for this receipt.
            pack.get(axe).set(DataComponents.MAX_DAMAGE, 1561);
            pack.get(axe).set(DataComponents.DAMAGE, 8);
            var kit = kit(pack);
            var bill = arrows(pack);
            pack.add(new ItemStack(Items.SHIELD));
            var paid = bill.after(bill.after(kit.placed(pack), 0), 1);
            var receipt = kit.equip(paid, axe);
            var actual = new ArrayList<>(paid.stream().map(ItemStack::copy).toList());
            if (axe == 9) java.util.Collections.swap(actual, 9, 0);
            assertTrue(RecoveryPack.unchanged(receipt.cutting(), actual));
            assertEquals(Skill.Outcome.FAILED, receipt.pickup(0, actual));
            actual.get(axe == 9 ? 0 : 2).setDamageValue(9);
            assertEquals(Skill.Outcome.RUNNING, receipt.pickup(0, actual));
            assertEquals(Skill.Outcome.FAILED, receipt.pickup(1, actual));
            actual.get(axe == 9 ? 9 : 0).grow(1);
            assertEquals(Skill.Outcome.FAILED, receipt.pickup(0, actual));
            assertEquals(Skill.Outcome.FAILED, receipt.pickup(2, actual));
            assertEquals(Skill.Outcome.SUCCESS, receipt.pickup(1, actual));
            assertEquals(8, pack.get(axe).getDamageValue());
            assertTrue(actual.get(22).isEmpty());
            assertEquals(22, actual.get(25).getCount());
            actual.get(6).shrink(1);
            assertEquals(Skill.Outcome.FAILED, receipt.pickup(1, actual));
        }
    }

    @Test void twoTableRecipesMustPayBothBatchesAndFreeExactlyTheFeatherSlot() {
        var pack = archer();
        assertNull(plan(pack));
        assertTrue(Craft.needsTable("arrow"));
        var quote = arrows(pack);
        assertEquals(2, quote.runs().size());
        pack.add(new ItemStack(Items.SHIELD));
        var first = quote.after(pack, 0);
        assertTrue(first.stream().noneMatch(ItemStack::isEmpty));
        assertEquals(18, first.get(25).getCount());
        var last = quote.after(first, 1);
        assertFalse(RecoveryPack.unchanged(last, first));
        assertEquals(2, pack.get(22).getCount());
        pack.get(14).shrink(2);
        pack.set(22, ItemStack.EMPTY);
        pack.get(25).grow(8);
        pack.get(32).shrink(2);
        assertTrue(RecoveryPack.unchanged(last, pack));
        pack.set(22, new ItemStack(Items.BREAD));
        assertFalse(RecoveryPack.unchanged(last, pack));
    }

    @Test void preserveWholeSiteStickBillsEvenWhenAnotherCourseBecomesDue() {
        var quote = arrows(archer());
        var due = Map.ofEntries(Map.entry("mangrove_slab", 2), Map.entry("white_wool_stairs", 2),
                Map.entry("spruce_stairs", 52), Map.entry("dirt", 1), Map.entry("spruce_planks", 1),
                Map.entry("flowering_azalea", 1), Map.entry("cobblestone_slab", 4), Map.entry("glass_pane", 4),
                Map.entry("spruce_door", 1), Map.entry("cobbled_deepslate_stairs", 19), Map.entry("spruce_fence", 17),
                Map.entry("lantern", 3), Map.entry("spruce_log", 102), Map.entry("spruce_trapdoor", 14),
                Map.entry("spruce_slab", 3), Map.entry("bricks", 2), Map.entry("brick_wall", 1),
                Map.entry("wheat_seeds", 1), Map.entry("torch", 1), Map.entry("mossy_cobblestone", 33));
        assertFalse(quote.reserved(due));
        var changed = new java.util.HashMap<>(due);
        changed.put("oak_fence_gate", 1); // 12 fence + 4 gate + 1 torch + 1 lantern batch
        assertFalse(quote.reserved(changed));
        changed.put("torch", 5);
        assertTrue(quote.reserved(changed));
        changed.put("torch", 1);
        changed.put("lantern", 5);
        assertTrue(quote.reserved(changed));
        assertTrue(quote.reserved(Map.of("ladder", 7)));
        assertTrue(quote.reserved(Map.of("spruce_fence", 28)));
        assertTrue(quote.reserved(Map.of("torch", Integer.MAX_VALUE)));
        for (String id : List.of("feather", "stick", "flint", "arrow", "flint_and_steel", "fletching_table",
                "repeater", "unknown")) assertTrue(quote.reserved(Map.of(id, 1)), id);
    }

    @Test void onlyOneOrTwoFeathersWithGuaranteedOutputSpaceAndSpareKit() {
        var pack = archer();
        pack.get(25).setCount(57);
        assertNull(arrows(pack));
        pack.get(25).setCount(56);
        assertNotNull(arrows(pack));
        pack.get(22).setCount(3);
        assertNull(arrows(pack));
        pack.get(22).setCount(1);
        pack.get(25).setCount(60);
        pack.get(14).setCount(2);
        pack.get(32).setCount(5);
        java.util.Collections.rotate(pack, 11);
        var quote = arrows(pack);
        assertEquals(1, quote.runs().size());
        assertTrue(quote.reserved(Map.of("torch", 1)));
        assertEquals(64, quote.after(pack, 0).get(quote.destination()).getCount());
        java.util.Collections.rotate(pack, -11);
        pack.get(32).setCount(4);
        assertNull(arrows(pack));
        pack.get(32).setCount(5);
        pack.get(14).setCount(1);
        assertNull(arrows(pack));
    }

    @Test void declineSpecialOrSplitStacksAndCancelOnChangedCargoOrEquipment() {
        for (int slot : List.of(14, 22, 25, 32)) {
            var pack = archer();
            pack.set(0, pack.get(slot).copy());
            assertNull(arrows(pack));
            pack.set(0, ItemStack.EMPTY);
            assertNull(arrows(pack));
            pack.set(0, new ItemStack(Items.DIAMOND_SWORD));
            pack.get(slot).set(DataComponents.CUSTOM_NAME, Component.literal("Loan"));
            assertNull(arrows(pack));
        }
        var pack = archer();
        var quote = arrows(pack);
        pack.add(new ItemStack(Items.SHIELD));
        var first = quote.after(pack, 0);
        var current = first.stream().map(ItemStack::copy).toList();
        current.get(6).shrink(1);
        assertFalse(RecoveryPack.unchanged(first, current));
        current.get(6).grow(1);
        current.getLast().set(DataComponents.CUSTOM_NAME, Component.literal("Guard"));
        assertFalse(RecoveryPack.unchanged(first, current));
    }
}
