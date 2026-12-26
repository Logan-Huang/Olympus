package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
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
    private final Map<Agent, Integer> kitchenAfter = new HashMap<>();
    private final Map<Agent, Integer> pantryAfter = new HashMap<>();
    private final Map<Agent, Integer> askAgain = new HashMap<>();
    private final Map<Agent, Integer> packedNotice = new HashMap<>();
    private final Map<Agent, Integer> opened = new HashMap<>();
    private record CrewWait(int volunteerRetry, int review) {}
    private final Map<Agent, CrewWait> crewWait = new HashMap<>();
    private record Pair(Agent donor, Agent patient) {}
    private final Map<Pair, MealPolicy.Miss> missed = new HashMap<>();
    private final Map<Agent, Integer> retry = new HashMap<>();
    private final java.util.Set<Agent> emptyReturns = new java.util.HashSet<>();
    private int nextQuestion;
    private int nextCheck;

    static boolean needs(EntityPlayerMPFake p) {
        return MealPolicy.low(p.getFoodData().getFoodLevel(), p.getHealth())
                && Provisions.count(p) == 0 && p.isAlive() && !p.isPassenger()
                && !p.isSleeping() && !p.isUsingItem() && !Protection.blocked(p.level(), p.blockPosition());
    }

    boolean ready(Agent a, int tick, boolean hungry) {
        if (!hungry) {
            // Cover and combat can interrupt a request for just one tick.
            // Reset the emergency clock but retain the failed route's cooldown.
            opened.remove(a);
            emptyReturns.remove(a);
            crewWait.remove(a);
            return false;
        }
        opened.putIfAbsent(a, tick);
        return tick >= retry.getOrDefault(a, 0);
    }

    // A donor trapped on the opposite rim should not keep freezing the
    // same patient in place. A different neighbour can still help at once.
    boolean canBring(Agent donor, Agent patient, int tick) {
        var miss = missed.get(new Pair(donor, patient));
        return miss == null || miss.ready(tick);
    }

    boolean overdue(Agent patient, int tick) {
        return tick - opened.getOrDefault(patient, tick) >= 200;
    }

    void start(Agent patient) {
        emptyReturns.remove(patient);
        retry.put(patient, Integer.MAX_VALUE);
    }

    void huntEnded(Agent a, int tick, String status, boolean returnedEmpty) {
        if (!onTrip.contains(a)) return;
        boolean fed = status.equals("succeeded");
        tripFinished(a, tick, fed);
        finish(a, a, tick, fed);
        if (returnedEmpty && status.equals("failed")) emptyReturns.add(a);
    }

    /** A distant offer can arrive in the twenty ticks before local forage resumes. Look once at the offer,
     * leaving the ordinary retry and the long hunt cooldown intact even if nothing can be picked up. */
    Skill beforeDeparture(Agent a, int tick, int away, java.util.function.Supplier<Skill> atHand) {
        if (away <= CrewStock.NEAR || !emptyReturns.remove(a) || tick >= retry.getOrDefault(a, 0)
                || tick < ownTrip.getOrDefault(a, 0)) return null;
        var meal = atHand.get();
        if (meal != null) ownTrip.put(a, tick + 100);
        return meal;
    }

    void finish(Agent patient, Agent helper, int tick, boolean success) {
        if (success && helper.equals(patient)) {
            ownTrip.remove(patient);
            retry.remove(patient);
        } else retry.put(patient, tick + (success ? 60 : 20));
        if (!helper.equals(patient)) {
            if (success) missed.keySet().removeIf(pair -> pair.patient().equals(patient));
            else missed.compute(new Pair(helper, patient), (key, last) -> MealPolicy.Miss.after(last, tick));
        }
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
        var bread = bake(tasks, p);
        if (bread != null) return bread;
        if (tick >= pantryAfter.getOrDefault(a, 0)) {
            var saved = Pantry.collect(a, p, tasks, 1, false);
            if (saved != null) {
                pantryAfter.put(a, tick + 600);
                return saved;
            }
        }
        var cooking = cooking(tasks, p);
        if (cooking != null) return cooking;
        if (Hunt.rawMeat(p) > 0 && tick >= kitchenAfter.getOrDefault(a, 0)
                && (bag.countItem(Items.COAL) > 0 || bag.countItem(Items.CHARCOAL) > 0
                || bag.getNonEquipmentItems().stream().anyMatch(s -> s.is(ItemTags.PLANKS) && s.has(DataComponents.COOKING_FUEL)))) {
            kitchenAfter.put(a, tick + 400);
            var known = tasks.claims().vision.locate(p, "furnace", tasks.claims());
            var stove = tasks.furnishings.stove(tasks, p, p.blockPosition(), known);
            var meal = tasks.furnishings.cookAtHome(a, p, tasks, stove);
            if (meal != null) return meal;
        }
        if (MealRun.portions(p) > 0) return null;
        // A packed resident cannot start a hunt or a food trip. Clear
        // slots before choosing either, even with no house project open.
        if (bag.getFreeSlot() < 0 && p.getFoodData().getFoodLevel() <= 6 && p.getBlockY() >= 48
                && !CaveAscent.underBank(p)) {
            var store = tasks.mineStore.construction(a, p, tasks);
            if (store != null) return store;
        }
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
    private final Map<Agent, Integer> missedTrips = new HashMap<>();
    private final java.util.Set<Agent> onTrip = new java.util.HashSet<>();
    private int nextTrip;
    /** Concurrent long food trips. The rest wait for a donor or a later turn. */
    static final int TRIPS = 4;

    /** One failed approach per open meal request. Recheck the shortage at most once a second.
     * A second failed shift changes the volunteer retry time and cannot extend this wait. */
    boolean waitForCrew(Agent a, int tick, int volunteerRetry, int food, float health, boolean homeless,
                        java.util.function.BooleanSupplier needed) {
        if (!homeless || food != 12 || health < 14 || volunteerRetry == 0) return false;
        var wait = crewWait.get(a);
        if (wait == null) {
            if (tick >= volunteerRetry) return false;
        } else {
            if (wait.volunteerRetry() != volunteerRetry || tick >= volunteerRetry + 600) return false;
            if (tick < wait.review()) return true;
        }
        if (!needed.getAsBoolean()) return false;
        crewWait.put(a, new CrewWait(volunteerRetry, tick + 20));
        return true;
    }

    static boolean needsCarrier(CrewBalance.Site site, Map<String, Integer> pack) {
        return site.welcomes(pack) || site.inputs().brings(pack, site.lacking("white_wool")) > 0;
    }

    static boolean recentApproach(Agent a, int tick, int away, ConstructionJob.Approaches approaches) {
        // Leave a dispatch turn after the site's own cooldown. Recruitment still checks the real clock.
        return away > CrewStock.NEAR && !approaches.ready(a, Math.max(0, tick - 40));
    }

    private boolean returning(Agent a, EntityPlayerMPFake p, Tasks tasks, int tick) {
        if (tasks.shutIn(p) || CaveAscent.underBank(p)) return false;
        for (var job : tasks.claims().sites()) {
            if (job instanceof SchematicBuild site && site.commissioned && site.active()
                    && recentApproach(a, tick, site.away(p.blockPosition()), site.approaches) && site.idled.ready(a, tick))
                return needsCarrier(site.need(), SchematicSupply.held(p));
        }
        return false;
    }

    /**
     * A long hunt, once nobody nearby could help and the local search came up empty.
     * Waits for donors and the doorstep forage first, then backs off after a failed trip.
     */
    FoodTrip expedition(Agent a, EntityPlayerMPFake p, Tasks tasks, Settlement town, boolean combat,
                        Initiative.Home home, int tick, int volunteerRetry) {
        if (tick - opened.getOrDefault(a, tick) < 300 || tick < tripAfter.getOrDefault(a, 0) || tick < nextTrip
                || onTrip.size() >= TRIPS || !Farm.ready(p) || !p.onGround()
                || p.level() != p.level().getServer().overworld() || p.getInventory().getFreeSlot() < 0
                || Provisions.count(p) > 0 || !Protection.permits(p, p.blockPosition())) return null;
        boolean day = Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
        if (combat && day && p.getBlockY() >= 0 && waitForCrew(a, tick, volunteerRetry,
                p.getFoodData().getFoodLevel(), p.getHealth(), home == null,
                () -> FoodTrip.base(p, town, null).equals(p.blockPosition()) && returning(a, p, tasks, tick))) return null;
        nextTrip = tick + 40;
        tripAfter.put(a, tick + 600);
        if (!HuntEthics.permit(day, p.getFoodData().getFoodLevel(), p.getHealth(), FoodTrip.armed(p), combat)) return null;
        var base = FoodTrip.base(p, town, home);
        // An underground miner keeps their ascent route. A food spiral is
        // a surface search and would steer them back down the mine.
        if (p.getBlockY() < 0) {
            // Low flat worlds also have open ground. Require both the
            // resident's saved surface home and an unobstructed view upward.
            if (Civilization.miner(a) || home == null || !home.dimension().equals(p.level().dimension().identifier().toString())
                    || Math.abs(base.getY() - p.getBlockY()) > 4) return null;
            var sky = Sight.ray(p, p.getEyePosition().add(0, 80, 0), 80, net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (sky == null || sky.getType() != net.minecraft.world.phys.HitResult.Type.MISS) return null;
        }
        if (CaveAscent.minePassage(p)
                || p.getBlockY() + 12 < base.getY() && (CaveAscent.underBank(p)
                || Civilization.miner(a) && p.getBlockY() + 40 < base.getY())) return null;
        if (!FoodTrip.canDepart(p)) return null;
        return new FoodTrip(a, tasks, town, base, tripBearing(a), Math.floorMod(a.slot().hashCode(), 2) == 0);
    }

    int tripBearing(Agent a) { return GroveMemory.bearing(a.slot(), missedTrips.getOrDefault(a, 0)); }

    void tripStarted(Agent a) { onTrip.add(a); }

    /** A failed trip waits three minutes; a fed hunter can go again after a minute. */
    void tripFinished(Agent a, int tick, boolean success) {
        if (!onTrip.remove(a)) return;
        if (success) missedTrips.remove(a);
        else missedTrips.put(a, (missedTrips.getOrDefault(a, 0) + 1) % Roster.SLOTS.size());
        tripAfter.put(a, tick + (success ? 1200 : 3600));
    }

    static Skill bake(Tasks tasks, EntityPlayerMPFake p) {
        return bake(tasks, p, 1);
    }

    static Skill bake(Tasks tasks, EntityPlayerMPFake p, int limit) {
        var bag = p.getInventory();
        int loaves = loaves(bag.getNonEquipmentItems(), limit);
        if (loaves > 0 && bag.getFreeSlot() >= 0 && (bag.countItem(Items.CRAFTING_TABLE) > 0
                || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null
                || CraftPlan.prepare("crafting_table", 1, 2, MenuActions.inventory(p)).isPresent()))
            return Workshop.craft(tasks, p, p.getDirection(), "bread", loaves);
        return null;
    }

    /** Leave modified wheat untouched. The workshop still checks the actual recipe and output. */
    static int loaves(List<ItemStack> pack, int limit) {
        int wheat = 0;
        for (var stack : pack)
            if (stack.is(Items.WHEAT) && stack.getComponentsPatch().isEmpty()) wheat += stack.getCount();
        return Math.min(wheat / 3, Math.clamp(limit, 0, 2));
    }

    static Skill cooking(Tasks tasks, EntityPlayerMPFake p) {
        return cooking(tasks, p, 1);
    }

    private static final List<String> MEATS = List.of("chicken", "beef", "porkchop", "mutton", "rabbit", "salmon", "cod");

    /** Cook one immediate meal or a small pantry batch, bounded by real ingredients and fuel. */
    static Skill cooking(Tasks tasks, EntityPlayerMPFake p, int limit) {
        return cooking(tasks, p, limit, null);
    }

    static Skill cooking(Tasks tasks, EntityPlayerMPFake p, int limit, BlockPos preferred) {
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
        var oven = preferred == null ? Workshop.visible(p, Blocks.FURNACE) : preferred;
        // At the reserved kitchen stove, let AtBlock wait for a passing
        // resident to clear the crosshair before the first use packet.
        if (oven == null || !Protection.permits(p, oven) || !p.isWithinBlockInteractionRange(oven, 0)
                || !Sight.sees(p, oven) || !p.level().getBlockState(oven).is(Blocks.FURNACE)) return null;
        if (preferred == null && Sight.aim(p, oven, net.minecraft.world.phys.Vec3.atCenterOf(oven)) == null)
            return null;
        return tasks.smelt("cooked_" + MEATS.get(priority), times, oven);
    }

    /** Never announce an offer until somebody has taken the job. A nearby human
     * can instead toss a ration directly, without granting inventory access. */
    void ask(Agent a, EntityPlayerMPFake p, Agent volunteer, LiveSnapshot live, int tick) {
        boolean open = volunteer == null;
        if (p.getInventory().getFreeSlot() < 0) {
            // Never solicit a throw we cannot receive. Expose the shortage
            // locally without consuming another resident's question slot.
            if (open && tick >= packedNotice.getOrDefault(a, 0)
                    && MealPolicy.critical(p.getFoodData().getFoodLevel(), p.getHealth())
                    && tick - opened.getOrDefault(a, tick) >= 400 && MealRun.portions(p) == 0) {
                packedNotice.put(a, tick + 2400);
                live.event(a, "I need food and space in my pack for a ration.", "deferred");
                Olympus.LOG.info("event=meal_request agent={} helper=packed", a.alias());
            }
            return;
        }
        if (tick < askAgain.getOrDefault(a, 0) || tick < nextQuestion) return;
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
