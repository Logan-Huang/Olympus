package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * A long food trip for a hungry player with nothing to eat and nobody nearby to help: walk an
 * outward spiral from home (or straight to where the crew last saw a herd), take one or two wild
 * adults the ordinary hunt allows, cook them on the nearest sensible fire and walk back home.
 * Every animal is seen from the player's own eyes; memory only says where to look.
 */
final class FoodTrip implements Skill {
    private enum Stage { LOOK, TRAVEL, APPROACH, HUNT, COOK, EAT, RETURN, DONE }
    static final int LIMIT = FoodSearch.LIMIT;
    static final int SEARCH_TICKS = 9000;
    static final int BUDGET = 16000;
    static final Set<String> WANTED = Set.of("cow", "pig", "sheep", "chicken", "rabbit");
    private static final Map<Item, String> RECIPES = new LinkedHashMap<>();
    static {
        RECIPES.put(Items.BEEF, "cooked_beef");
        RECIPES.put(Items.PORKCHOP, "cooked_porkchop");
        RECIPES.put(Items.MUTTON, "cooked_mutton");
        RECIPES.put(Items.CHICKEN, "cooked_chicken");
        RECIPES.put(Items.RABBIT, "cooked_rabbit");
    }

    private final Tasks tasks;
    private final Claims claims;
    private final Settlement town;
    private final BlockPos home;
    private final FoodSearch search;
    private final List<int[]> visited = new ArrayList<>();
    private final Map<Integer, Integer> retryAfter = new LinkedHashMap<>();
    private final Set<Integer> seenTogether = new java.util.HashSet<>();
    private int quarry;
    private final Deque<BlockPos> crumbs = new ArrayDeque<>();
    private final Deque<Function<EntityPlayerMPFake, Skill>> steps = new ArrayDeque<>();
    private final CarriedRock carried = new CarriedRock();
    private Stage stage = Stage.LOOK;
    private Skill child;
    private BlockPos homeFurnace, furnace, legTarget, lastBatch;
    private Vec3 last, legStart;
    private double travelled, farthest;
    private int ticks, stageTicks, looks, failures, missed, leads, kills, ate, cooked, returns, nextLook, packWait;
    private int foodBefore = -1, cookedMark, cookedPeak, litWait, placements;
    private Skill packing;
    private float healthBefore;
    private boolean leadLeg, homeCook, fieldFurnace, gaveUp, finished;
    private String station = "none", reason = "", game = "", spared;
    private Map<String, Integer> before;
    private String detail = "setting out to look for game";
    private boolean preparing;

    private final Agent agent;

    FoodTrip(Agent agent, Tasks tasks, Settlement town, BlockPos home, int bearing, boolean clockwise) {
        this.agent = agent;
        this.tasks = tasks;
        this.claims = tasks.claims();
        this.town = town;
        this.home = home.immutable();
        this.search = new FoodSearch(home.getX(), home.getZ(), bearing, clockwise, LIMIT);
    }

