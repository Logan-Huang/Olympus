package dev.olympus.server;

import dev.olympus.server.Card.Better;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Finding food and staying fed. {@link FoodSearch} plans the search, {@link HuntEthics} chooses or spares animals,
 * {@link CookPlan} picks the stove and {@link MealPolicy} says when a worker is hungry and what is safe to eat.
 *
 * <p>Animals stand still in the open and are always hit. Terrain, weather, mobs and the crew's shared herd reports are
 * left out, so distances and times are best cases. Trips start at 12 food with no saturation, when a worker first counts
 * as hungry.
 */
final class Hunger {
    // HerdSight.RANGE and FoodTrip.SEARCH_TICKS.
    private static final double SIGHT = 40;
    private static final int SEARCH_TICKS = 9000;

    record Animal(String species, double x, double z, boolean adult, boolean wild) {}

    /** {@code pack} is what the hunter carries, without raw meat. {@code hunts} is whether a kill is allowed at all. */
    record Trip(String id, List<Animal> animals, CookPlan.Pack pack, boolean homeFurnace, boolean day, boolean armed, boolean hunts, String station) {}

    record Shift(String id, double exhaustion, double health, Map<String, Integer> rations, int unsafe) {}

    private static List<Animal> herd(String species, int count, double x, double z) {
        var herd = new ArrayList<Animal>();
        for (int i = 0; i < count; i++) herd.add(new Animal(species, x + i % 3 * 3, z + i / 3 * 3, true, true));
        return herd;
    }

