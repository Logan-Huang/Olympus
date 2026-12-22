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
import dev.olympus.server.ArmorPlan.Order;
import dev.olympus.server.ArmorPlan.Part;

/** Rebuild the next loadout step from actual loose supplies and worn gear, after every action. */
final class FieldKit {
    private static final List<String> STEPS = List.of("Prepare a workbench and furnace", "Smelt ore",
            "Craft at a table", "Equip and verify");
    private FieldKit() {}

    private static int count(List<CraftPlan.Stack> stock, String item) {
        int n = 0;
        for (var s : stock) if (s.id().equals(item)) n += s.count();
        return n;
    }

    static boolean advancedPick(EntityPlayerMPFake p) {
        // Crafting, mineral requests and the armory must agree when a
        // pick has only enough durability for a few emergency cuts.
        return FieldTools.redundant(p, "iron_pickaxe");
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
        int kits = 0;
        if (bench && gemCuts > MiningReserve.LAST_GEM_CUTS && p.getInventory().getFreeSlot() >= 0
                && p.getHealth() > 12 && p.getFoodData().getFoodLevel() > 11) {
            int rock = p.getInventory().countItem(Items.COBBLESTONE) / 3
                    + p.getInventory().countItem(Items.COBBLED_DEEPSLATE) / 3;
            kits = Math.min(rock, sticks / 2);
        }
        return new MiningReserve(trail.returnCuts(p.getBlockY(), kits), cuts, gemCuts, stoneCuts, timber, sticks, bench);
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
        return FieldTools.redundant(p, "diamond_pickaxe");
    }

    // Don't donate the next pick at the end of a shift. The existing
    // pick remains in use until the last four cuts, even with a full recipe.
    static int pickFund(EntityPlayerMPFake p) {
        for (var tool : p.getInventory().getNonEquipmentItems())
            if ((tool.is(Items.DIAMOND_PICKAXE) || tool.is(Items.NETHERITE_PICKAXE))
                    && FieldTools.ordinary(tool)
                    && tool.getMaxDamage() - tool.getDamageValue() > MiningReserve.ORE_RESERVE) return 0;
        return 3;
    }

