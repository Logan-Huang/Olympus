package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * An unarmed worker makes a sword or a first axe from what it carries, and then a first pickaxe, with ordinary crafting: planks from
 * logs, sticks, then a stone or wooden blade at a carried or nearby workbench. The portable workbench
 * is placed beside the worker and packed again by the same job. Only plain stacks are used.
 */
final class Armory extends JobSteps {
    private final Tasks tasks;
    private final Direction forward;
    private final CombatPlan.Arms arms;
    private List<FrameKit.Batch> spare = List.of();
    private int milled;
    private int step;

    private Armory(Tasks tasks, Direction forward, CombatPlan.Arms arms) {
        this.tasks = tasks;
        this.forward = forward;
        this.arms = arms;
    }

    /** A job for the best sword the pack allows, or null without materials or a free slot. */
    static Armory start(Tasks tasks, EntityPlayerMPFake p) {
        var arms = arms(p);
        if (arms == null) return null;
        var job = new Armory(tasks, p.getDirection(), arms);
        // In a necessary defence the normal recipe remains a last resort.
        job.spare = milling(tasks, p, arms).batches();
        return job;
    }

    static boolean optionalRematch(int escaped, int shooter, double distance, String reason, boolean answering, boolean urgent) {
        return escaped >= 0 && escaped == shooter && distance > CombatPlan.ARCHER_RANGE
                && reason.equals("hostile") && !answering && !urgent;
    }

    /** A paused expedition still owns its logs. Nested scouts are visible on the crew's active search list. */
    static Milling milling(Tasks tasks, EntityPlayerMPFake p, CombatPlan.Arms order) {
        if (order == null || order.plankBatches() == 0) return Milling.ORDINARY;
        var owner = tasks.assignedBuilder(p);
        if (owner == null) return Milling.ORDINARY;
        if (tasks.job(owner) instanceof MaterialTrip trip && HouseEnvelope.log(trip.item()))
            return milling(MenuActions.inventory(p), order.plankBatches(), trip.item()::equals);
        for (var site : tasks.claims().sites()) {
            if (!(site instanceof SchematicBuild build) || !build.active()
                    || !(build.working(owner) || build.volunteers(owner))) continue;
            var loads = build.scouting();
            if (loads.stream().noneMatch(HouseEnvelope::log)) continue;
            var due = build.due();
            return milling(MenuActions.inventory(p), order.plankBatches(), id -> loads.contains(id)
                    || SiteKiln.keepFuel(CraftPlan.logFamily(id) + "_planks", part -> due.getOrDefault(part, 0) > 0));
        }
        return Milling.ORDINARY;
    }

    record Milling(boolean needsFreight, List<FrameKit.Batch> batches) {
        static final Milling ORDINARY = new Milling(false, List.of());
    }

    /** Price the entire sword including its bench before moving a log. Pin each alternative to its recipe family. */
    static Milling milling(List<CraftPlan.Stack> pack, int count, Predicate<String> committed) {
        if (count == 0 || pack.stream().noneMatch(s -> HouseEnvelope.log(s.id()) && committed.test(s.id())))
            return Milling.ORDINARY;
        var stock = pack.stream().filter(s -> {
            var wood = CraftPlan.logFamily(s.id());
            return wood != null && !wood.equals("bamboo") && !committed.test(StudioTimber.log(wood));
        }).toList();
        var plans = CraftPlan.prepare("planks", count, 2, stock);
        if (plans.isEmpty()) return new Milling(true, List.of());
        return new Milling(false, plans.get().stream()
                .map(plan -> new FrameKit.Batch("planks", plan.output(), 1, Map.of())).toList());
    }

    static CombatPlan.Arms arms(EntityPlayerMPFake p) {
        return arms(p, false, false);
    }

