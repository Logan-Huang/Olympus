package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Rebuild the next loadout step from actual loose supplies and worn gear, after every action. */
final class FieldKit {
    private static final List<String> STEPS = List.of("Prepare a workbench and furnace", "Smelt ore",
            "Craft at a table", "Equip and verify");
    enum Part {
        CHEST(EquipmentSlot.CHEST, "chestplate", 8), LEGS(EquipmentSlot.LEGS, "leggings", 7),
        HEAD(EquipmentSlot.HEAD, "helmet", 5), FEET(EquipmentSlot.FEET, "boots", 4);
        final EquipmentSlot slot;
        final String suffix;
        final int cost;
        Part(EquipmentSlot slot, String suffix, int cost) {
            this.slot = slot;
            this.suffix = suffix;
            this.cost = cost;
        }
    }

    record Order(String recipe, String heat, int ore, int sticks) {}

    private FieldKit() {}

    static Order armor(Set<Part> open, String tier, int stock, int raw, int reserve) {
        int budget = stock + raw - reserve;
        for (var part : Part.values()) {
            if (!open.contains(part) || part.cost > budget) continue;
            int ore = Math.max(0, part.cost - stock);
            return new Order(tier + "_" + part.suffix, ore == 0 ? "" : tier + "_ingot", ore, 0);
        }
        return null;
    }

    private static int count(List<CraftPlan.Stack> stock, String item) {
        int n = 0;
        for (var s : stock) if (s.id().equals(item)) n += s.count();
        return n;
    }

    static boolean advancedPick(EntityPlayerMPFake p) {
        return FieldTools.level(p, "pickaxe") >= FieldTools.tier("iron_pickaxe");
    }