    /** A shield visit needs the boards for the recipe and a portable
     * table if one is not packed. Leave unknown or modified stacks alone. */
    static boolean readyForShield(EntityPlayerMPFake p) {
        if (!p.getOffhandItem().isEmpty() || p.getInventory().countItem(Items.SHIELD) > 0) return false;
        int boards = 0;
        boolean bench = false;
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(Items.CRAFTING_TABLE)) bench = true;
            else if (stack.is(ItemTags.PLANKS)) boards += stack.getCount();
            else if (stack.is(ItemTags.LOGS) && CraftPlan.logFamily(FieldTools.id(stack)) != null)
                boards += 4 * stack.getCount();
        }
        return boards >= (bench ? 6 : 10);
    }

    static EnumSet<Part> missing(EntityPlayerMPFake p, boolean diamond) {
        var slots = EnumSet.noneOf(Part.class);
        for (var part : Part.values()) {
            var worn = p.getItemBySlot(EquipmentSlot.valueOf(part.name()));
            if (worn.isEmpty() || Equipment.below(worn, diamond)) slots.add(part);
        }
        return slots;
    }

    private static Order request(EntityPlayerMPFake p, List<CraftPlan.Stack> stock, int planks, boolean combat,
                                 boolean underway, boolean miner) {
        var vacant = EnumSet.noneOf(Part.class);
        for (var part : Part.values()) {
            var worn = p.getItemBySlot(EquipmentSlot.valueOf(part.name()));
            if (worn.isEmpty()) vacant.add(part);
        }
        int gems = count(stock, "diamond");
        var order = ArmorPlan.armor(missing(p, true), "diamond", gems, 0, 0);
        if (order != null && (!miner || diamondPick(p))) return order;
        if (gems >= 3 && !diamondPick(p)) return new Order("diamond_pickaxe", "", 0, 2);
        if (order != null) return order;
        int ingots = count(stock, "iron_ingot"), raw = count(stock, "raw_iron");
        int available = ingots + raw;
        int reserve = miner && !advancedPick(p) ? 3 : 0;
        // Keep the first three ingots for the ore pick. A single spare
        // ingot can stop arrows before we can afford a set of armor.
        if (combat && available > reserve && (available != 3 || !miner || advancedPick(p)) && p.getOffhandItem().isEmpty()
                && p.getInventory().countItem(Items.SHIELD) == 0
                && (planks >= 6 || CraftPlan.prepare("planks", Math.ceilDiv(6 - planks, 4), 2, stock).isPresent()))
            return new Order("shield", "iron_ingot", ingots == 0 ? 1 : 0, 0);
        var need = missing(p, false);
        order = ArmorPlan.armor(need, "iron", ingots, raw, reserve);
        if (order != null && reserve == 0) return order;
        if (available >= 3 && !advancedPick(p))
            return new Order("iron_pickaxe", "iron_ingot", Math.max(0, 3 - ingots), 2);
        if (gems >= 3 && !miner && !FieldTools.redundant(p, "diamond_axe") && missing(p, true).isEmpty())
            return new Order("diamond_axe", "", 0, 2);
        if (available >= 3 && !FieldTools.redundant(p, "iron_axe") && advancedPick(p) && need.isEmpty())
            return new Order("iron_axe", "iron_ingot", Math.max(0, 3 - ingots), 2);
        if (gems >= 2 && !miner && diamondPick(p) && combat && missing(p, true).isEmpty() && count(stock, "diamond_sword") == 0
                && p.getInventory().countItem(Items.DIAMOND_SWORD) == 0) return new Order("diamond_sword", "", 0, 1);

        // Smelting a copper suit costs a furnace stop of over a minute per piece. Like a speedrunner, reach
        // the iron pick first and never stop a mining trip for it; until then the furnace is for iron only.
        order = advancedPick(p) && !underway && !miner
                ? ArmorPlan.armor(vacant, "copper", count(stock, "copper_ingot"), count(stock, "raw_copper"), 0) : null;
        if (order != null) return order;
        order = ArmorPlan.armor(vacant, "leather", count(stock, "leather"), 0, 0);
        if (order != null) return order;
        return null;
    }

    static Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Direction side,
                                      MineTrail trail, boolean combat, int failures) {
        return plan(agent, p, tasks, side, trail, combat, failures, false);
    }

    static Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Direction side,
                                      MineTrail trail, boolean combat, int failures, boolean gearShift) {
        if (failures >= 2) return null;
        if (Equipment.ready(p)) return step("Wear protective gear", 3, new Equipment());
        Skill upgrade = Equipment.upgrade(p);
        if (upgrade != null) return step("Upgrade worn armor", 3, upgrade);
        if (trail.returning()) return null;
        if (p.getInventory().getFreeSlot() < 0) return null;
        var stock = MenuActions.inventory(p);
        int boards = 0;
        for (var s : stock) if (s.id().endsWith("_planks") && !s.id().contains(":")) boards += s.count();
        boolean mining = Civilization.miner(agent) || trail.miningOre() || gearShift;
        var order = request(p, stock, boards, combat, trail.active(), mining);
        if (order == null) return null;

        String label = "Make " + order.recipe().replace('_', ' ');
        boolean table = count(stock, "crafting_table") > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        boolean sticks = order.sticks() > count(stock, "stick");
        int needed = (table ? 0 : 4) + (sticks ? 2 : 0) + (order.recipe().equals("shield") ? 6 : 0);
        if (order.ore() > 0 && count(stock, "coal") + count(stock, "charcoal") == 0)
            needed += Math.ceilDiv(2 * order.ore(), 3);
        if (trail.active() && mining) {
            var reserve = reserve(p, trail);
            // The furnace may choose planks even with coal in the pack. Budget its worst
            // debit and keep the last table and handles for a replacement pick.
            int spend = (order.recipe().equals("shield") ? 6 : 0) + Math.ceilDiv(2 * order.ore(), 3);
            // A paid diamond upgrade replenishes the mining reserve itself.
            // Holding back those handles can force a whole ascent with a full recipe.
            // A paid suit uses neither handles nor fuel. With a table in the
            // pack it improves survival even after the last stick was spent.
            boolean armorOnly = order.recipe().startsWith("diamond_") && order.sticks() == 0
                    && reserve.bench() && !reserve.stopCutting();
            if (!armorOnly && !order.recipe().equals("diamond_pickaxe")
                    && (reserve.stopCutting() || !reserve.canSpend(spend, order.sticks()))) return null;
        }
        if (needed > boards) {
            int batches = Math.ceilDiv(needed - boards, 4);
            if (CraftPlan.prepare("planks", batches, 2, stock).isEmpty()) {
                // Do not leave a completed diamond trip idle for want of handles or a workbench.
                if (!order.recipe().startsWith("diamond_") && !order.recipe().startsWith("iron_")) return null;
                var ascent = trail.retrace(tasks, p, false, true);
                if (ascent != null) return ascent;
                return step(label, 0, tasks.forage(agent, p, batches, failures));
            }
            return step(label, 0, tasks.craft("planks", batches));
        }
        if (order.ore() > 0) return smelt(label, p, tasks, side, trail, stock, order.heat(), order.ore());
        if (sticks) return step(label, 0, tasks.craft("sticks", 1));
        return step(label, 2, Workshop.craft(tasks, p, side, order.recipe(), 1, trail));
    }

    private static Civilization.Decision smelt(String label, EntityPlayerMPFake p, Tasks tasks, Direction side,
                                               MineTrail trail, List<CraftPlan.Stack> stock, String heat, int ore) {
        var furnace = Workshop.visible(p, Blocks.FURNACE);
        if (furnace == null) {
            if (count(stock, "furnace") > 0) return step(label, 0, Workshop.furnace(tasks, p, side, trail));
            if (CraftPlan.prepare("furnace", 1, 3, stock).isEmpty()) return null;
            return step(label, 0, Workshop.craft(tasks, p, side, "furnace", 1, trail));
        }
        if (p.level().getBlockState(furnace).getValue(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT))
            return null;
        return step(label, 1, tasks.smelt(heat, ore, furnace));
    }

    /** Ingots for somebody else's kit, paid from the same fuel and the same reserve for the way home. */
    static Civilization.Decision smeltIron(String label, EntityPlayerMPFake p, Tasks tasks, Direction side, MineTrail trail, int ore) {
        if (p.getInventory().getFreeSlot() < 0) return null;
        var stock = MenuActions.inventory(p);
        int fuel = Math.ceilDiv(2 * ore, 3), boards = 0;
        for (var s : stock) if (s.id().endsWith("_planks") && !s.id().contains(":")) boards += s.count();
        if (boards < fuel && count(stock, "coal") + count(stock, "charcoal") == 0) return null;
        if (trail.active() && !reserve(p, trail).canSpend(fuel, 0)) return null;
        return smelt(label, p, tasks, side, trail, stock, "iron_ingot", ore);
    }

    private static Civilization.Decision step(String label, int step, Skill skill) {
        return new Civilization.Decision(new Civilization.Goal(label, STEPS, step, STEPS.get(step), ""), skill);
    }
}
