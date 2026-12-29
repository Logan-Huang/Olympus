package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. The only difference in vacancy is a normal stop of the other core builder
 * during the paid field shift. Neither the replacement nor the meal decision is invoked here. */
public final class KitchenVacancyProbe implements SiteLab {
    private static final Agent PATIENT = new Agent("Apollo", "Apollo");
    private static final Agent COOK = new Agent("Hephaestus", "Hephaestus");
    private static final Agent PRIOR = new Agent("Athena", "Athena");
    private static final Agent PLANTER = new Agent("Demeter", "Demeter");
    private final List<Agent> crew = Roster.SLOTS.stream().limit(12).map(s -> new Agent(s, s)).toList();
    private final String scene = System.getProperty("olympus.test.labCase", "control");
    private final boolean eco = scene.equals("ecoControl") || scene.equals("ecoVacancy");
    private final boolean vacancy = scene.equals("vacancy") || scene.equals("ecoVacancy");
    private final UUID build = UUID.randomUUID(), prior = UUID.randomUUID(), approach = UUID.randomUUID();
    private AgentManager manager;
    private Tasks tasks;
    private SupplyRoster shifts;
    private MealRequests meals;
    private Reflexes reflexes;
    private EntityPlayerMPFake cook, patient;
    private SchematicBuild site;
    private RiversideGarden.Site plot;
    private KitchenReturn shift;
    private UUID food;
    private MealRun delivery;
    private Vec3 bakeAt, last;
    private boolean claimed, confirmed;
    private int start, reached, stopped, due, aged, crafted, baked, arrived, sent, picked;
    private int intervening;

