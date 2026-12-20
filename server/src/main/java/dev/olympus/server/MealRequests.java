package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One request per resident. A failed route frees the request for another neighbour. */
final class MealRequests {
    private final Map<Agent, Integer> ownTrip = new HashMap<>();
    private final Map<Agent, Integer> askAgain = new HashMap<>();
    private final Map<Agent, Integer> opened = new HashMap<>();
    private final Map<Agent, Integer> missed = new HashMap<>();
    private final Map<Agent, Integer> retry = new HashMap<>();
    private int nextQuestion;
    private int nextCheck;

    static boolean needs(EntityPlayerMPFake p) {
        return MealPolicy.low(p.getFoodData().getFoodLevel(), p.getHealth())
                && Provisions.count(p) == 0 && p.isAlive() && !p.isPassenger()
                && !p.isSleeping() && !p.isUsingItem() && !Protection.blocked(p.level(), p.blockPosition());
    }

    boolean ready(Agent a, int tick, boolean hungry) {
        if (!hungry) {
            opened.remove(a);
            return false;
        }
        opened.putIfAbsent(a, tick);
        return tick >= retry.getOrDefault(a, 0);
    }

    boolean canBring(Agent donor, int tick) { return tick >= missed.getOrDefault(donor, 0); }

    void start(Agent patient) { retry.put(patient, Integer.MAX_VALUE); }

    void finish(Agent patient, Agent helper, int tick, boolean success) {
        if (success && helper.equals(patient)) {
            ownTrip.remove(patient);
            retry.remove(patient);
        } else retry.put(patient, tick + (success ? 60 : 20));
        if (!success && helper != patient) missed.put(helper, tick + 200);
    }

    /** Older drop reports and death sites never qualify as a meal by themselves. */
    Skill forage(Agent a, EntityPlayerMPFake p, Tasks tasks, Settlement town, boolean hunt, int tick) {
        if (!Farm.ready(p) || !p.onGround() || p.level() != p.level().getServer().overworld()
                || tick < ownTrip.getOrDefault(a, 0) || tick < nextCheck || !Protection.permits(p, p.blockPosition()))
            return null;
        // Bound expensive sight checks even if an entire hunting party gets hungry together.
        nextCheck = tick + 4;
        ownTrip.put(a, tick + 100);
        var bag = p.getInventory();
        var drop = Provisions.rescueDrop(p, tasks.claims());
        if (drop != null) return drop;
        if (bag.getFreeSlot() >= 0 && bag.countItem(Items.WHEAT) >= 3 && (bag.countItem(Items.CRAFTING_TABLE) > 0
                || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null
                || CraftPlan.prepare("crafting_table", 1, 2, MenuActions.inventory(p)).isPresent()))
            return Workshop.craft(tasks, p, p.getDirection(), "bread", 1);
        var cooking = cooking(tasks, p);
        if (cooking != null) return cooking;
        if (MealRun.portions(p) > 0) return null;
        var berries = bag.getFreeSlot() < 0 ? null : Provisions.berries(p, tasks.claims());
        if (berries != null) return berries;
        if (hunt) {
            var job = Hunt.forMeal(p, tasks.claims(), town);
            if (job != null) return job;
        }
        if (Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= 12000L || p.getHealth() < 10
                || bag.getFreeSlot() < 0 || tasks.claims().inYard(p.blockPosition())) return null;
        if (Husbandry.rod(p) >= 0 && Fishing.nearWater(p)) {
            ownTrip.put(a, tick + 800);
            return Husbandry.fish(tasks);
        }
        return null;
    }

    private final Map<Agent, Integer> tripAfter = new HashMap<>();
    private final java.util.Set<Agent> onTrip = new java.util.HashSet<>();
    private int nextTrip;
    /** Concurrent long food trips. The rest wait for a donor or a later turn. */
    static final int TRIPS = 4;