    /** Idle civic decision before the first night contact. No detours from a working or returning shaft. */
    static Civilization.Decision prepare(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        int time = Math.floorMod(p.level().getOverworldClockTime(), 24_000);
        if (time < 10_500 || time >= 22_500 || !Farm.ready(p) || !p.onGround()
                || tasks.claims().building(p.blockPosition()) || p.getInventory().getNonEquipmentItems().stream()
                .filter(stack -> stack.isEmpty()).limit(3).count() < 3) return null;
        if (armed(p)) return upgrade(p, tasks, p.getDirection(), null);
        var order = arms(p, true, Civilization.miner(agent));
        if (order == null) return null;
        var job = new Armory(tasks, p.getDirection(), order);
        return new Civilization.Decision(new Civilization.Goal("Prepare for night",
                List.of("Make a sword", "Pack the workbench"), 0, job.name(), ""), job);
    }

    /** An axe from the first few logs: half the time per log and something to meet the night with. */
    static Armory axe(Tasks tasks, EntityPlayerMPFake p) {
        if (armed(p) || !p.onGround() || !Farm.ready(p)) return null;
        var bag = count(p);
        var order = bag == null ? null : FirstAxe.order(bag.logs(), bag.planks(), bag.sticks(), bag.stone(), bag.tables());
        return order == null ? null : new Armory(tasks, p.getDirection(), order);
    }

    /** A pickaxe right after the axe, out of the same few logs. Nobody waits for a whole expedition's timber with one in the pack. */
    static Armory pick(Tasks tasks, EntityPlayerMPFake p) {
        if (!armed(p) || picked(p) || !p.onGround() || !Farm.ready(p)) return null;
        var bag = count(p);
        var order = bag == null ? null : FirstAxe.pick(bag.logs(), bag.planks(), bag.sticks(), bag.stone(), bag.tables());
        return order == null ? null : new Armory(tasks, p.getDirection(), order);
    }

    static Civilization.Decision firstTools(EntityPlayerMPFake p, Tasks tasks) {
        if (tasks.claims().building(p.blockPosition()) || tasks.claims().inYard(p.blockPosition())) return null;
        var job = axe(tasks, p);
        boolean pick = job == null;
        if (pick) job = pick(tasks, p);
        return job == null ? null : new Civilization.Decision(new Civilization.Goal(pick ? "Make a first pickaxe" : "Make a first axe",
                List.of("Mill a few boards", pick ? "Craft a pickaxe" : "Craft an axe", "Pack the workbench"), 0, job.name(), ""), job);
    }

    private static boolean picked(EntityPlayerMPFake p) { return FieldTools.level(p, "pickaxe") > 0; }

    /** Whether the job's own piece is in the pack. */
    private boolean made(EntityPlayerMPFake p) { return arms.recipe().endsWith("_pickaxe") ? picked(p) : armed(p); }

    /** Replace a starter blade or axe only out of surplus. A portable bench, furnace,
     * replacement pick, fuel and two handles still fit the mining budget. */
    static Civilization.Decision upgrade(EntityPlayerMPFake p, Tasks tasks, Direction forward, MineTrail trail) {
        var pack = p.getInventory();
        if (pack.countItem(Items.WOODEN_SWORD) + pack.countItem(Items.WOODEN_AXE) == 0 || pack.countItem(Items.CRAFTING_TABLE) == 0
                || !p.onGround() || !Farm.ready(p) || Prospect.packHeavy(p)
                || tasks.claims().building(p.blockPosition())) return null;
        for (var stack : pack.getNonEquipmentItems()) {
            if ((stack.is(Items.WOODEN_SWORD) || stack.is(Items.WOODEN_AXE)) && !stack.isEnchanted()) continue;
            if ((stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) && FieldTools.usable(stack)) return null;
        }
        var order = arms(p, true, true);
        if (order == null || !order.recipe().equals("stone_sword")) return null;
        Skill action = order.plankBatches() > 0 ? tasks.craft("planks", order.plankBatches())
                : order.sticks() ? tasks.craft("sticks", 1)
                : Workshop.craft(tasks, p, forward, order.recipe(), 1, trail);
        return new Civilization.Decision(new Civilization.Goal("Upgrade the wooden weapon",
                List.of("Make a stone sword", "Pack the workbench"), 0, "Keep eleven stone in reserve", ""), action);
    }