    private static List<Animal> both(List<Animal> a, List<Animal> b) {
        var all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    static List<Trip> trips() {
        var tools = new CookPlan.Pack(0, 4, 0, 0, 0, 9, true, false, false, true);
        var fire = new CookPlan.Pack(0, 5, 0, 0, 2, 0, true, false, false, false);
        var empty = new CookPlan.Pack(0, 0, 0, 0, 0, 0, false, false, false, false);
        return List.of(
                new Trip("food.herd_near", herd("cow", 4, 25, 10), tools, false, true, true, true, "FIELD_FURNACE"),
                new Trip("food.herd_far", herd("sheep", 5, -70, -65), tools, false, true, true, true, "FIELD_FURNACE"),
                new Trip("food.campfire", herd("pig", 4, 10, 60), fire, false, true, true, true, "FIELD_CAMPFIRE"),
                new Trip("food.home_furnace", herd("cow", 4, -20, 15), new CookPlan.Pack(0, 3, 0, 0, 0, 0, false, false, false, false),
                        true, true, true, true, "HOME"),
                // Nothing to cook with. The meat goes home raw and nobody eats.
                new Trip("food.no_stove", herd("cow", 4, 25, 10), empty, false, true, true, true, "CARRY"),
                // The near pair and the penned pigs stay. Dinner is farther out.
                new Trip("food.spares_the_pair", both(both(herd("cow", 2, 15, 0), herd("sheep", 4, 0, -85)),
                        List.of(new Animal("pig", 5, 5, true, false), new Animal("pig", 6, 5, true, false), new Animal("pig", 7, 5, true, false))),
                        tools, false, true, true, true, "FIELD_FURNACE"),
                new Trip("food.last_pairs_only", both(herd("cow", 2, 20, 0), herd("sheep", 2, -30, 30)), tools, false, true, true, false, ""),
                new Trip("food.unarmed_night", herd("cow", 5, 20, 0), tools, false, false, false, false, ""));
    }

    static List<Shift> shifts() {
        return List.of(
                // Mining and placing with little running, and hauling at a sprint for half the day.
                new Shift("food.builder_day", 0.0025, 20, Map.of("bread", 16), 0),
                new Shift("food.runner_day", 0.014, 20, Map.of("bread", 32), 0),
                new Shift("food.wounded_day", 0.0025, 8, Map.of("cooked_beef", 8), 0),
                // Only the safe rations count.
                new Shift("food.risky_pack", 0.006, 20, Map.of("rotten_flesh", 20, "chicken", 10, "spider_eye", 3, "apple", 12), 33));
    }

    // ---- Trips ----

    static Card run(Trip trip) { return new Hunt(trip).run(); }

    private static final class Hunt {
        private final Trip trip;
        private final List<Animal> alive;
        private final List<double[]> visited = new ArrayList<>();
        private double x = 0.5, z = 0.5, walked;
        private final Rules.Hunger body = new Rules.Hunger(12, 0, 20);
        private int ticks, legs, kills, raw;
        private String game = "";

        Hunt(Trip trip) {
            this.trip = trip;
            alive = new ArrayList<>(trip.animals());
        }

        private Card run() {
            var card = new Card(trip.id());
            if (!HuntEthics.permit(trip.day(), body.food, (float) body.health, trip.armed(), true))
                return card.planner("kills", 0, Better.NEUTRAL).planner("search_legs", 0, Better.LOWER).end(!trip.hunts(), "stayed home");
            boolean found = search();
            card.planner("search_legs", legs, Better.LOWER).planner("kills", kills, Better.NEUTRAL);
            boolean spared = pairs();
            if (!found) {
                walk(0.5, 0.5, 0);
                return card.model("distance", walked, Better.LOWER).model("ticks", ticks, Better.LOWER).model("food_spent", 12 - body.food, Better.LOWER)
                        .end(!trip.hunts() && kills == 0 && spared, "found nothing to take");
            }
            var pack = trip.pack();
            var choice = CookPlan.choose(new CookPlan.Pack(raw, pack.logs(), pack.planks(), pack.sticks(), pack.coal(), pack.cobble(), pack.table(),
                    pack.furnace(), pack.campfire(), pack.pickaxe()), -1, Math.hypot(x - 0.5, z - 0.5), trip.homeFurnace());
            boolean cooked = cook(choice);
            int gained = 0;
            if (cooked) {
                var meal = Rules.food(game.equals("cow") ? "cooked_beef" : game.equals("pig") ? "cooked_porkchop" : "cooked_" + (game.equals("sheep") ? "mutton" : game));
                gained = raw * meal.nutrition();
            }
            walk(0.5, 0.5, 0);
            int spent = 12 - body.food;
            return card.planner("logs_burned_or_built", choice.planks() + (choice.station() == CookPlan.Station.FIELD_CAMPFIRE && choice.craft() ? 3 : 0), Better.LOWER)
                    .model("meat", raw, Better.HIGHER).model("distance", walked, Better.LOWER).reference("distance_minimum", 2 * Math.max(0, nearest() - 3))
                    .model("ticks", ticks, Better.LOWER).model("food_gained", gained, Better.HIGHER).model("food_spent", spent, Better.LOWER)
                    .model("food_net", gained - spent, Better.HIGHER)
                    .end(trip.hunts() && spared && choice.station().name().equals(trip.station()), choice.station().name().toLowerCase(java.util.Locale.ROOT));
        }

        /** Follows {@code FoodTrip}: look around, hunt what the rules allow, else walk to the next point of the spiral. */
        private boolean search() {
            var spiral = new FoodSearch(0, 0, 0, true, FoodSearch.LIMIT);
            while (ticks <= SEARCH_TICKS) {
                int target = sight();
                if (target >= 0) {
                    take(target);
                    if (!HuntEthics.another(kills, raw)) return true;
                    continue;
                }
                ticks += 24;
                if (raw > 0) return true;
                var point = spiral.next((px, pz) -> visited.stream().noneMatch(v -> Math.hypot(v[0] - px, v[1] - pz) < 16));
                if (point == null) return false;
                legs++;
                visited.add(new double[]{point.x(), point.z()});
                // Glance around once a second while walking.
                while (Math.hypot(point.x() + 0.5 - x, point.z() + 0.5 - z) > 6 && sight() < 0) walk(point.x() + 0.5, point.z() + 0.5, 20);
            }
            return raw > 0;
        }

        private int sight() {
            var seen = new ArrayList<HuntEthics.Candidate>();
            for (var animal : alive) {
                double distance = Math.hypot(animal.x() - x, animal.z() - z);
                seen.add(new HuntEthics.Candidate(animal.species(), animal.adult(), animal.wild() && distance <= SIGHT, animal.wild(), distance));
            }
            return HuntEthics.choose(seen, SIGHT);
        }

        private void take(int index) {
            var animal = alive.remove(index);
            double distance = Math.hypot(animal.x() - x, animal.z() - z);
            if (distance > 3) walk(x + (animal.x() - x) * (distance - 3) / distance, z + (animal.z() - z) * (distance - 3) / distance, 0);
            // Two hits with a stone tool, or ten bare-handed.
            ticks += trip.armed() ? 26 : 100;
            game = animal.species();
            kills++;
            // Average drops, rounded down.
            raw += animal.species().equals("cow") || animal.species().equals("pig") ? 2 : 1;
        }

        /** Toward a point, for at most {@code limit} ticks when it is positive. */
        private void walk(double toX, double toZ, int limit) {
            for (int i = 0; limit == 0 || i < limit; i++) {
                double left = Math.hypot(toX - x, toZ - z);
                if (left < 1e-9) return;
                // Navigator keeps a reserve and stops sprinting below 10 food.
                boolean sprint = body.food >= 10;
                double step = Math.min(left, sprint ? Rules.sprint() : Rules.WALK);
                x += (toX - x) * step / left;
                z += (toZ - z) * step / left;
                walked += step;
                ticks++;
                body.tick(sprint ? step * Rules.SPRINT_EXHAUSTION : 0);
            }
        }

        private boolean cook(CookPlan.Choice choice) {
            ticks += choice.planks() * 2 + choice.sticks() * 3;
            switch (choice.station()) {
                case FIELD_FURNACE -> ticks += (choice.craft() ? 9 + Rules.PLACE : 0) + Rules.PLACE + raw * CookPlan.COOK_TICKS + Rules.breakTicks(Rules.FURNACE, 1, true);
                case FIELD_CAMPFIRE -> ticks += (choice.craft() ? 8 + Rules.PLACE : 0) + Rules.PLACE + CookPlan.rounds(raw) * CookPlan.CAMPFIRE_TICKS;
                case HOME, KNOWN -> {
                    walk(0.5, 0.5, 0);
                    ticks += raw * CookPlan.COOK_TICKS;
                }
                case CARRY -> { return false; }
            }
            return true;
        }

        /** Every species that lost an animal still has a wild breeding pair. */
        private boolean pairs() {
            for (var animal : trip.animals()) {
                long before = trip.animals().stream().filter(a -> a.wild() && a.adult() && a.species().equals(animal.species())).count();
                long after = alive.stream().filter(a -> a.wild() && a.adult() && a.species().equals(animal.species())).count();
                if (after < before && after < 2) return false;
            }
            return alive.stream().filter(a -> !a.wild()).count() == trip.animals().stream().filter(a -> !a.wild()).count();
        }

        private double nearest() {
            return trip.animals().stream().filter(a -> a.wild() && trip.animals().stream().filter(b -> b.wild() && b.species().equals(a.species())).count() > 2)
                    .mapToDouble(a -> Math.hypot(a.x() - 0.5, a.z() - 0.5)).min().orElse(0);
        }
    }

    // ---- A day of work ----

    /** One 24,000-tick day for a worker who is never idle, with the meal rule {@code Reflexes} applies to busy workers. */
    static Card run(Shift shift) {
        var body = new Rules.Hunger(20, 5, shift.health());
        var rations = new LinkedHashMap<String, Integer>();
        shift.rations().keySet().stream().sorted().forEach(id -> rations.put(id, shift.rations().get(id)));
        int eaten = 0, wasted = 0, lowest = 20, weak = 0, slow = 0, healed = -1, nextMeal = 0;
        for (int now = 0; now < 24_000; now++) {
            body.tick(shift.exhaustion());
            lowest = Math.min(lowest, body.food);
            if (body.food < 18) weak++;
            if (body.food <= 6) slow++;
            if (healed < 0 && body.health >= 20) healed = now;
            boolean hungry = body.food <= 16 || body.food < 18 && body.health < 20;
            boolean stop = MealPolicy.low(body.food, (float) body.health) || body.food <= 6 || body.health <= 8;
            if (now < nextMeal || !hungry || !stop) continue;
            var pick = rations.keySet().stream().filter(id -> rations.get(id) > 0 && MealPolicy.READY.contains(id)).findFirst().orElse(null);
            nextMeal = now + 20;
            if (pick == null) continue;
            var meal = Rules.food(pick);
            wasted += Math.max(0, body.food + meal.nutrition() - 20);
            body.eat(meal);
            rations.merge(pick, -1, Integer::sum);
            eaten++;
            nextMeal = now + Rules.EAT + 5;
        }
        int unsafe = rations.entrySet().stream().filter(e -> !MealPolicy.READY.contains(e.getKey())).mapToInt(Map.Entry::getValue).sum();
        var card = new Card(shift.id()).planner("meals", eaten, Better.LOWER).model("food_wasted", wasted, Better.LOWER)
                .model("lowest_food", lowest, Better.HIGHER).model("ticks_without_healing", weak, Better.LOWER)
                .model("ticks_without_sprint", slow, Better.LOWER);
        if (shift.health() < 20) card.model("ticks_to_full_health", healed < 0 ? 24_000 : healed, Better.LOWER);
        boolean passed = lowest > 0 && unsafe == shift.unsafe() && body.health >= shift.health();
        return card.end(passed, passed ? "fed" : unsafe != shift.unsafe() ? "ate something unsafe" : "went hungry");
    }
}