    /**
     * A long hunt, once nobody nearby could help and the local search came up empty.
     * Waits for donors and the doorstep forage first, then backs off after a failed trip.
     */
    FoodTrip expedition(Agent a, EntityPlayerMPFake p, Tasks tasks, Settlement town, boolean combat,
                        Initiative.Home home, int tick) {
        if (tick - opened.getOrDefault(a, tick) < 300 || tick < tripAfter.getOrDefault(a, 0) || tick < nextTrip
                || onTrip.size() >= TRIPS || !Farm.ready(p) || !p.onGround()
                || p.level() != p.level().getServer().overworld() || p.getInventory().getFreeSlot() < 0
                || Provisions.count(p) > 0 || !Protection.permits(p, p.blockPosition())) return null;
        nextTrip = tick + 40;
        tripAfter.put(a, tick + 600);
        boolean day = Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
        if (!HuntEthics.permit(day, p.getFoodData().getFoodLevel(), p.getHealth(), FoodTrip.armed(p), combat)) return null;
        var base = FoodTrip.base(p, town, home);
        return new FoodTrip(tasks, town, base, GroveMemory.bearing(a.slot(), 0), Math.floorMod(a.slot().hashCode(), 2) == 0);
    }

    void tripStarted(Agent a) { onTrip.add(a); }

    /** A failed trip waits three minutes; a fed hunter can go again after a minute. */
    void tripFinished(Agent a, int tick, boolean success) {
        onTrip.remove(a);
        tripAfter.put(a, tick + (success ? 1200 : 3600));
    }

    static Skill cooking(Tasks tasks, EntityPlayerMPFake p) {
        return cooking(tasks, p, 1);
    }

    private static final List<String> MEATS = List.of("chicken", "beef", "porkchop", "mutton", "rabbit", "salmon", "cod");

    /** Cook one immediate meal or a small pantry batch, bounded by real ingredients and fuel. */
    static Skill cooking(Tasks tasks, EntityPlayerMPFake p, int limit) {
        if (p.isShiftKeyDown() || !p.onGround()) return null;
        var bag = p.getInventory();
        int fuel = 0;
        ItemStack chosen = null;
        int priority = MEATS.size();
        for (var stack : bag.getNonEquipmentItems()) {
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(Items.COAL) || stack.is(Items.CHARCOAL)) fuel += 1600 * stack.getCount();
            else if (stack.is(ItemTags.PLANKS) && stack.has(DataComponents.COOKING_FUEL)) fuel += 300 * stack.getCount();
            else {
                int option = MEATS.indexOf(LiveSnapshot.item(stack));
                if (option >= 0 && option < priority) { priority = option; chosen = stack; }
            }
        }
        if (chosen == null || fuel < SmeltPlan.COOK_TICKS) return null;
        int times = Math.min(Math.min(limit, chosen.getCount()), fuel / SmeltPlan.COOK_TICKS);
        var oven = Workshop.visible(p, Blocks.FURNACE);
        return oven != null && Sight.aim(p, oven, net.minecraft.world.phys.Vec3.atCenterOf(oven)) != null
                ? tasks.smelt("cooked_" + MEATS.get(priority), times, oven) : null;
    }

    /** Never announce an offer until somebody has taken the job. A nearby human
     * can instead toss a ration directly, without granting inventory access. */
    void ask(Agent a, EntityPlayerMPFake p, Agent volunteer, LiveSnapshot live, int tick) {
        if (tick < askAgain.getOrDefault(a, 0) || tick < nextQuestion || p.getInventory().getFreeSlot() < 0)
            return;
        boolean open = volunteer == null;
        if (open && (tick - opened.getOrDefault(a, tick) < 200 || !p.onGround() || p.isUsingItem()
                || p.getDeltaMovement().horizontalDistance() > 0.04 || MealRun.portions(p) > 0)) return;
        var text = open ? "I'm out of food. Could someone toss me a bite to eat?"
                : volunteer.alias() + ", can you bring me something to eat?";
        var line = Component.literal("[" + a.profileName() + "] " + text);
        boolean heard = false;
        for (var human : p.level().getServer().getPlayerList().getPlayers()) {
            if (human instanceof EntityPlayerMPFake || human.level() != p.level() || !human.isAlive()
                    || p.distanceToSqr(human) > (open ? 12*12 : 24*24) || human.isInvisibleTo(p)
                    || !Olympus.canChat(human) || !human.hasLineOfSight(p) || !p.hasLineOfSight(human)) continue;
            human.sendSystemMessage(line);
            heard = true;
        }
        // Surface a shortage to the dashboard even when the owner is away from the house.
        if (open && !heard && tick - opened.getOrDefault(a, tick) < 400) return;
        askAgain.put(a, tick + 2400);
        nextQuestion = tick + 400;
        live.event(a, text, "peer");
        Olympus.LOG.info("event=meal_request agent={} helper={}", a.alias(), open ? (heard ? "nearby" : "unfilled") : volunteer.alias());
    }
}
