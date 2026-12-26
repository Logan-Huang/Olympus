package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable only. Single-loaf and off-roster cases let the ordinary planner choose the cook and donor. */
public final class FarFieldKitchenProbe implements SiteLab {
    private final boolean cancel = "cancel".equals(System.getProperty("olympus.test.labCase"));
    private final boolean offRoster = "offRoster".equals(System.getProperty("olympus.test.labCase"));
    private final boolean automatic = "automatic".equals(System.getProperty("olympus.test.labCase"));
    private final boolean single = automatic || "single".equals(System.getProperty("olympus.test.labCase"));
    private final List<Agent> crew = Roster.SLOTS.stream().limit(12).map(slot -> new Agent(slot, slot)).toList();
    private final Agent helper = crew.get(single || offRoster ? 3 : 0), planter = new Agent("Demeter", "Demeter");
    private final Agent patient = new Agent("Apollo", "Apollo");
    private final Agent owner = offRoster ? crew.get(1) : patient;
    private final UUID build = UUID.randomUUID();
    private AgentManager manager;
    private Tasks tasks;
    private SupplyRoster shifts;
    private MealRequests meals;
    private Reflexes reflexes;
    private SchematicBuild house;
    private RiversideGarden.Site plot;
    private EntityPlayerMPFake cook, builder;
    private Method kitchen, deliver;
    private Field enabled;
    private int randomSpeed;
    private UUID walk;
    private MealRun emergency;
    private MealRun ration;
    private int approached;
    private boolean confirmed;
    private UUID food;
    private Skill shift;
    private FieldHelp harvest;
    private int sample;
    private Vec3 last, released, bakeAt, residentLast;
    private boolean claimed;
    private int staged, opened, baked, revoked, arrived, pickup, drops;
    private double far;