    /** Cook an existing haul before setting out. No scouting or hunting.
     * Keep the workbench, a pick and the timber budget for the next shift. */
    static Skill prepare(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement town) {
        if (!p.onGround() || !Farm.ready(p) || p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 13
                || tasks.claims().building(p.blockPosition()) || tasks.claims().inYard(p.blockPosition())
                || p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).limit(3).count() < 3)
            return null;
        var trip = new FoodTrip(agent, tasks, town, p.blockPosition(), 0, true);
        var stock = trip.pack(p);
        if (stock.raw() < 2 || stock.raw() > 6 || !stock.table() || CookPlan.furnace(stock) == null
                || stock.planks() + 4 * stock.logs() - stock.raw() < (Civilization.miner(agent) ? 48 : 12)) return null;
        trip.preparing = true;
        trip.detail = "cooking provisions for the next shift";
        return trip;
    }

    /** The owner's home, else the nearest finished house door, else where the player stands. */
    static BlockPos base(EntityPlayerMPFake p, Settlement town, Initiative.Home home) {
        if (home != null && home.dimension().equals(p.level().dimension().identifier().toString())) return home.position();
        BlockPos best = null;
        for (var entry : town.completed()) {
            try {
                var door = Interior.from(entry).outside();
                if (best == null || door.distSqr(p.blockPosition()) < best.distSqr(p.blockPosition())) best = door;
            } catch (RuntimeException ignored) {
                // A house without a recorded door is not a landmark to walk back to.
            }
        }
        return best != null && best.distSqr(p.blockPosition()) < 160 * 160 ? best : p.blockPosition().immutable();
    }

    static boolean canDepart(EntityPlayerMPFake p) {
        if (!p.onGround() || p.isInLiquid()) return false;
        var terrain = new NavigationTerrain(p, false).onFoot().surfaceTrip();
        return FoodSearch.canLeave(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()), p.getY(), terrain::at);
    }

    static boolean armed(EntityPlayerMPFake p) {
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(ItemTags.AXES) || stack.is(ItemTags.SWORDS)) return true;
        return p.getMainHandItem().is(ItemTags.AXES) || p.getMainHandItem().is(ItemTags.SWORDS);
    }

    private static boolean day(EntityPlayerMPFake p) {
        return Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
    }

    private double fromHome(EntityPlayerMPFake p) {
        return Math.hypot(p.getX() - home.getX() - 0.5, p.getZ() - home.getZ() - 0.5);
    }

    private static Map<String, Integer> stock(EntityPlayerMPFake p) {
        var counts = new LinkedHashMap<String, Integer>();
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) continue;
            String key = stack.is(ItemTags.LOGS) ? "logs" : stack.is(ItemTags.PLANKS) ? "planks" : LiveSnapshot.item(stack);
            counts.merge(key, stack.getCount(), Integer::sum);
        }
        return counts;
    }

    private static int count(Map<String, Integer> stock, String key) { return stock.getOrDefault(key, 0); }

    private void begin(EntityPlayerMPFake p) {
        foodBefore = p.getFoodData().getFoodLevel();
        healthBefore = p.getHealth();
        before = stock(p);
        last = p.position();
        crumbs.push(p.blockPosition().immutable());
        // A household furnace in plain sight from the doorstep is a known station.
        if (p.blockPosition().distSqr(home) <= 12 * 12) homeFurnace = Workshop.visible(p, Blocks.FURNACE);
        if (homeFurnace == null) {
            var seen = claims.vision.locate(p, "furnace", claims);
            if (seen != null && seen.distSqr(home) <= 12 * 12) homeFurnace = seen;
        }
        if (homeFurnace == null) homeFurnace = tasks.furnishings.stove(tasks, p, home, null);
        Olympus.LOG.info("event=food_trip_start agent={} home={} food={} health={} raw={} homeFurnace={} herds={}",
                p.getScoreboardName(), home.toShortString(), foodBefore, p.getHealth(), Hunt.rawMeat(p),
                homeFurnace == null ? "none" : homeFurnace.toShortString(), claims.herds.size());
        if (preparing || Hunt.rawMeat(p) >= HuntEthics.ENOUGH_RAW) beginCook(p);
        else if (Hunt.rawMeat(p) > 0) {
            var pack = pack(p);
            if (homeFurnace != null && CookPlan.fuel(pack, 0) >= 0
                    || pack.furnace() && CookPlan.furnace(pack) != null || pack.campfire()) beginCook(p);
        }
    }

    private void stage(Stage next, String text) {
        stage = next;
        stageTicks = 0;
        detail = text;
    }

    private void stopChild(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (foodBefore < 0) begin(p);
        if (!p.isAlive()) return end(p, false, "did not survive the trip");
        ticks++;
        stageTicks++;
        if (p.onGround() && last != null) {
            double step = Math.hypot(p.getX() - last.x, p.getZ() - last.z);
            if (step < 2) travelled += step;
            last = p.position();
            farthest = Math.max(farthest, fromHome(p));
            if (stage != Stage.RETURN && (crumbs.isEmpty() || crumbs.peek().distSqr(p.blockPosition()) >= 20 * 20)) {
                crumbs.push(p.blockPosition().immutable());
                while (crumbs.size() > 32) crumbs.removeLast();
            }
        }
        // Cooking and the walk home have their own bounded steps. Never abandon a lit fire mid-step.
        if (ticks > BUDGET + 8000 && stage != Stage.DONE) return end(p, false, "the trip took too long");
        if (ticks > BUDGET && (searching() || stage == Stage.HUNT)) giveUp(p, "the trip took too long");
        if (searching()) {
            // A real pickup or a completed meal during a pause can end the search before the next hunt.
            if (ticks % 20 == 0 && p.onGround() && !p.isInLiquid() && MenuActions.canUseMenu(p)
                    && p.containerMenu == p.inventoryMenu
                    && (Provisions.count(p) > 0 || p.getFoodData().getFoodLevel() > foodBefore
                    && !HuntEthics.hungry(p.getFoodData().getFoodLevel(), p.getHealth()))) {
                stopChild(p);
                return afterCooking(p);
            }
            if (ticks > SEARCH_TICKS) giveUp(p, "no game within " + Math.max(search.reached(), (int) farthest) + " blocks");
            else if (p.getHealth() <= 8) giveUp(p, "too hurt to keep hunting");
            else if (stage != Stage.APPROACH && FoodSearch.turnBack(p.getFoodData().getFoodLevel(), ticks))
                giveUp(p, "saving food for the walk back");
            else if (!day(p) && !(armed(p) && p.getFoodData().getFoodLevel() <= 6)) giveUp(p, "night fell");
        }
        return switch (stage) {
            case LOOK -> look(p);
            case TRAVEL -> travel(p);
            case APPROACH -> approach(p);
            case HUNT -> hunt(p);
            case COOK -> cook(p);
            case EAT -> eat(p);
            case RETURN -> homeward(p);
            case DONE -> end(p, ate > 0 || cooked > 0 || p.getFoodData().getFoodLevel() > foodBefore, reason);
        };
    }

    private boolean searching() {
        return stage == Stage.LOOK || stage == Stage.TRAVEL || stage == Stage.APPROACH;
    }

    private void giveUp(EntityPlayerMPFake p, String why) {
        if (gaveUp) return;
        gaveUp = true;
        reason = why;
        stopChild(p);
        Olympus.LOG.info("event=food_trip_give_up agent={} reason={} ticks={} farthest={} kills={}",
                p.getScoreboardName(), why, ticks, Math.round(farthest), kills);
        if (Hunt.rawMeat(p) > 0) beginCook(p);
        else stage(Stage.RETURN, "heading home: " + why);
    }

    // ---- Search ----

    private boolean needMeal(EntityPlayerMPFake p) {
        return kills == 0 && p.getFoodData().getFoodLevel() <= 12
                && Hunt.rawMeat(p) == 0 && Provisions.count(p) == 0;
    }

    private Animal target(EntityPlayerMPFake p, boolean close) {
        var view = HerdSight.look(p, claims, town, HerdSight.RANGE, true, true);
        HerdSight.remember(p, claims, view);
        var counts = HuntEthics.herds(view.candidates());
        var choices = new ArrayList<HuntEthics.Candidate>(view.candidates());
        for (int i = 0; i < choices.size(); i++) {
            var a = view.animals().get(i);
            var c = choices.get(i);
            int count = counts.getOrDefault(c.species(), 0);
            if (count >= 2 && c.wild()) seenTogether.add(a.getId());
            // A pair briefly split by foliage is still a pair. A missed target still counts
            // toward the herd while the walker tries a different approach or another animal.
            if (count == 1 && seenTogether.contains(a.getId()) || retryAfter.getOrDefault(a.getId(), 0) > ticks
                    || close && !withinChase(p, a)) {
                choices.set(i, new HuntEthics.Candidate(c.species(), c.adult(), c.wild(), false, c.distance()));
            }
        }
        int index = HuntEthics.choose(choices, HerdSight.RANGE, needMeal(p));
        if (index >= 0) return view.animals().get(index);
        var kept = HuntEthics.spared(choices, HerdSight.RANGE);
        if (kept != null && !kept.equals(spared)) {
            spared = kept;
            Olympus.LOG.info("event=food_trip_spared agent={} species={} reason=breeding_pair", p.getScoreboardName(), kept);
        }
        return null;
    }

    private Outcome look(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        if (ticks < nextLook) return Outcome.RUNNING;
        nextLook = ticks + 8;
        // Turn and scan in three directions, like anyone looking for a herd.
        double yaw = Math.toRadians(p.getYRot() + 120);
        Survival.inputs(p).lookAt(p.getEyePosition().add(-Math.sin(yaw) * 10, -1, Math.cos(yaw) * 10));
        var target = target(p, false);
        if (target != null && startHunt(p, target)) return Outcome.RUNNING;
        if (++looks < 3) return Outcome.RUNNING;
        looks = 0;
        // One animal is a meal. Don't wander off with raw meat looking for a second.
        if (kills > 0 && Hunt.rawMeat(p) > 0) {
            beginCook(p);
            return Outcome.RUNNING;
        }
        if (leadLeg && legTarget != null && legTarget.distSqr(p.blockPosition()) <= 8 * 8)
            claims.herds.checked(legTarget.getX(), legTarget.getZ(), p.level().getGameTime());
        return nextLeg(p);
    }

    private boolean usable(EntityPlayerMPFake p, int x, int z) {
        var pos = new BlockPos(x, p.getBlockY(), z);
        if (!p.level().getWorldBorder().isWithinBounds(pos) || Protection.blocked(p.level(), pos)
                || claims.inYard(pos) || claims.building(pos)) return false;
        for (var v : visited) if (Math.hypot(v[0] - x, v[1] - z) < 16) return false;
        return true;
    }

    private Outcome nextLeg(EntityPlayerMPFake p) {
        long now = p.level().getGameTime();
        BlockPos target = null;
        while (leads < 4) {
            var lead = claims.herds.lead(p.getBlockX(), p.getBlockZ(), home.getX(), home.getZ(), LIMIT, now,
                    WANTED, visited, needMeal(p));
            if (lead == null) break;
            leads++;
            if (!FoodSearch.inRange(lead, p.getBlockX(), p.getBlockY(), p.getBlockZ())
                    || !usable(p, lead.x(), lead.z())) {
                // Other hunters may be on the right level. Keep the crew's sighting intact.
                visited.add(new int[]{lead.x(), lead.z()});
                continue;
            }
            leadLeg = true;
            target = new BlockPos(lead.x(), lead.y(), lead.z());
            Olympus.LOG.info("event=food_trip_leg agent={} kind=lead species={} to={} fromHome={} adults={}", p.getScoreboardName(),
                    lead.species(), target.toShortString(), Math.round(lead.distance(home.getX(), home.getZ())), lead.count());
            break;
        }
        if (target == null) {
            // An injured resident seeking enough food to heal can look
            // nearby, but should not burn a whole shift circling empty
            // hills. Finish any current chase and follow useful reports.
            if (foodBefore > 12 && ticks >= SEARCH_TICKS / 3) {
                giveUp(p, "no fresh leads for a recovery meal");
                return Outcome.RUNNING;
            }
            var point = search.next((x, z) -> usable(p, x, z));
            if (point == null) {
                giveUp(p, "searched " + search.reached() + " blocks around home");
                return Outcome.RUNNING;
            }
            leadLeg = false;
            target = new BlockPos(point.x(), p.getBlockY(), point.z());
            Olympus.LOG.info("event=food_trip_leg agent={} kind=spiral index={} to={} fromHome={}", p.getScoreboardName(),
                    point.index(), target.toShortString(), point.radius());
        }
        visited.add(new int[]{target.getX(), target.getZ()});
        legTarget = target;
        legStart = p.position();
        var walk = new Walk(target, 3).surveyTrip(p.blockPosition());
        walk.conserveFood();
        child = walk;
        nextLook = ticks + 20;
        stage(Stage.TRAVEL, "looking for game " + Math.round(Math.hypot(target.getX() - home.getX(),
                target.getZ() - home.getZ())) + " blocks from home");
        return Outcome.RUNNING;
    }

    private Outcome travel(EntityPlayerMPFake p) {
        if (ticks >= nextLook && p.onGround() && !p.isInLiquid()) {
            nextLook = ticks + 20;
            var target = target(p, false);
            if (target != null) {
                stopChild(p);
                if (startHunt(p, target)) return Outcome.RUNNING;
                stage(Stage.LOOK, "looking around for game");
                return Outcome.RUNNING;
            }
        }
        boolean there = p.onGround() && !p.isInLiquid()
                && Math.hypot(p.getX() - legTarget.getX() - 0.5, p.getZ() - legTarget.getZ() - 0.5) <= 6;
        var result = there ? Outcome.SUCCESS : child.tick(p);
        if (result == Outcome.RUNNING) return result;
        stopChild(p);
        boolean moved = legStart.distanceTo(p.position()) >= 10;
        if (result == Outcome.FAILED && !moved && ++failures >= 6) {
            giveUp(p, "no way through the country around home");
            return Outcome.RUNNING;
        }
        if (result == Outcome.SUCCESS || moved) failures = 0;
        looks = 0;
        nextLook = ticks;
        stage(Stage.LOOK, "looking around for game");
        return Outcome.RUNNING;
    }

    private static boolean withinChase(EntityPlayerMPFake p, Animal target) {
        return Math.abs(target.getY() - p.getY()) <= 4 && p.distanceToSqr(target) <= 14 * 14;
    }

    private boolean startHunt(EntityPlayerMPFake p, Animal target) {
        quarry = target.getId();
        double distance = p.distanceTo(target);
        if (!withinChase(p, target)) {
            child = new Walk(target.blockPosition(), 3.5);
            legStart = p.position();
            game = Hunt.species(target);
            stage(Stage.APPROACH, "walking toward a " + game);
            nextLook = ticks + 10;
            return true;
        }
        var hunt = Hunt.chase(p, claims, town, target);
        if (hunt == null) {
            if (p.onGround()) retryAfter.put(quarry, ticks + 80);
            return false;
        }
        child = hunt;
        game = Hunt.species(target);
        Olympus.LOG.info("event=food_trip_target agent={} species={} distance={} fromHome={}", p.getScoreboardName(),
                game, Math.round(distance), Math.round(Math.hypot(target.getX() - home.getX(), target.getZ() - home.getZ())));
        stage(Stage.HUNT, "hunting a " + game);
        return true;
    }

    private Outcome approach(EntityPlayerMPFake p) {
        if (ticks >= nextLook) {
            nextLook = ticks + 10;
            var target = p.onGround() ? target(p, true) : null;
            if (target != null) {
                stopChild(p);
                if (startHunt(p, target)) return Outcome.RUNNING;
                // Another hunter may have reserved it between the sighting and the chase.
                looks = 0;
                stage(Stage.LOOK, "checking for another target");
                return Outcome.RUNNING;
            }
        }
        var result = stageTicks > 600 ? Outcome.FAILED : child.tick(p);
        if (result == Outcome.RUNNING) return result;
        if (result == Outcome.FAILED) retryAfter.put(quarry, ticks + 280);
        stopChild(p);
        looks = 0;
        nextLook = ticks;
        stage(Stage.LOOK, "looking around for game");
        return Outcome.RUNNING;
    }

    private Outcome hunt(EntityPlayerMPFake p) {
        var result = child.tick(p);
        if (result == Outcome.RUNNING) return result;
        stopChild(p);
        int raw = Hunt.rawMeat(p);
        if (result == Outcome.SUCCESS) {
            kills++;
            Olympus.LOG.info("event=food_trip_kill agent={} species={} kills={} raw={} fromHome={} ticks={}",
                    p.getScoreboardName(), game, kills, raw, Math.round(fromHome(p)), ticks);
            if (HuntEthics.another(kills, raw)) {
                looks = 0;
                nextLook = ticks + 5;
                stage(Stage.LOOK, "looking for another animal");
            } else beginCook(p);
            return Outcome.RUNNING;
        }
        retryAfter.put(quarry, ticks + 280);
        Olympus.LOG.info("event=food_trip_miss agent={} species={} misses={}", p.getScoreboardName(), game, missed + 1);
        if (++missed >= 4) {
            if (raw > 0) beginCook(p);
            else giveUp(p, "the animals kept getting away");
            return Outcome.RUNNING;
        }
        looks = 0;
        nextLook = ticks + 5;
        stage(Stage.LOOK, "looking around for game");
        return Outcome.RUNNING;
    }

    // ---- Cooking ----

    private CookPlan.Pack pack(EntityPlayerMPFake p) {
        var s = stock(p);
        boolean pickaxe = Excavate.pick(p, Blocks.FURNACE.defaultBlockState()) >= 0;
        return new CookPlan.Pack(Hunt.rawMeat(p), count(s, "logs"), count(s, "planks"), count(s, "stick"),
                count(s, "coal") + count(s, "charcoal"), count(s, "cobblestone") + count(s, "cobbled_deepslate")
                + count(s, "blackstone"), count(s, "crafting_table") > 0, count(s, "furnace") > 0,
                count(s, "campfire") > 0, pickaxe);
    }

    private void beginCook(EntityPlayerMPFake p) {
        stopChild(p);
        steps.clear();
        var pack = pack(p);
        BlockPos known = Workshop.visible(p, Blocks.FURNACE);
        if (known == null) known = claims.vision.locate(p, "furnace", claims);
        if (known != null && homeFurnace != null && known.distSqr(homeFurnace) <= 4) known = null;
        double knownDistance = known == null ? -1 : Math.sqrt(known.distSqr(p.blockPosition()));
        var choice = CookPlan.choose(pack, knownDistance, fromHome(p), homeFurnace != null);
        station = choice.station().name().toLowerCase(java.util.Locale.ROOT);
        Olympus.LOG.info("event=food_trip_cook agent={} station={} raw={} logs={} planks={} coal={} cobble={} known={} home={}",
                p.getScoreboardName(), station, pack.raw(), pack.logs(), pack.planks(), pack.coal(), pack.cobble(),
                Math.round(knownDistance), Math.round(fromHome(p)));
        if (choice.planks() > 0) steps.add(x -> new Craft("planks", choice.planks()));
        switch (choice.station()) {
            case KNOWN -> {
                var at = known;
                steps.add(x -> new Walk(at, 2.5));
                steps.add(x -> {
                    furnace = seesOven(x, at) ? at : Workshop.visible(x, Blocks.FURNACE);
                    return smelt(x);
                });
            }
            case FIELD_FURNACE -> {
                if (choice.craft()) steps.add(x -> Workshop.craft(tasks, x, x.getDirection(), "furnace", 1));
                steps.add(this::placeFurnace);
            }
            case FIELD_CAMPFIRE -> {
                if (choice.sticks() > 0) steps.add(x -> new Craft("sticks", choice.sticks()));
                if (choice.craft()) steps.add(x -> Workshop.craft(tasks, x, x.getDirection(), "campfire", 1));
                steps.add(x -> new FieldCampfire(claims));
            }
            case HOME -> homeCook = true;
            case CARRY -> { }
        }
        if (choice.station() == CookPlan.Station.HOME || choice.station() == CookPlan.Station.CARRY) {
            stage(Stage.RETURN, choice.station() == CookPlan.Station.HOME ? "carrying the meat home to cook"
                    : "carrying the meat home");
            return;
        }
        stage(Stage.COOK, switch (choice.station()) {
            case KNOWN -> "cooking at a furnace on the way";
            case FIELD_FURNACE -> "setting up a field furnace";
            default -> "making a campfire to cook on";
        });
    }

    /** Use the same two visible faces as the ordinary smelting menu. */
    private static boolean seesOven(EntityPlayerMPFake p, BlockPos at) {
        return at != null && Protection.permits(p, at) && (Sight.sees(p, at) || UseBlock.seesFurnaceTop(p, at))
                && p.level().getBlockState(at).is(Blocks.FURNACE);
    }

    /** One batch per kind of raw meat. Smelt can reuse our previous batch's heat.
     * At a new station leave another cook's fire alone. */
    private Skill smelt(EntityPlayerMPFake p) {
        if (!seesOven(p, furnace)) return null;
        for (var entry : RECIPES.entrySet()) {
            int n = p.getInventory().countItem(entry.getKey());
            if (n == 0) continue;
            steps.addFirst(this::smelt);
            if (!furnace.equals(lastBatch) && p.level().getBlockState(furnace).getValue(AbstractFurnaceBlock.LIT)) {
                if (++litWait > 40) {
                    steps.removeFirst();
                    return null;
                }
                return new Pause(20, "waiting for the furnace to go out");
            }
            return tasks.smelt(entry.getValue(), Math.min(n, 16), furnace);
        }
        if (fieldFurnace) steps.addFirst(this::packFurnace);
        return new Pause(1, "cooked");
    }

    /** When the catch fills the pack, merge partial stacks or hold common rock while digging.
     * Never displace a shield, drop cargo, or spend timber to make space. */
    static Skill alcoveSpace(EntityPlayerMPFake p, Tasks tasks, CarriedRock carried) {
        if (p.getInventory().getFreeSlot() >= 0 || !p.onGround()) return null;
        var merge = MineStore.makeRoom(p, tasks, false);
        if (merge != null) return merge;
        if (!p.getOffhandItem().isEmpty() || p.getInventory().countItem(Items.SHIELD) > 0) return null;
        var stack = RationSpace.carry(MenuActions.inventory(p));
        if (stack.count() == 0 || !carried.hold(p, stack.id(), stack.count())) return null;
        return new Pause(1, "holding rock to make room for the alcove");
    }

    /** Opening the alcove may require a head and foot cut before the paid placement. */
    private Skill placeFurnace(EntityPlayerMPFake p) {
        if (furnace != null) {
            fieldFurnace = true;
            // Leave a pickup slot for the portable furnace until it has been packed.
            return smelt(p);
        }
        if (p.getInventory().countItem(Items.FURNACE) == 0 || ++placements > 3) return null;
        // A safe workshop spot may be diagonal. Recheck the exact position
        // of our paid placement on the next step after it succeeds.
        var setup = Workshop.fieldOven(tasks, p);
        if (setup.looks()) placements--;
        furnace = setup.placement();
        steps.addFirst(this::placeFurnace);
        if (setup.action() instanceof Excavate && p.getInventory().getFreeSlot() < 0) {
            var room = alcoveSpace(p, tasks, carried);
            if (room == null) return null;
            steps.addFirst(x -> setup.action());
            return room;
        }
        return setup.action();
    }

    /** A remembered stove may be gone or unreachable. Retry once on the
     * doorstep with the same paid field kit an outdoor hunt would use. */
    private boolean fallback(EntityPlayerMPFake p) {
        if (!station.equals("home") || !home(p) || !Farm.ready(p) || Hunt.rawMeat(p) == 0
                || fieldFurnace || Provisions.count(p) > 0 || CookPlan.furnace(pack(p)) == null) return false;
        homeFurnace = null;
        furnace = null;
        homeCook = false;
        beginCook(p);
        return true;
    }

    private Skill packFurnace(EntityPlayerMPFake p) {
        if (furnace == null) return new Pause(1, "furnace packed");
        if (!Protection.permits(p, furnace) || !Sight.sees(p, furnace) && !UseBlock.seesFurnaceTop(p, furnace))
            return retryPack(p);
        if (!p.level().getBlockState(furnace).is(Blocks.FURNACE)) return new Pause(1, "furnace packed");
        if (packWait == 0 && p.getInventory().getFreeSlot() < 0) {
            var room = alcoveSpace(p, tasks, carried);
            if (room != null) {
                packWait++;
                steps.addFirst(this::packFurnace);
                return room;
            }
        }
        packing = claims.kilns.collect(tasks, p);
        if (packing != null) return packing;
        return retryPack(p);
    }

    private Skill retryPack(EntityPlayerMPFake p) {
        if (++packWait > 30) {
            Olympus.LOG.info("event=food_trip_litter agent={} station=furnace at={}", p.getScoreboardName(),
                    furnace == null ? "unknown" : furnace.toShortString());
            return new Pause(1, "left the field furnace");
        }
        steps.addFirst(this::packFurnace);
        return new Pause(20, "waiting for the furnace to cool");
    }

    private Outcome cook(EntityPlayerMPFake p) {
        if (child == null) {
            if (steps.isEmpty()) return afterCooking(p);
            int rawBefore = Hunt.rawMeat(p);
            cookedPeak = cookedMark = FieldCampfire.cooked(p);
            child = steps.poll().apply(p);
            if (child == null) {
                Olympus.LOG.info("event=food_trip_cook_failed agent={} station={} reason=no_station raw={}",
                        p.getScoreboardName(), station, rawBefore);
                return cookingFailed(p);
            }
            detail = child.detail();
        }
        var result = child.tick(p);
        // The cook may eat on the way back out of the kitchen. Observe the pickup
        // before the next reflex tick, even when the room visit is still running.
        cookedPeak = Math.max(cookedPeak, FieldCampfire.cooked(p));
        if (result == Outcome.RUNNING) return result;
        var finished = child;
        stopChild(p);
        if (result == Outcome.SUCCESS && finished instanceof AtBlock && cookedPeak > cookedMark) lastBatch = furnace;
        cooked += finished instanceof FieldCampfire fire ? fire.cookedCount() : cookedPeak - cookedMark;
        if (finished == packing) {
            packing = null;
            if (result == Outcome.FAILED) {
                child = retryPack(p);
                return Outcome.RUNNING;
            }
            Olympus.LOG.info("event=food_trip_packed agent={} station=furnace", p.getScoreboardName());
            return Outcome.RUNNING;
        }
        if (result == Outcome.FAILED && !(finished instanceof Pause)) {
            Olympus.LOG.info("event=food_trip_cook_failed agent={} station={} step={} reason={}", p.getScoreboardName(),
                    station, finished.skillName(), finished.detail());
            return cookingFailed(p);
        }
        return Outcome.RUNNING;
    }

    /** A missing stove and a rejected menu both leave uncooked meat.
     * Pack any placed stove, then retry once at a remembered home oven. */
    private Outcome cookingFailed(EntityPlayerMPFake p) {
        steps.clear();
        if (fallback(p)) return Outcome.RUNNING;
        if (homeFurnace != null && !station.equals("home")) homeCook = true;
        if (fieldFurnace && furnace != null) steps.add(this::packFurnace);
        return Outcome.RUNNING;
    }

    private Outcome afterCooking(EntityPlayerMPFake p) {
        if (!carried.isEmpty()) carried.restore(p);
        int ready = Provisions.count(p);
        if (ready > 0 && p.getFoodData().getFoodLevel() < 20) {
            stage(Stage.EAT, "eating");
            return Outcome.RUNNING;
        }
        stage(Stage.RETURN, ready > 0 ? "heading home with " + ready + " cooked" : "heading home");
        return Outcome.RUNNING;
    }

    // ---- Eating and the walk home ----

    private Outcome eat(EntityPlayerMPFake p) {
        if (child == null) {
            if (ate >= 4 || !HuntEthics.hungry(p.getFoodData().getFoodLevel(), p.getHealth())
                    || Provisions.count(p) == 0 || stageTicks > 400) {
                stage(home(p) ? Stage.DONE : Stage.RETURN, "heading home");
                return Outcome.RUNNING;
            }
            child = new Meal();
        }
        var result = child.tick(p);
        if (result == Outcome.RUNNING) return result;
        var meal = child;
        stopChild(p);
        if (result == Outcome.SUCCESS) {
            ate++;
            if (!carried.isEmpty()) carried.restore(p);
            Olympus.LOG.info("event=food_trip_meal agent={} detail={} food={}", p.getScoreboardName(), meal.detail(),
                    p.getFoodData().getFoodLevel());
        } else stageTicks = Math.max(stageTicks, 380);
        return Outcome.RUNNING;
    }

    private boolean home(EntityPlayerMPFake p) {
        return fromHome(p) <= 3.5 && Math.abs(p.getY() - home.getY()) <= 3;
    }

    boolean returnedEmpty(EntityPlayerMPFake p) {
        return finished && gaveUp && kills == 0 && cooked == 0 && ate == 0 && home(p);
    }

    private Outcome homeward(EntityPlayerMPFake p) {
        if (home(p)) {
            stopChild(p);
            if (homeCook && Hunt.rawMeat(p) > 0) {
                homeCook = false;
                steps.clear();
                var oven = seesOven(p, homeFurnace) ? homeFurnace : Workshop.visible(p, Blocks.FURNACE);
                var plan = CookPlan.fuel(pack(p), 0);
                if ((oven != null || homeFurnace != null) && plan >= 0) {
                    furnace = oven;
                    station = "home";
                    if (plan > 0) steps.add(x -> new Craft("planks", plan));
                    // A resident can close the front door between sighting
                    // the stove and reaching it. Use the recorded entrance.
                    if (oven == null || oven.equals(homeFurnace)
                            && p.getEyePosition().distanceToSqr(Vec3.atCenterOf(oven)) > 4.3 * 4.3
                            && oven.equals(tasks.furnishings.stove(tasks, p, home, oven)))
                        steps.add(x -> tasks.furnishings.cookAtHome(agent, x, tasks, homeFurnace));
                    else steps.add(this::smelt);
                    stage(Stage.COOK, "cooking at home");
                    return Outcome.RUNNING;
                }
            }
            if (Provisions.count(p) > 0 && ate == 0 && HuntEthics.hungry(p.getFoodData().getFoodLevel(), p.getHealth())) {
                stage(Stage.EAT, "eating at home");
                return Outcome.RUNNING;
            }
            stage(Stage.DONE, "home");
            return Outcome.RUNNING;
        }
        if (child == null) {
            BlockPos goal = home;
            // After a failed direct walk, retrace the way out one remembered landing at a time.
            if (returns > 0) {
                while (!crumbs.isEmpty() && crumbs.peek().distSqr(p.blockPosition()) < 6 * 6) crumbs.pop();
                if (!crumbs.isEmpty() && returns % 2 == 1) goal = crumbs.peek();
            }
            var walk = new Walk(goal, goal == home ? 1.5 : 2.5).homeward();
            walk.conserveFood();
            child = walk;
            detail = Provisions.count(p) > 0 ? "heading home with " + Provisions.count(p) + " cooked" : "heading home";
        }
        var result = child.tick(p);
        if (result == Outcome.RUNNING) return result;
        stopChild(p);
        if (result == Outcome.FAILED && ++returns > 8) return end(p, false, "couldn't find the way home");
        return Outcome.RUNNING;
    }

    private Outcome end(EntityPlayerMPFake p, boolean success, String why) {
        if (finished) return success ? Outcome.SUCCESS : Outcome.FAILED;
        finished = true;
        stopChild(p);
        if (!carried.isEmpty()) carried.restore(p);
        var after = stock(p);
        var used = new StringBuilder();
        for (var entry : before.entrySet()) {
            int lost = entry.getValue() - count(after, entry.getKey());
            if (lost > 0 && !entry.getKey().startsWith("cooked_") && !RECIPES.containsValue(entry.getKey())) {
                if (!used.isEmpty()) used.append(',');
                used.append(entry.getKey()).append(':').append(lost);
            }
        }
        int food = p.getFoodData().getFoodLevel();
        // The pack held no food at the start, so cooked portions not carried home were eaten.
        ate = Math.max(ate, cooked - Provisions.count(p));
        Olympus.LOG.info("event=food_trip_end agent={} result={} ticks={} travelled={} farthest={} kills={} species={} "
                        + "cooked={} ate={} foodBefore={} foodAfter={} healthBefore={} health={} station={} consumed={} "
                        + "spare={} homeDistance={} reason={}",
                p.getScoreboardName(), success ? "fed" : "failed", ticks, Math.round(travelled), Math.round(farthest),
                kills, game.isEmpty() ? "none" : game, cooked, ate, foodBefore, food, healthBefore, p.getHealth(), station,
                used.isEmpty() ? "none" : used, Provisions.count(p), String.format(java.util.Locale.ROOT, "%.1f", fromHome(p)),
                why.isEmpty() ? "none" : why);
        var summary = new StringBuilder();
        if (preparing) summary.append("prepared provisions");
        else if (kills > 0) summary.append("hunted ").append(kills == 1 ? "a " + game : kills + " animals")
                .append(" up to ").append(Math.round(farthest)).append(" blocks out");
        else summary.append("found no game I could take within ").append(Math.round(Math.max(farthest, search.reached())))
                .append(" blocks");
        if (cooked > 0) summary.append(", cooked ").append(cooked).append(station.equals("field_campfire") ? " on a campfire"
                : station.equals("field_furnace") ? " in a field furnace" : " at a furnace");
        if (ate > 0) summary.append(", ate ").append(ate);
        if (Provisions.count(p) > 0) summary.append(", carrying ").append(Provisions.count(p)).append(" home");
        if (!why.isEmpty() && !success) summary.append(" (").append(why).append(')');
        detail = "food trip: " + summary;
        stage = Stage.DONE;
        return success ? Outcome.SUCCESS : Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "foodtrip"; }
    @Override public boolean canResumeAway() { return true; }

    /** Walking, looking and hunting can pause for danger; menus, placements and meals cannot. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        switch (stage) {
            case LOOK -> { return true; }
            case TRAVEL, APPROACH, RETURN -> { return child == null || child.yieldForRetreat(p); }
            case HUNT -> {
                stopChild(p);
                looks = 0;
                nextLook = ticks + 10;
                stage(Stage.LOOK, "looking around for game");
                return true;
            }
            case COOK -> { return child instanceof FieldCampfire || child instanceof Pause ? child.yieldForRetreat(p) : false; }
            default -> { return false; }
        }
    }

    @Override public void stop(EntityPlayerMPFake p) {
        stopChild(p);
        if (!carried.isEmpty()) carried.restore(p);
        if (!finished && foodBefore >= 0) {
            finished = true;
            Olympus.LOG.info("event=food_trip_end agent={} result=stopped ticks={} travelled={} farthest={} kills={} "
                    + "cooked={} ate={} foodBefore={} foodAfter={} station={} stage={}", p.getScoreboardName(), ticks,
                    Math.round(travelled), Math.round(farthest), kills, cooked, ate, foodBefore,
                    p.getFoodData().getFoodLevel(), station, stage.name().toLowerCase(java.util.Locale.ROOT));
        }
    }

    /** A short, input-free wait that a retreat may interrupt. */
    private static final class Pause implements Skill {
        private final int length;
        private final String detail;
        private int ticks;
        Pause(int length, String detail) {
            this.length = length;
            this.detail = detail;
        }
        @Override public Outcome tick(EntityPlayerMPFake p) { return ++ticks >= length ? Outcome.SUCCESS : Outcome.RUNNING; }
        @Override public String detail() { return detail; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }
}