    @Override public int limit() { return 4000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(eco || vacancy || scene.equals("control"), "Use control, vacancy, ecoControl or ecoVacancy");
            tasks = StockProbe.tasks();
            for (var a : crew) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            return false;
        }
        if (cook == null) {
            if (SiteStage.here(server, crew)) stage(server);
            return false;
        }
        int now = server.getTickCount();
        if (now - start < 10) return false;
        require(now - start < 3500 && Survival.allowed(COOK, cook) && Survival.allowed(PATIENT, patient)
                && site.working(PATIENT) && tasks.current(PATIENT, build) && tasks.claims().sites().contains(site)
                && patient.getInventory().countItem(Items.SPRUCE_LOG) == 1, "Lost order, patient stock or time");
        if (delivery != null) return receipt(now);
        require(reflexes.requestsFood(PATIENT) && patient.getHealth() == 1 && patient.getFoodData().getFoodLevel() == 0
                && patient.getInventory().countItem(Items.BREAD) == 0
                && patient.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 0
                && patient.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 0
                && cook.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD) == 0, "Premature meal or lost request");
        if (food == null) {
            if (tasks.current(COOK, approach)) return false;
            require(reached > start && now - reached <= 120 && meals.overdue(PATIENT, now)
                    && MealRun.portions(cook) == 0, "Unexercised approach or request");
            if (!tasks.busy(COOK)) return false;
            food = assignment();
            require(food != null && tasks.current(COOK, food) && tasks.job(COOK) instanceof KitchenReturn
                    && site.verified() > 0 && tasks.current(PRIOR, prior) && site.working(PRIOR)
                    && site.vacancies.isEmpty(), "Missing real FOOD shift or prior builder");
            shift = (KitchenReturn) tasks.job(COOK);
            if (eco) require(manager.performance.active() == Performance.ECO && now % 100 == 0,
                    "Kitchen did not start on an Eco planning turn");
            if (vacancy) {
                // The existing job callback must create and age the vacancy itself.
                manager.stop(PRIOR);
                stopped = now;
                due = site.vacancies.getOrDefault(PRIOR, -1);
                require(!tasks.busy(PRIOR) && !site.working(PRIOR) && due == now + 40
                        && site.vacancy(now) == null, "Stop did not open a delayed core vacancy");
                require(HomeStoreProbe.archive().sites().stream().anyMatch(site::matches), "Missing site receipt on stop");
            }
            Olympus.LOG.info("LAB_PROGRESS scene=kitchenVacancy case={} shift={} now={} placed={} stop={} due={}",
                    scene, food, now, site.verified(), stopped, due);
        }
        if (tasks.current(COOK, food)) {
            require(tasks.job(COOK) == shift && food.equals(assignment()) && shifts.count(SupplyRoster.Duty.FOOD) == 1
                    && !site.working(COOK) && !site.volunteers(COOK), "Lost kitchen ownership");
            if (vacancy) {
                require(site.vacancies.getOrDefault(PRIOR, -1) == due && (now < due ? site.vacancy(now) == null
                        : PRIOR.equals(site.vacancy(now))), "Vacancy did not persist or age normally");
                if (now >= due && aged == 0 && now % 20 == 0) {
                    require(site.accepts(PRIOR, COOK) && site.approaches.ready(COOK, now), "Cook cannot fill vacancy");
                    aged = now;
                }
            } else require(site.vacancies.isEmpty() && site.working(PRIOR), "Unexpected control vacancy");
            if (cook.getStats().getValue(Stats.ITEM_PICKED_UP, Items.WHEAT) > 0
                    && tasks.claims().inUse(cook, plot.center())) claimed = true;
            if (crafted == 0 && cook.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD) > 0) firstCraft(now);
            if (baked == 0 && bread() == 1 && tasks.claims().availableStation(cook, plot.center())) verifyBake(now);
            if (crafted != 0) follow();
            return false;
        }
        return decide(now);
    }

    private void stage(MinecraftServer server) {
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty()
                && tasks.storage().entries().isEmpty() && tasks.settlement.completed().isEmpty()
                && crew.stream().allMatch(a -> SiteStage.player(server, a).getInventory().isEmpty()), "Expected fresh SiteLab");
        server.setDifficulty(Difficulty.NORMAL, true);
        server.tickRateManager().setTickRate(100);
        level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        // Keep exactly three ripe stalks throughout the initial walk, as in FarFieldKitchenProbe.
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        manager = field(Olympus.class, null, "manager");
        manager.profile(eco ? "eco" : "balanced");
        manager.mode(PATIENT, "civilization");
        manager.mode(COOK, "civilization");
        shifts = field(AgentManager.class, manager, "supplyRoster");
        meals = field(AgentManager.class, manager, "meals");
        reflexes = field(AgentManager.class, manager, "reflexes");
        start = server.getTickCount();
        var model = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{1,1,1,1,1,1,1,1,1}, 9, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("kitchen-vacancy.schem", model, List.of(), Map.of());
        // The disposable server owns and closes the archive used by finished() on cancellation.
        var archive = HomeStoreProbe.archive();
        check(archive.sites().isEmpty(), "Expected a fresh site archive");
        site = new SchematicBuild(plan, new BlockPos(96, SiteStage.FLOOR, 32),
                List.of(PATIENT, PRIOR), tasks, archive, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        List<ConstructionJob> orders = field(AgentManager.class, manager, "commissions");
        check(orders.isEmpty() && Civilization.miner(COOK), "Expected one commission and a miner outside ReliefScout");
        site.commissioned = true;
        orders.add(site);
        // Add five blocks each way to put the observed return between Eco planning rounds.
        plot = new RiversideGarden.Site(site.rally().east(eco ? 89 : 84), Direction.EAST, true);
        SiteStage.put(SiteStage.player(server, PLANTER), plot.center().south(8));
        for (int i = -1; i <= 1; i++)
            level.setBlockAndUpdate(plot.center().east(i).below(), Blocks.DIRT_PATH.defaultBlockState());
        int ripe = 3;
        for (var at : plot.plots()) {
            level.setBlockAndUpdate(at.below(), Blocks.FARMLAND.defaultBlockState());
            level.setBlockAndUpdate(at, ((CropBlock) Blocks.WHEAT).getStateForAge(ripe-- > 0 ? 7 : 0));
        }
        tasks.village.gardenFor(PLANTER).restore(plot.plots().stream()
                .map(at -> new FieldNotes.Point(at.getX(), at.getY(), at.getZ())).toList(), true);
        patient = SiteStage.player(server, PATIENT);
        SiteStage.put(patient, site.rally().east(2).south(2));
        // The flat world's grass gives a starving patient a succession of 6-12 block forage
        // leads. Pave that first search radius in both arms. All approaches stay open.
        var paving = patient.blockPosition().below();
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++)
            if (x * x + z * z <= 144) level.setBlock(paving.offset(x, 0, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
        SiteStage.give(patient, "spruce_log", 1);
        patient.setHealth(1);
        patient.getFoodData().setFoodLevel(0);
        patient.getFoodData().setSaturation(0);
        tasks.start(PATIENT, patient, build, site.member(PATIENT), site::finished);
        var worker = SiteStage.player(server, PRIOR);
        SiteStage.put(worker, site.rally().west(4));
        SiteStage.give(worker, "spruce_log", 1);
        tasks.start(PRIOR, worker, prior, site.member(PRIOR), site::finished);
        // A real initial walk lets the ordinary request age without manufacturing an overdue timestamp.
        cook = SiteStage.player(server, COOK);
        var end = site.rally().east(6);
        // Eco first registers the patient's request on a 100-tick round. Age it by walking.
        SiteStage.put(cook, end.south(eco ? 104 : 88));
        SiteStage.give(cook, "crafting_table", 1);
        SiteStage.give(cook, "wheat_seeds", 6);
        tasks.start(COOK, cook, approach, new Walk(end, 1).surfaceTrip(cook.blockPosition()),
                result -> reached = result.status().equals("succeeded") ? server.getTickCount() : -1);
    }

    // The patient can forage independently. Measure the first craft from the fixed rally,
    // before the cook cuts the workbench and releases the aisle.
    private void firstCraft(int now) {
        crafted = now;
        bakeAt = last = cook.position();
        double far = yardDistance(bakeAt);
        Olympus.LOG.info("LAB_PROGRESS scene=kitchenVacancy case={} crafted={} cook={} patient={} yard={} "
                        + "fromYard={} fromPatient={} fromPlot={} held={}",
                scene, crafted, bakeAt, patient.position(), site.rally(), far, cook.distanceTo(patient),
                bakeAt.distanceTo(Vec3.atBottomCenterOf(plot.center())), bread());
        require(far > 76, "First craft too close to the yard");
        require(!KitchenReturn.nearby(bakeAt, patient.position(), true), "Already inside handoff range at craft");
    }

    private double yardDistance(Vec3 pos) { return pos.distanceTo(Vec3.atBottomCenterOf(site.rally())); }

    private void verifyBake(int now) {
        var stats = cook.getStats();
        int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.WHEAT);
        int pickedUp = stats.getValue(Stats.ITEM_PICKED_UP, Items.WHEAT);
        int planted = stats.getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS);
        long rows = plot.plots().stream().filter(pos -> cook.level().getBlockState(pos).is(Blocks.WHEAT)).count();
        int wheat = cook.getInventory().countItem(Items.WHEAT);
        int loaves = stats.getValue(Stats.ITEM_CRAFTED, Items.BREAD);
        int placed = stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE);
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE);
        int tables = cook.getInventory().countItem(Items.CRAFTING_TABLE);
        boolean closed = cook.containerMenu == cook.inventoryMenu;
        boolean eligible = MealRun.lastResort(cook, patient);
        Olympus.LOG.info("LAB_PROGRESS scene=kitchenVacancy case={} packed={} aged={} crafted={} claimed={} "
                        + "cut={} pickup={} replanted={} rows={}/{} wheat={} loaves={} placed={} mined={} tables={} "
                        + "closed={} food={} hp={} eligible={} patient={} fromPatient={} fromYard={}",
                scene, now, aged, crafted, claimed, cut, pickedUp, planted, rows, plot.plots().size(), wheat, loaves,
                placed, mined, tables, closed, cook.getFoodData().getFoodLevel(), cook.getHealth(), eligible,
                patient.position(), cook.distanceTo(patient), yardDistance(cook.position()));
        require(crafted > 0 && loaves == 1 && wheat == 0, "Missing single paid craft");
        require(claimed && cut == 3 && pickedUp == 3, "Missing claimed harvest or wheat pickup");
        require(planted == 3 && rows == plot.plots().size(), "Incomplete replant");
        require(placed == 1 && mined == 1 && tables == 1 && closed, "Unrecovered bench or open menu");
        require(cook.getFoodData().getFoodLevel() >= 19 && eligible, "Missing emergency return margin");
        baked = now;
    }

    private void follow() {
        require(cook.position().distanceTo(last) < 1.5, "Skipped a step after crafting");
        if (baked != 0) require(bread() == 1, "Lost bread after packing");
        last = cook.position();
    }

    private boolean decide(int now) {
        boolean released = tasks.claims().availableStation(cook, plot.center());
        if (baked == 0 || !shift.detail().equals("back in range with bread")) {
            var here = cook.blockPosition();
            var there = patient.blockPosition();
            var yard = site.rally();
            Olympus.LOG.info("LAB_PROGRESS scene=kitchenVacancy case={} interrupted={} shift={} job={} released={} "
                            + "cook={} patient={} patientYardSq={} inBounds={} nearby={} grounded={} ready={} "
                            + "hp={} food={} held={} lastResort={} requested={} overdue={} canBring={} member={} "
                            + "visible={} room={} cookAllowed={} yardAllowed={} recipientAllowed={} patientAllowed={}",
                    scene, now, shift.detail(), tasks.report(COOK), released, cook.position(), patient.position(),
                    there.distSqr(yard), KitchenReturn.inBounds(here, yard, there),
                    KitchenReturn.nearby(cook.position(), patient.position(), true), cook.onGround(), Farm.ready(cook),
                    cook.getHealth(), cook.getFoodData().getFoodLevel(), bread(), MealRun.lastResort(cook, patient),
                    reflexes.requestsFood(PATIENT), meals.overdue(PATIENT, now), meals.canBring(COOK, PATIENT, now),
                    site.working(PATIENT), !patient.isInvisibleTo(cook), MenuActions.hasRoom(patient, Items.BREAD.getDefaultInstance()),
                    Protection.permits(cook, here), Protection.permits(cook, yard),
                    Protection.permits(cook, there), Protection.permits(patient, there));
            // A refused departure can release the bench and finish FOOD in the very same tick.
            if (baked == 0 && released && bread() == 1) verifyBake(now);
        }
        require(baked != 0 && now > baked && now - baked < 900 && shift.detail().equals("back in range with bread")
                && assignment() == null && shifts.count(SupplyRoster.Duty.FOOD) == 0 && released, "Incomplete physical return");
        follow();
        if (arrived == 0) {
            arrived = now;
            double gain = yardDistance(bakeAt) - yardDistance(cook.position());
            Olympus.LOG.info("LAB_PROGRESS scene=kitchenVacancy case={} arrived={} cook={} patient={} "
                            + "fromPatient={} fromYard={} yardGain={} displacement={}",
                    scene, arrived, cook.position(), patient.position(), cook.distanceTo(patient),
                    yardDistance(cook.position()), gain, cook.position().distanceTo(bakeAt));
            // The first craft was >76 from rally. Allow 16 for the patient, 32 for donation and footing slack.
            require(gain > 24, "Insufficient physical progress toward the yard");
        }
        boolean replaced = site.working(COOK) && !site.working(PRIOR) && site.vacancies.isEmpty();
        boolean offered = tasks.job(COOK) instanceof MealRun;
        require(vacancy ? aged >= due && now - stopped >= 40 && (replaced || PRIOR.equals(site.vacancy(now)))
                        : site.working(PRIOR) && site.vacancies.isEmpty() && !site.working(COOK),
                "Unexercised vacancy comparison");
        require(cook.onGround() && Farm.ready(cook) && KitchenReturn.nearby(cook.position(), patient.position(), true)
                && cook.getHealth() >= 16 && cook.getFoodData().getFoodLevel() >= 18 && MealRun.portions(cook) == 1
                && !MealRun.spare(cook) && MealRun.lastResort(cook, patient) && meals.overdue(PATIENT, now)
                && meals.canBring(COOK, PATIENT, now) && !patient.isInvisibleTo(cook) && reflexes.state(COOK).isEmpty()
                && Protection.permits(cook, cook.blockPosition()) && MenuActions.hasRoom(patient, Items.BREAD.getDefaultInstance()),
                "Unexercised emergency opportunity");
        // Task completion precedes maintenance and planning, including on a boundary tick.
        int first = arrived + Math.floorMod(-arrived, 20);
        int decision = eco ? arrived + Math.floorMod(-arrived, 100) : first;
        if (eco) {
            require(manager.performance.active() == Performance.ECO && arrived < first && first < decision,
                    "Unexercised Eco interval (first maintenance " + first + ", planning " + decision + ")");
            if (now < decision && now % 20 == 0) {
                Map<Agent, Integer> retry = field(MealRequests.class, meals, "retry");
                require(now >= retry.getOrDefault(PATIENT, 0) && !site.volunteers(COOK)
                        && (replaced || site.accepts(PRIOR, COOK) && site.approaches.ready(COOK, now)),
                        "Closed request or ineligible replacement during Eco interval");
                intervening++;
                Olympus.LOG.info("LAB_PROGRESS scene=kitchenVacancy case={} arrival={} maintenance={} planning={} "
                                + "intervening={} aged={} held={} distance={} core={} meal={} task={}",
                        scene, arrived, now, decision, intervening, aged, bread(), cook.distanceTo(patient),
                        replaced, offered, tasks.report(COOK));
            }
        }
        if (now < decision && !replaced) {
            require(!tasks.busy(COOK), "Cook recruited before the first planning turn");
            return false;
        }
        // Early backfill is a failure observation only. A pass still needs the normal emergency delivery.
        require((!eco || intervening > 0) && tasks.busy(COOK)
                && (now == decision || eco && replaced && now < decision && now % 20 == 0),
                "Unexpected decision timing (maintenance " + first + ", planning " + decision + ")");
        Olympus.LOG.info("LAB_PROGRESS scene=kitchenVacancy case={} arrival={} first={} aged={} eligible=true distance={} "
                        + "hp={} food={} patientHp={} patientFood={} held={} picked=0 core={} meal={} task={}",
                scene, arrived, now, aged, cook.distanceTo(patient), cook.getHealth(), cook.getFoodData().getFoodLevel(),
                patient.getHealth(), patient.getFoodData().getFoodLevel(), bread(), replaced, offered, tasks.report(COOK));
        if (replaced && !offered) {
            Map<Agent, Integer> retry = field(MealRequests.class, meals, "retry");
            require(vacancy && !site.volunteers(COOK) && tasks.assigned(COOK, tasks.job(COOK))
                    && now >= retry.getOrDefault(PATIENT, 0), "Unexpected assignment or closed request");
            throw new AssertionError("Core backfill preempted a paid, in-range emergency donation");
        }
        require(offered && !site.working(COOK) && !site.volunteers(COOK), "Unexpected first task");
        delivery = (MealRun) tasks.job(COOK);
        require(Boolean.TRUE.equals(field(MealRun.class, delivery, "emergency"))
                && field(MealRun.class, delivery, "teammate") == patient, "Wrong handoff");
        return false;
    }

    private boolean receipt(int now) {
        int drops = cook.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD);
        int returns = cook.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD);
        if (drops > sent) {
            require(drops == sent + 1 && drops <= 2 && returns == sent && picked == 0, "Unfunded repeat toss");
            sent = drops;
        }
        var stats = patient.getStats();
        int held = patient.getInventory().countItem(Items.BREAD);
        if (picked == 0 && held == 1) picked = now;
        if (!confirmed && !tasks.assigned(COOK, delivery)) {
            MealRun.Receipt before = field(MealRun.class, delivery, "before");
            var after = new MealRun.Receipt(bread(), held, returns, stats.getValue(Stats.ITEM_PICKED_UP, Items.BREAD));
            require(before != null && before.delivered(after) && meals.canBring(COOK, PATIENT, now), "No verified receipt");
            confirmed = true;
        }
        if (stats.getValue(Stats.ITEM_USED, Items.BREAD) == 0) return false;
        require(confirmed && picked > arrived && now > picked && stats.getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 1
                && stats.getValue(Stats.ITEM_USED, Items.BREAD) == 1 && held == 0 && patient.getFoodData().getFoodLevel() > 0
                && sent - returns == 1 && bread() == 0 && cook.getInventory().countItem(Items.CRAFTING_TABLE) == 1,
                "Missing survival meal or lost bench");
        Olympus.LOG.info("LAB_RESULT scene=kitchenVacancy case={} ticks={} arrival={} pickup={} ate={} drops={} returns={} spruce=1",
                scene, now - start, arrived, picked, now, sent, returns);
        return true;
    }

    private int bread() { return cook.getInventory().countItem(Items.BREAD); }

    private UUID assignment() {
        Map<Agent, ?> entries = field(SupplyRoster.class, shifts, "assignments");
        var entry = entries.get(COOK);
        if (entry == null) return null;
        require(field(entry.getClass(), entry, "duty") == SupplyRoster.Duty.FOOD, "Unexpected supply duty");
        return field(entry.getClass(), entry, "id");
    }

    private void require(boolean ok, String why) {
        if (!ok) throw new AssertionError(why + " case=" + scene + " age=" + (cook.level().getServer().getTickCount() - start)
                + " job=" + tasks.report(COOK) + " at=" + cook.position() + " distance=" + cook.distanceTo(patient)
                + " patient=" + reflexes.state(PATIENT) + " prior=" + tasks.report(PRIOR) + " due=" + due
                + " aged=" + aged + " baked=" + baked + " arrived=" + arrived + " bread=" + bread() + " picked=" + picked);
    }
}