    @Override public int limit() { return 4000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        try {
            if (tasks == null) {
                tasks = StockProbe.tasks();
                for (var agent : crew) {
                    command.accept("spawn " + agent.alias());
                    command.accept("mode " + agent.alias() + " manual");
                }
                return false;
            }
            if (cook == null) {
                if (SiteStage.here(server, crew)) stage(server);
                return false;
            }
            return observe(server.getTickCount());
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private void stage(MinecraftServer server) throws ReflectiveOperationException {
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.claims().sites().isEmpty() && tasks.activeCount() == 0
                && tasks.storage().entries().isEmpty() && tasks.settlement.completed().isEmpty()
                && crew.stream().allMatch(a -> SiteStage.player(server, a).getInventory().isEmpty()), "Expected fresh SiteLab");
        server.tickRateManager().setTickRate(100);
        manager = field(Olympus.class, null, "manager");
        if (!single) manager.mode(helper, "civilization");
        manager.mode(patient, "civilization");
        enabled = AgentManager.class.getDeclaredField("planningEnabled");
        var resumes = AgentManager.class.getDeclaredField("planningResumes");
        enabled.setAccessible(true);
        resumes.setAccessible(true);
        staged = server.getTickCount();
        resumes.setInt(manager, staged + limit());
        enabled.setBoolean(manager, single || offRoster);
        meals = field(AgentManager.class, manager, "meals");
        shifts = field(AgentManager.class, manager, "supplyRoster");
        reflexes = field(AgentManager.class, manager, "reflexes");
        if (!single && !offRoster) {
            kitchen = AgentManager.class.getDeclaredMethod("siteKitchen", List.class, Map.class, int.class);
            deliver = AgentManager.class.getDeclaredMethod("deliverMeal", List.class, int.class);
            kitchen.setAccessible(true);
            deliver.setAccessible(true);
        }

        var model = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{1,1,1,1,1,1,1,1,1}, 9, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("far-kitchen.schem", model, List.of(), Map.of());
        house = new SchematicBuild(plan, new BlockPos(96, SiteStage.FLOOR, 32),
                List.of(owner), tasks, null, List.of(), null);
        tasks.claims().reserveYard(house, house.area());
        if (single || offRoster) {
            List<ConstructionJob> orders = field(AgentManager.class, manager, "commissions");
            check(orders.isEmpty() && Civilization.miner(helper), "Expected one commission and a miner outside ReliefScout");
            house.commissioned = true;
            orders.add(house);
        }
        if (single) {
            randomSpeed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
            level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        }
        plot = new RiversideGarden.Site(house.rally().east(84), Direction.EAST, true);
        SiteStage.put(SiteStage.player(server, planter), plot.center().south(8));
        for (int i = -1; i <= 1; i++)
            level.setBlockAndUpdate(plot.center().east(i).below(), Blocks.DIRT_PATH.defaultBlockState());
        int ripe = single ? 3 : 6;
        for (var at : plot.plots()) {
            level.setBlockAndUpdate(at.below(), Blocks.FARMLAND.defaultBlockState());
            level.setBlockAndUpdate(at, ((CropBlock) Blocks.WHEAT).getStateForAge(ripe-- > 0 ? 7 : 0));
        }
        tasks.village.gardenFor(planter).restore(plot.plots().stream()
                .map(at -> new FieldNotes.Point(at.getX(), at.getY(), at.getZ())).toList(), true);
        cook = SiteStage.player(server, helper);
        var start = house.rally().east(6);
        SiteStage.put(cook, offRoster ? start.south(88) : start);
        // The yard-only control has enough food to donate locally but no margin for a long emergency trip.
        if (single && !automatic) cook.getFoodData().setFoodLevel(18);
        SiteStage.give(cook, "crafting_table", 1);
        SiteStage.give(cook, "wheat_seeds", 6);
        builder = SiteStage.player(server, patient);
        // Keep the resident at the reported horizontal offset on level ground to isolate roster eligibility.
        SiteStage.put(builder, offRoster ? house.rally().east().north(4) : house.rally().east(2).south(2));
        SiteStage.give(builder, "spruce_log", 1);
        builder.setHealth(offRoster ? 2.84f : 5);
        builder.getFoodData().setFoodLevel(offRoster ? 7 : 13);
        builder.getFoodData().setSaturation(0);
        if (offRoster) {
            var worker = SiteStage.player(server, owner);
            SiteStage.put(worker, house.rally().west(4));
            SiteStage.give(worker, "spruce_log", 1);
            tasks.start(owner, worker, build, house.member(owner), ignored -> {});
            // Finish an ordinary order while the request ages. From here on the planner owns every decision.
            walk = UUID.randomUUID();
            tasks.start(helper, cook, walk, new Walk(start, 1).surfaceTrip(cook.blockPosition()), result ->
                    approached = result.status().equals("succeeded") ? server.getTickCount() : -1);
        } else tasks.start(patient, builder, build, house.member(patient), ignored -> {});
    }

    private boolean observe(int now) throws ReflectiveOperationException {
        if (now - staged < 10) return false;
        require(now - staged < 3500 && Survival.allowed(helper, cook) && Survival.allowed(patient, builder)
                && house.working(owner) && tasks.current(owner, build)
                && builder.getInventory().countItem(Items.SPRUCE_LOG) == 1, "Lost builder, cargo or time");
        if (offRoster) {
            require(enabled.getBoolean(manager), "Planner stopped");
            require(tasks.claims().sites().contains(house), "Lost active yard");
            require(!house.working(patient) && !house.volunteers(patient), "Resident recruited");
            require(!tasks.busy(patient), "Resident assigned " + tasks.report(patient));
            // Once the real MealRun takes over, RecoverySearch can walk the patient toward the donor.
            if (ration == null) require(KitchenReturn.inBounds(plot.center(), house.rally(), builder.blockPosition()),
                    "Resident left return bounds before ordinary handoff");
        }
        if (arrived != 0) return single && emergency == null ? decision(now) : delivery(now);
        require(reflexes.requestsFood(patient) && builder.getFoodData().getFoodLevel() == (offRoster ? 7 : 13)
                && builder.getInventory().countItem(Items.BREAD) == 0
                && builder.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 0
                && builder.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 0
                && cook.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD) == 0, "Premature ration or lost request");
        if (opened == 0) {
            if (offRoster) {
                require(tasks.current(helper, walk) && MealRun.portions(cook) == 0 && MealRun.portions(builder) == 0,
                        "Approach ended before an overdue request or unexpected food");
                if (!meals.overdue(patient, now)) return false;
                opened = now;
                return false;
            }
            if (single) {
                // Until the ordinary planner has an overdue request, the cook is still off shift.
                require(!tasks.busy(helper) && MealRun.portions(cook) == 0 && Progression.count(cook, Items.WHEAT) == 0,
                        "Unexpected early task or food");
                if (!meals.overdue(patient, now)) return false;
                manager.mode(helper, "civilization");
                opened = now;
                return false;
            }
            require(MealRequests.needs(builder) && MealRun.portions(cook) == 0
                    && cook.getInventory().countItem(Items.WHEAT) == 0
                    && !(boolean) deliver.invoke(manager, List.of(), now), "Expected unanswered request");
            opened = now;
            return false;
        }
        if (food == null) {
            if (!meals.overdue(patient, now)) return false;
            if (offRoster) {
                if (tasks.current(helper, walk)) return false;
                require(approached >= opened, "Unsuccessful initial approach");
                require(house.verified() > 0, "No independent spruce placement");
                require(now - approached <= 120, "No kitchen turn after approach");
                if (!tasks.busy(helper)) return false;
                require(crew.stream().noneMatch(a -> !a.equals(patient) && reflexes.requestsFood(a)),
                        "Competing critical request");
            } else if (single) {
                require(now - opened <= 120, "No automatic kitchen turn");
                if (!tasks.busy(helper)) return false;
                if (!automatic) enabled.setBoolean(manager, false);
            } else require(now - opened == 200 && (boolean) kitchen.invoke(manager, List.of(house), Map.of(helper, cook), now),
                    "No kitchen dispatch");
            shift = tasks.job(helper);
            food = assignment();
            require((shift instanceof KitchenReturn || offRoster && shift instanceof FieldHelp)
                            && shift.skillName().equals("garden") && food != null,
                    "Expected registered far field shift");
            harvest = shift instanceof FieldHelp plain ? plain : field(KitchenReturn.class, shift, "work");
            require(Boolean.TRUE.equals(field(FieldHelp.class, harvest, "stock")), "No second loaf requested");
            if (offRoster) Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen offRoster=true overdue={} approach={} "
                            + "shift={} id={} wrapped={} placed={} resident={} yard={}",
                    opened - staged, approached - staged, now - staged, food, shift instanceof KitchenReturn,
                    house.verified(), builder.blockPosition(), house.rally());
        }
        if (revoked != 0) return stopped(now);
        if (offRoster && !tasks.current(helper, food)) return residentArrival(now);
        if (automatic && !tasks.current(helper, food)) return automaticArrival(now);
        if (single && !automatic && (baked != 0 || !tasks.busy(helper))) return returnOne(now);
        if (tasks.busy(helper)) {
            require(tasks.current(helper, food) && tasks.job(helper) == shift && food.equals(assignment())
                    && shifts.count(SupplyRoster.Duty.FOOD) == 1 && tasks.activeCount() == 2, "Replaced FOOD job");
            if (cook.getStats().getValue(Stats.ITEM_PICKED_UP, Items.WHEAT) > 0
                    && tasks.claims().inUse(cook, plot.center())) claimed = true;
            if (baked == 0) observeRows();
            int loaves = single ? 1 : 2;
            if ((!single || automatic) && baked == 0 && tasks.claims().availableStation(cook, plot.center())
                    && cook.getInventory().countItem(Items.BREAD) == loaves) {
                verifyBake();
                baked = now;
                far = cook.distanceTo(builder);
                bakeAt = last = cook.position();
                require(far > 76 && (offRoster ? MealRun.spare(cook)
                        : automatic ? cook.getFoodData().getFoodLevel() >= 19 && MealRun.lastResort(cook, builder)
                        : !(boolean) deliver.invoke(manager, List.of(), now)), "Unexpected field dispatch or unsafe return");
                Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen baked={} id={} distance={} harvested={} replanted={} bread={}",
                        baked - staged, food, far, 3 * loaves, 3 * loaves, loaves);
            }
            if (baked != 0) {
                require(cook.position().distanceTo(last) < 1.5 && cook.getInventory().countItem(Items.BREAD) == loaves,
                        "Return skipped a step or lost bread");
                last = cook.position();
                if (cancel && far - cook.distanceTo(builder) >= 6 && cook.onGround()) {
                    require(cook.distanceTo(builder) > 70, "Too late to invalidate the walk");
                    released = cook.position();
                    revoked = now;
                    tasks.claims().releaseYard(house);
                }
            }
            return false;
        }
        require(!cancel && tasks.report(helper).startsWith("succeeded "), "Ordinary return did not succeed");
        require(shifts.count(SupplyRoster.Duty.FOOD) == 0 && assignment() == null, "Unreleased FOOD assignment");
        verifyReturn(now);
        arrived = now;
        require((boolean) deliver.invoke(manager, List.of(), now) && tasks.job(helper) instanceof MealRun
                && !tasks.current(helper, food), "No separate ordinary delivery");
        Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen arrived={} distance={} held=2 received=0",
                arrived - staged, cook.distanceTo(builder));
        return false;
    }

    private void verifyReturn(int now) {
        require(baked > 0 && now > baked && now - baked < 900 && shift.detail().equals("back in range with bread"),
                "Paid two loaves but no completed return");
        var yard = Vec3.atBottomCenterOf(house.rally());
        require(cook.position().distanceTo(last) < 1.5 && cook.position().distanceToSqr(yard) < bakeAt.distanceToSqr(yard),
                "Skipped a return step or no progress toward yard");
        // Both players can move. There is no minimum separation on the first grounded step in range.
        require(cook.onGround(), "Airborne at release");
        require(KitchenReturn.nearby(cook.position(), builder.position(), false) && far - cook.distanceTo(builder) > 12,
                "Released outside ordinary range or no approach");
        require(cook.getInventory().countItem(Items.BREAD) == 2, "Lost bread on return");
    }

    /** A bare FieldHelp can finish on the tick it packs the bench. Account for the bake before testing return. */
    private boolean residentArrival(int now) {
        require(assignment() == null && shifts.count(SupplyRoster.Duty.FOOD) == 0
                && tasks.claims().availableStation(cook, plot.center()), "Unreleased field or FOOD assignment");
        verifyBake();
        require(Progression.count(cook, Items.BREAD) == 2 && MealRun.spare(cook), "No paid surplus for resident");
        Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen offRoster=true ended={} wrapped={} harvested=6 "
                        + "replanted=6 paid=2 distance={} received=0 detail={}",
                now - staged, shift instanceof KitchenReturn, cook.distanceTo(builder), shift.detail());
        verifyReturn(now);
        arrived = now;
        return delivery(now);
    }

    /** The planner may start the emergency run in the very tick that releases FOOD. */
    private boolean automaticArrival(int now) throws IllegalAccessException {
        require(walk == null && baked != 0 && now > baked && now - baked < 900 && enabled.getBoolean(manager),
                "Missing automatic walk or planner turn");
        require(shift.detail().equals("back in range with bread") && assignment() == null
                && shifts.count(SupplyRoster.Duty.FOOD) == 0 && tasks.claims().availableStation(cook, plot.center()),
                "Unfinished FOOD shift or unreleased field");
        require(!house.volunteers(helper) && tasks.claims().sites().contains(house) && house.active(),
                "Unexpected recruitment or lost yard");
        // The first grounded step in range can land well inside 32. The patient can move too.
        require(cook.position().distanceTo(last) < 1.5 && cook.onGround() && cook.distanceToSqr(builder) <= 32 * 32
                && Math.abs(cook.getY() - builder.getY()) <= 10, "Skipped step or released outside emergency range");
        require(cook.getFoodData().getFoodLevel() >= 18 && cook.getHealth() >= 16
                && Progression.count(cook, Items.BREAD) == 1 && MealRun.portions(cook) == 1
                && meals.overdue(patient, now) && MealRun.lastResort(cook, builder), "Lost emergency eligibility or bread");
        arrived = now;
        Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen automatic=true arrived={} foodEnded={} distance={} held=1 received=0",
                now - staged, food, cook.distanceTo(builder));
        return decision(now);
    }

    /** The single control isolates only the yard decision, with a fixture walk instead of an emergency trip. */
    private boolean returnOne(int now) throws IllegalAccessException {
        require(assignment() == null && shifts.count(SupplyRoster.Duty.FOOD) == 0
                && tasks.claims().availableStation(cook, plot.center()) && Progression.count(cook, Items.BREAD) == 1,
                "Expected one real loaf and a released aisle");
        if (baked == 0) {
            verifyBake();
            require(tasks.report(helper).startsWith("succeeded ") && cook.distanceTo(builder) > 76
                    && cook.getFoodData().getFoodLevel() == 18,
                    "Expected successful single bake at the far field");
            baked = now;
            last = cook.position();
            walk = UUID.randomUUID();
            var yard = house.rally().east(10);
            tasks.start(helper, cook, walk, new JobSteps() {
                private boolean aisle, home;
                @Override String name() { return "walking back from the kitchen"; }
                @Override Skill next(EntityPlayerMPFake p) {
                    if (!aisle) {
                        aisle = true;
                        var exit = harvest.leave(p, yard);
                        if (exit != null) return exit;
                    }
                    if (home) return null;
                    home = true;
                    return new Walk(yard, 1).surfaceHome(p.blockPosition());
                }
            }, ignored -> {});
            Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen single=true baked={} foodEnded={} distance={} harvested=3 replanted=3 paid=1",
                    now - staged, food, cook.distanceTo(builder));
            return false;
        }
        require(cook.position().distanceTo(last) < 1.5 && now - baked <= 1000, "Skipped or stalled return");
        last = cook.position();
        if (tasks.busy(helper)) {
            require(tasks.current(helper, walk), "Replaced return walk");
            return false;
        }
        var offers = CrewBalance.round(List.of(house), Map.of(helper, cook), now, a -> !tasks.busy(a));
        require(tasks.report(helper).startsWith("succeeded ") && tasks.activeCount() == 1 && cook.onGround()
                && Farm.ready(cook) && Protection.permits(cook, cook.blockPosition()) && reflexes.state(helper).isEmpty()
                && house.away(cook.blockPosition()) <= 16 && !house.volunteers(helper)
                && offers.getOrDefault(helper, List.of()).contains(house)
                && cook.distanceTo(builder) <= 32 && Math.abs(cook.getY() - builder.getY()) <= 10
                && cook.getHealth() >= 16 && cook.getFoodData().getFoodLevel() >= 18 && MealRun.portions(cook) == 1
                && !MealRun.spare(cook) && reflexes.requestsFood(patient) && !builder.isInvisibleTo(cook)
                && MealRun.lastResort(cook, builder) && meals.overdue(patient, now) && meals.canBring(helper, patient, now)
                && MenuActions.hasRoom(builder, Items.BREAD.getDefaultInstance()), "Missing emergency or competing offer");
        arrived = now;
        enabled.setBoolean(manager, true);
        Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen single=true arrived={} distance={} offer=true held=1 received=0",
                now - staged, cook.distanceTo(builder));
        return false;
    }

    private boolean decision(int now) throws IllegalAccessException {
        require(now - arrived <= 120 && !house.volunteers(helper), "No emergency turn before construction");
        if (!tasks.busy(helper)) return false;
        require(tasks.job(helper) instanceof MealRun run && Boolean.TRUE.equals(field(MealRun.class, run, "emergency"))
                && assignment() == null && !tasks.current(helper, food) && (walk == null || !tasks.current(helper, walk)),
                "Expected separate emergency delivery");
        emergency = (MealRun) tasks.job(helper);
        Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen single=true emergency={} wait={} recruited=false",
                now - staged, now - arrived);
        // Observe the receipt and consumption before another free turn can replace the completion report.
        enabled.setBoolean(manager, false);
        return false;
    }

    private UUID assignment() {
        Map<Agent, ?> assignments = field(SupplyRoster.class, shifts, "assignments");
        var entry = assignments.get(helper);
        if (entry == null) return null;
        require(field(entry.getClass(), entry, "duty") == SupplyRoster.Duty.FOOD, "Wrong duty");
        return field(entry.getClass(), entry, "id");
    }

    /** One sample after each pickup and one on reaching the aisle if the batch was obscured. */
    private void observeRows() {
        int cut = field(FieldHelp.class, harvest, "harvested");
        if (cut < 3 || cut >= 6 || harvest.baking()) return;
        boolean centered = cook.position().distanceToSqr(Vec3.atBottomCenterOf(plot.center())) <= .25 * .25;
        int mark = cut * 2 + (centered ? 1 : 0);
        if (sample >= mark) return;
        sample = mark;
        Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen cut={} wheat={} seeds={} feet={} centered={} path={} ripe={}",
                cut, Progression.count(cook, Items.WHEAT), RiversideGarden.seeds(cook), cook.position(), centered,
                plot.established(cook, tasks.claims()), FieldHelp.visible(cook, plot, tasks.claims()).ripe());
    }

    private void verifyBake() {
        var stats = cook.getStats();
        var bag = cook.getInventory();
        int loaves = single ? 1 : 2;
        require(claimed && stats.getValue(Stats.BLOCK_MINED, Blocks.WHEAT) == 3 * loaves
                && stats.getValue(Stats.ITEM_PICKED_UP, Items.WHEAT) == 3 * loaves
                && stats.getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS) == 3 * loaves
                && plot.plots().stream().allMatch(at -> cook.level().getBlockState(at).is(Blocks.WHEAT))
                && bag.countItem(Items.WHEAT) == 0 && stats.getValue(Stats.ITEM_CRAFTED, Items.BREAD) == loaves
                && stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) == 1
                && stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == 1
                && bag.countItem(Items.CRAFTING_TABLE) == 1 && cook.containerMenu == cook.inventoryMenu,
                "Unpaid bread or missing bench");
    }

    private boolean stopped(int now) {
        require(!tasks.busy(helper) && tasks.report(helper).startsWith("failed ")
                && assignment() == null && shifts.count(SupplyRoster.Duty.FOOD) == 0
                && tasks.claims().availableStation(cook, plot.center()) && cook.position().distanceTo(released) < 1.5
                && cook.getInventory().countItem(Items.BREAD) == 2 && meals.overdue(patient, now)
                && meals.ready(patient, now, true),
                "Invalidated return kept walking, claimed a meal or lost cargo");
        if (now - revoked < 15) return false;
        require(cook.getDeltaMovement().horizontalDistance() < .01, "Inputs still moving");
        Olympus.LOG.info("LAB_RESULT scene=farFieldKitchen cancel=true ticks={} held=2 delivered=0 spruce=1", now - staged);
        tasks.cancel(patient, builder);
        return true;
    }

    private boolean paired() {
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        var state = states.get(patient);
        if (state == null) return false;
        RecoverySearch search = field(state.getClass(), state, "search");
        RationMeeting plan = field(MealRun.class, ration, "meeting");
        return plan != null && field(RecoverySearch.class, search, "helper") == cook
                && field(RecoverySearch.class, search, "plan") == plan;
    }

    private boolean delivery(int now) {
        if (offRoster && ration == null) {
            require(now - arrived <= 120 && !house.volunteers(helper), "No ordinary donation turn after return");
            if (!tasks.busy(helper)) return false;
            require(tasks.job(helper) instanceof MealRun run && field(MealRun.class, run, "teammate") == builder
                    && Boolean.FALSE.equals(field(MealRun.class, run, "emergency"))
                    && Boolean.FALSE.equals(field(MealRun.class, run, "relief")), "Expected ordinary resident handoff");
            ration = (MealRun) tasks.job(helper);
            require(tasks.assigned(helper, ration) && assignment() == null && !tasks.current(helper, food) && paired(),
                    "Missing transfer from FOOD to the resident's own MealRun");
            require(reflexes.requestsFood(patient) && meals.overdue(patient, now) && MealRun.spare(cook)
                    && KitchenReturn.nearby(cook.position(), builder.position(), false)
                    && MenuActions.hasRoom(builder, Items.BREAD.getDefaultInstance()), "Ineligible ordinary dispatch");
            residentLast = builder.position();
            last = cook.position();
            Olympus.LOG.info("LAB_PROGRESS scene=farFieldKitchen offRoster=true handoff={} distance={} resident={} paired=true",
                    now - staged, cook.distanceTo(builder), residentLast);
        }
        if (single) require(!house.volunteers(helper) && (!tasks.busy(helper) || tasks.assigned(helper, emergency)),
                "Emergency handoff was replaced");
        int thrown = cook.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD);
        int returned = cook.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD);
        if (thrown != drops) {
            require(thrown == drops + 1 && thrown <= 2 && returned == drops && pickup == 0, "Unfunded repeat toss");
            drops = thrown;
        }
        if (pickup == 0 && builder.getInventory().countItem(Items.BREAD) == 1) pickup = now;
        var stats = builder.getStats();
        if (offRoster) {
            // Planning stays on. Another order can replace the completion report before the meal is eaten.
            if (!confirmed) {
                require(builder.position().distanceTo(residentLast) < 1.5 && cook.position().distanceTo(last) < 1.5,
                        "Skipped a meeting step");
                residentLast = builder.position();
                last = cook.position();
                if (tasks.assigned(helper, ration)) {
                    require(paired(), "Lost coordinated resident handoff");
                    return false;
                }
                MealRun.Receipt before = field(MealRun.class, ration, "before");
                var after = new MealRun.Receipt(Progression.count(cook, Items.BREAD), Progression.count(builder, Items.BREAD),
                        returned, stats.getValue(Stats.ITEM_PICKED_UP, Items.BREAD));
                require(before != null && before.delivered(after) && meals.canBring(helper, patient, now),
                        "Ordinary delivery ended without a confirmed receipt");
                confirmed = true;
            }
        } else {
            if (tasks.busy(helper)) return false;
            require(tasks.report(helper).startsWith("succeeded "), "Delivery failed");
        }
        if (stats.getValue(Stats.ITEM_USED, Items.BREAD) == 0) return false;
        require(pickup > arrived && now > pickup && stats.getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 1
                && stats.getValue(Stats.ITEM_USED, Items.BREAD) == 1 && builder.getInventory().countItem(Items.BREAD) == 0
                && builder.getFoodData().getFoodLevel() > (offRoster ? 7 : 13) && drops - returned == 1
                && cook.getInventory().countItem(Items.BREAD) == (single ? 0 : 1)
                && cook.getInventory().countItem(Items.CRAFTING_TABLE) == 1,
                "Missing receipt, meal or reserve");
        if (offRoster) {
            Olympus.LOG.info("LAB_RESULT scene=farFieldKitchen offRoster=true ticks={} arrived={} drops={} returned={} "
                            + "pickup={} eaten=1 held=1 spruce=1 placed={}",
                    now - staged, arrived - staged, drops, returned, pickup - staged, house.verified());
            return true;
        }
        Olympus.LOG.info("LAB_RESULT scene=farFieldKitchen cancel=false ticks={} drops={} returned={} pickup={} eaten=1 held={} spruce=1 single={} automatic={}",
                now - staged, drops, returned, pickup - staged, single ? 0 : 1, single, automatic);
        if (single) {
            List<ConstructionJob> orders = field(AgentManager.class, manager, "commissions");
            orders.remove(house);
            cook.level().getGameRules().set(GameRules.RANDOM_TICK_SPEED, randomSpeed, cook.level().getServer());
        }
        tasks.cancel(patient, builder);
        tasks.claims().releaseYard(house);
        return true;
    }

    private void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason + " job=" + tasks.report(helper) + " at=" + cook.position()
                + " grounded=" + cook.onGround() + " patient=" + builder.position() + " handoff=" + (ration != null)
                + " distance=" + cook.distanceTo(builder) + " field=" + plot.center() + " claimed=" + claimed
                + " cut=" + cook.getStats().getValue(Stats.BLOCK_MINED, Blocks.WHEAT)
                + " picked=" + cook.getStats().getValue(Stats.ITEM_PICKED_UP, Items.WHEAT)
                + " replanted=" + cook.getStats().getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS)
                + " bread=" + cook.getInventory().countItem(Items.BREAD) + " builder=" + reflexes.state(patient)
                + " caught=" + builder.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD)
                + " food=" + builder.getFoodData().getFoodLevel() + " revoked=" + revoked);
    }
}