    static MiningReserve reserve(EntityPlayerMPFake p, MineTrail trail) {
        int cuts = 0, gemCuts = 0, stoneCuts = 0, timber = 0, sticks = 0;
        boolean bench = false;
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) continue;
            if (stack.is(ItemTags.PICKAXES) && stack.isDamageableItem()
                    && stack.isCorrectToolForDrops(Blocks.STONE.defaultBlockState())) {
                int left = Math.max(0, stack.getMaxDamage() - stack.getDamageValue());
                cuts += left;
                if (stack.isCorrectToolForDrops(Blocks.DIAMOND_ORE.defaultBlockState())) gemCuts += left;
                if (stack.is(Items.STONE_PICKAXE)) stoneCuts += left;
            } else if (stack.is(ItemTags.LOGS)) timber += 4 * stack.getCount();
            else if (stack.is(ItemTags.PLANKS)) timber += stack.getCount();
            else if (stack.is(Items.STICK)) sticks += stack.getCount();
            else if (stack.is(Items.CRAFTING_TABLE)) bench = true;
        }
        return new MiningReserve(trail.returnCuts(p.getBlockY()), cuts, gemCuts, stoneCuts, timber, sticks, bench);
    }

    /** Uses of a diamond pickaxe kept for obsidian: a portal's ten, a retry or two and the way out. */
    static final int PICK_RESERVE = 400;

    static int usesLeft(ItemStack stack) { return stack.getMaxDamage() - stack.getDamageValue(); }

    /** The best diamond pickaxe carried still has this many uses. */
    static boolean diamondPick(EntityPlayerMPFake p, int uses) {
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(ItemTags.PICKAXES) && stack.isCorrectToolForDrops(net.minecraft.world.level.block.Blocks.OBSIDIAN.defaultBlockState())
                    && usesLeft(stack) >= uses) return true;
        }
        return false;
    }

    static boolean diamondPick(EntityPlayerMPFake p) {
        return FieldTools.level(p, "pickaxe") >= FieldTools.tier("diamond_pickaxe");
    }

    private static Order request(EntityPlayerMPFake p, List<CraftPlan.Stack> stock, int planks, boolean combat,
                                 boolean underway) {
        var vacant = EnumSet.noneOf(Part.class);
        var upgrade = EnumSet.noneOf(Part.class);
        for (var part : Part.values()) {
            var worn = p.getItemBySlot(part.slot);
            if (worn.isEmpty()) vacant.add(part);
            if (worn.isEmpty() || Equipment.replaceable(worn)) upgrade.add(part);
        }
        int gems = count(stock, "diamond");
        if (gems >= 3 && !diamondPick(p)) return new Order("diamond_pickaxe", "", 0, 2);
        int iron = count(stock, "iron_ingot"), available = iron + count(stock, "raw_iron");
        if (available >= 3 && !advancedPick(p))
            return new Order("iron_pickaxe", "iron_ingot", Math.max(0, 3 - iron), 2);
        if (gems >= 3 && !FieldTools.redundant(p, "diamond_axe"))
            return new Order("diamond_axe", "", 0, 2);
        if (available >= 3 && !FieldTools.redundant(p, "iron_axe") && advancedPick(p))
            return new Order("iron_axe", "iron_ingot", Math.max(0, 3 - iron), 2);
        if (gems >= 4) {
            var order = armor(upgrade, "diamond", gems, 0, 0);
            if (order != null) return order;
        }
        if (gems >= 2 && diamondPick(p) && combat && count(stock, "diamond_sword") == 0
                && p.getInventory().countItem(Items.DIAMOND_SWORD) == 0) return new Order("diamond_sword", "", 0, 1);

        // Keep three iron for the pick required to mine diamonds. Use copper rather than sacrifice the pick.
        int reserve = advancedPick(p) ? 0 : 3;
        int ingots = count(stock, "iron_ingot"), raw = count(stock, "raw_iron");
        var order = armor(vacant, "iron", ingots, raw, reserve);
        if (order != null) return order;
        // Smelting a copper suit costs a furnace stop of over a minute per piece. Like a speedrunner, reach
        // the iron pick first and never stop a mining trip for it; until then the furnace is for iron only.
        order = advancedPick(p) && !underway
                ? armor(vacant, "copper", count(stock, "copper_ingot"), count(stock, "raw_copper"), 0) : null;
        if (order != null) return order;
        order = armor(vacant, "leather", count(stock, "leather"), 0, 0);
        if (order != null) return order;
        // One shield per worker: a worn or still-packed shield, damaged or not, is enough.
        if (combat && p.getOffhandItem().isEmpty() && p.getInventory().countItem(Items.SHIELD) == 0
                && ingots + raw > reserve && planks >= 8)
            return new Order("shield", "iron_ingot", ingots == 0 ? 1 : 0, 0);
        return null;
    }

    static Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Direction side,
                                      MineTrail trail, boolean combat, int failures) {
        if (failures >= 2) return null;
        if (Equipment.ready(p)) return step("Wear protective gear", 3, new Equipment());
        Skill upgrade = Equipment.upgrade(p);
        if (upgrade != null) return step("Upgrade worn armor", 3, upgrade);
        if (trail.returning()) return null;
        if (p.getInventory().getFreeSlot() < 0) return null;
        var stock = MenuActions.inventory(p);
        int boards = 0;
        for (var s : stock) if (s.id().endsWith("_planks") && !s.id().contains(":")) boards += s.count();
        var order = request(p, stock, boards, combat, trail.active());
        if (order == null) return null;

        String label = "Make " + order.recipe().replace('_', ' ');
        boolean table = count(stock, "crafting_table") > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        boolean sticks = order.sticks() > count(stock, "stick");
        int needed = (table ? 0 : 4) + (sticks ? 2 : 0) + (order.recipe().equals("shield") ? 6 : 0);
        if (order.ore() > 0 && count(stock, "coal") + count(stock, "charcoal") == 0)
            needed += Math.ceilDiv(2 * order.ore(), 3);
        if (trail.active() && Civilization.miner(agent)) {
            var reserve = reserve(p, trail);
            // The furnace may choose planks even with coal in the pack. Budget its worst
            // debit and keep the last table and handles for a replacement pick.
            int spend = (order.recipe().equals("shield") ? 6 : 0) + Math.ceilDiv(2 * order.ore(), 3);
            if (reserve.stopCutting() || !reserve.canSpend(spend, order.sticks())) return null;
        }
        if (needed > boards) {
            int batches = Math.ceilDiv(needed - boards, 4);
            if (CraftPlan.prepare("planks", batches, 2, stock).isEmpty()) {
                // Do not leave a completed diamond trip idle for want of handles or a workbench.
                if (!order.recipe().startsWith("diamond_")) return null;
                var ascent = trail.retrace(tasks, p, false, true);
                if (ascent != null) return ascent;
                return step(label, 0, tasks.forage(agent, p, batches, failures));
            }
            return step(label, 0, tasks.craft("planks", batches));
        }
        if (order.ore() > 0) {
            var furnace = Workshop.visible(p, Blocks.FURNACE);
            if (furnace == null) {
                if (count(stock, "furnace") > 0) return step(label, 0, Workshop.furnace(tasks, p, side, trail));
                if (CraftPlan.prepare("furnace", 1, 3, stock).isEmpty()) return null;
                return step(label, 0, Workshop.craft(tasks, p, side, "furnace", 1, trail));
            }
            if (p.level().getBlockState(furnace).getValue(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT))
                return null;
            return step(label, 1, tasks.smelt(order.heat(), order.ore(), furnace));
        }
        if (sticks) return step(label, 0, tasks.craft("sticks", 1));
        return step(label, 2, Workshop.craft(tasks, p, side, order.recipe(), 1, trail));
    }

    private static Civilization.Decision step(String label, int step, Skill skill) {
        return new Civilization.Decision(new Civilization.Goal(label, STEPS, step, STEPS.get(step), ""), skill);
    }
}
