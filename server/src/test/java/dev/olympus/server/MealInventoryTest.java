package dev.olympus.server;

import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.food.Foods;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class MealInventoryTest {
    @BeforeAll static void registries() {
        ClickBench.start();
        // The placement bench binds empty component maps. Supply the actual food
        // properties for these stacks, then restore the shared bench after the tests.
        food(Items.BREAD, Foods.BREAD);
        food(Items.DRIED_KELP, Foods.DRIED_KELP);
        food(Items.COOKED_BEEF, Foods.COOKED_BEEF);
        food(Items.COOKED_PORKCHOP, Foods.COOKED_PORKCHOP);
    }

    @SuppressWarnings("deprecation")
    private static void food(Item item, FoodProperties properties) {
        item.builtInRegistryHolder().bindComponents(DataComponentMap.builder().set(DataComponents.FOOD, properties).build());
    }

    @AfterAll @SuppressWarnings("deprecation")
    static void restore() {
        for (var item : List.of(Items.BREAD, Items.DRIED_KELP, Items.COOKED_BEEF, Items.COOKED_PORKCHOP))
            item.builtInRegistryHolder().bindComponents(DataComponentMap.EMPTY);
    }

    @Test void ordinaryWheatMakesOnlyWholeLoavesAndTheBatchStaysSmall() {
        var wheat = new ItemStack(Items.WHEAT, 3);
        var second = new ItemStack(Items.WHEAT, 2);
        var reserved = new ItemStack(Items.WHEAT, 12);
        reserved.set(DataComponents.CUSTOM_NAME, Component.literal("Reserve"));
        var pack = List.of(wheat, second, reserved, new ItemStack(Items.WHEAT_SEEDS, 30));
        assertEquals(1, MealRequests.loaves(pack, 2));
        second.grow(1);
        assertEquals(2, MealRequests.loaves(pack, 2));
        assertEquals(1, MealRequests.loaves(pack, 1));
        second.grow(3);
        assertEquals(2, MealRequests.loaves(pack, 20));
        assertEquals(0, MealRequests.loaves(pack, 0));
        assertEquals(3, wheat.getCount());
        assertEquals(12, reserved.getCount());
    }

    @Test void offerOneFillingReadyPortionThatFitsAndKeepEmergencyFoodSeparate() {
        var named = new ItemStack(Items.COOKED_PORKCHOP);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Reserved"));
        var pack = List.of(named, new ItemStack(Items.ROTTEN_FLESH), new ItemStack(Items.BEEF),
                new ItemStack(Items.DRIED_KELP), new ItemStack(Items.BREAD, 2), new ItemStack(Items.COOKED_BEEF, 3));
        assertEquals(5, MealRun.ration(pack, true, true, portion -> portion.getCount() == 1));
        assertEquals(4, MealRun.ration(pack, true, false, portion -> !portion.is(Items.COOKED_BEEF)));
        assertEquals(2, MealRun.ration(pack.subList(0, 3), true, false, portion -> true));
        assertEquals(-1, MealRun.ration(pack.subList(0, 2), true, false, portion -> true));
        assertEquals(1, MealRun.ration(pack, false, true, portion -> true));
        assertEquals(-1, MealRun.ration(pack, true, true, portion -> false));
        assertEquals(3, pack.get(5).getCount());
    }

    @Test void aFullPackCanHoldPartialStoneWithoutDiscardingAnyCargo() {
        var pack = new ArrayList<ItemStack>();
        for (int i = 0; i < 36; i++) pack.add(new ItemStack(Items.DIORITE, 64));
        pack.set(0, new ItemStack(Items.SPRUCE_LOG, 6));
        pack.set(1, new ItemStack(Items.SPRUCE_PLANKS, 4));
        pack.set(2, new ItemStack(Items.DIAMOND_PICKAXE));
        pack.set(3, new ItemStack(Items.COBBLED_DEEPSLATE, 25));
        pack.set(4, new ItemStack(Items.COBBLED_DEEPSLATE, 55));
        var plain = pack.stream().map(MenuActions::read).toList();
        assertEquals(-1, MealPolicy.surplus(plain));
        assertEquals(new CraftPlan.Stack("cobbled_deepslate", 25), RationSpace.carry(plain));
        pack.get(3).set(DataComponents.CUSTOM_NAME, Component.literal("Kit"));
        assertEquals(new CraftPlan.Stack("cobbled_deepslate", 55),
                RationSpace.carry(pack.stream().map(MenuActions::read).toList()));
        pack.get(4).set(DataComponents.CUSTOM_NAME, Component.literal("Kit"));
        assertEquals(CraftPlan.Stack.EMPTY, RationSpace.carry(pack.stream().map(MenuActions::read).toList()));
        pack.set(4, new ItemStack(Items.DIRT, 7));
        pack.set(5, ItemStack.EMPTY);
        assertEquals(CraftPlan.Stack.EMPTY, RationSpace.carry(pack.stream().map(MenuActions::read).toList()));
    }
}