    private record Bag(int logs, int planks, int sticks, int stone, int tables) {}

    /** Plain materials only. Null without a free slot for the result. */
    private static Bag count(EntityPlayerMPFake p) {
        var inventory = p.getInventory();
        if (inventory.getFreeSlot() < 0) return null;
        int logs = 0, planks = 0, sticks = 0, stone = 0, tables = 0;
        for (var stack : inventory.getNonEquipmentItems()) {
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(ItemTags.LOGS)) logs += stack.getCount();
            else if (stack.is(ItemTags.PLANKS)) planks += stack.getCount();
            else if (stack.is(Items.STICK)) sticks += stack.getCount();
            else if (stack.is(Items.COBBLESTONE) || stack.is(Items.COBBLED_DEEPSLATE)) stone += stack.getCount();
            else if (stack.is(Items.CRAFTING_TABLE)) tables += stack.getCount();
        }
        return new Bag(logs, planks, sticks, stone, tables);
    }

    private static CombatPlan.Arms arms(EntityPlayerMPFake p, boolean ahead, boolean miner) {
        var bag = count(p);
        if (bag == null) return null;
        return ahead ? CombatPlan.spareArms(bag.logs(), bag.planks(), bag.sticks(), bag.stone(), bag.tables(), miner)
                : CombatPlan.arms(bag.logs(), bag.planks(), bag.sticks(), bag.stone(), bag.tables());
    }

    String recipe() { return arms.recipe(); }

    static boolean armed(EntityPlayerMPFake p) {
        for (var stack : p.getInventory().getNonEquipmentItems())
            if ((stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) && FieldTools.usable(stack)) return true;
        return false;
    }

    /** Last resort in place of punching. Keep the ore pick untouched and leave at least
     * two eight-tread surveys on the plain stone pick, even after the next attack. */
    static int spareStonePick(EntityPlayerMPFake p) {
        int slot = -1, stone = 0, ore = 0;
        var inventory = p.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (!stack.is(ItemTags.PICKAXES) || !FieldTools.usable(stack)) continue;
            int left = stack.getMaxDamage() - stack.getDamageValue();
            if (stack.is(Items.STONE_PICKAXE) && !stack.isEnchanted() && left > stone) {
                stone = left;
                slot = i;
            } else if (stack.isCorrectToolForDrops(Blocks.DIAMOND_ORE.defaultBlockState()))
                ore = Math.max(ore, left);
        }
        if (slot < 0) return -1;
        var weapon = inventory.getItem(slot).get(DataComponents.WEAPON);
        return weapon != null && CombatPlan.sparePick(stone, weapon.itemDamagePerAttack(), ore) ? slot : -1;
    }

    @Override String name() { return "making a " + arms.recipe().replace('_', ' '); }

    @Override Skill next(EntityPlayerMPFake p) {
        if (milled < spare.size()) return new Craft(spare.get(milled++));
        while (true) {
            switch (step++) {
                case 0 -> {
                    if (spare.isEmpty() && arms.plankBatches() > 0) return new Craft("planks", arms.plankBatches());
                }
                case 1 -> {
                    if (arms.sticks() && p.getInventory().countItem(Items.STICK) < (arms.recipe().endsWith("axe") ? 2 : 1))
                        return new Craft("sticks", 1);
                }
                case 2 -> {
                    if (!made(p)) return Workshop.craft(tasks, p, forward, arms.recipe(), 1);
                }
                default -> {
                    return made(p) ? null : fail("no " + arms.recipe() + " after crafting");
                }
            }
        }
    }

    /** The finished weapon, for the log. */
    static String weapon(EntityPlayerMPFake p) {
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) return LiveSnapshot.item(stack);
        return "none";
    }
}
