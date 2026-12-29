package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Compare spare oak with and without a single bone, and refuse project spruce. */
public final class EmptyKitchenProbe implements SiteLab {
    private final boolean spruce = "spruce".equals(System.getProperty("olympus.test.labCase"));
    private final boolean bone = "bone".equals(System.getProperty("olympus.test.labCase"));
    private final List<Agent> crew = Roster.SLOTS.stream().limit(12).map(s -> new Agent(s, s)).toList();
    private final Agent helper = crew.get(0), patient = crew.get(2), grower = crew.get(5);
    private final UUID build = UUID.randomUUID();
    private AgentManager manager;
    private Tasks tasks;
    private SupplyRoster shifts;
    private MealRequests meals;
    private Reflexes reflexes;
    private Method kitchen;
    private EntityPlayerMPFake p, builder;
    private SchematicBuild house;
    private RiversideGarden.Site plot;
    private BlockPos root;
    private int staged, opened, starts, pickup, harvest, randomSpeed;

    @Override public int limit() { return 4000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        try {
            if (manager == null) {
                manager = field(Olympus.class, null, "manager");
                for (var a : crew) {
                    command.accept("spawn " + a.alias());
                    command.accept("mode " + a.alias() + " manual");
                }
                return false;
            }
            if (house == null) {
                if (SiteStage.here(server, crew)) stage(server);
                return false;
            }
            int now = server.getTickCount();
            if (bone) check(Progression.count(p, Items.BONE) == 1
                    && p.getStats().getValue(Stats.ITEM_DROPPED, Items.BONE) == 0
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BONE) == 0
                    && p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BONE_MEAL) == 0,
                    "Lost, replaced or spent the bone during shift " + starts + " " + tasks.report(helper));
            if (now < staged + 10) return false;
            check(now < staged + 3200 && Survival.allowed(helper, p) && p.isAlive() && builder.isAlive()
                    && house.active() && house.working(patient) && tasks.current(patient, build)
                    && builder.getInventory().countItem(Items.SPRUCE_LOG) == 1
                    && Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 11000,
                    "Builder, cargo or daylight lost, or timeout " + p.position() + " " + tasks.report(helper));
            if (opened == 0) {
                var deliver = AgentManager.class.getDeclaredMethod("deliverMeal", List.class, int.class);
                deliver.setAccessible(true);
                check(reflexes.requestsFood(patient) && MealRequests.needs(builder)
                        && !(boolean) deliver.invoke(manager, List.of(), now), "Expected one unanswered request");
                opened = now;
            }
            if (!meals.overdue(patient, now)) return false;
            if (starts == 0) return dispatch(server, now);
            return observe(server, now);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private void stage(MinecraftServer server) throws ReflectiveOperationException {
        tasks = StockProbe.tasks();
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.claims().sites().isEmpty() && tasks.activeCount() == 0
                && tasks.storage().entries().isEmpty() && tasks.settlement.completed().isEmpty()
                && crew.stream().allMatch(a -> SiteStage.player(server, a).getInventory().isEmpty()), "Expected fresh SiteLab");
        server.tickRateManager().setTickRate(100);
        staged = server.getTickCount();
        randomSpeed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        // Isolate dispatch decisions. Normal observation, reflexes and assigned jobs keep ticking.
        var enabled = AgentManager.class.getDeclaredField("planningEnabled");
        var resumes = AgentManager.class.getDeclaredField("planningResumes");
        enabled.setAccessible(true);
        resumes.setAccessible(true);
        meals = field(AgentManager.class, manager, "meals");
        reflexes = field(AgentManager.class, manager, "reflexes");
        shifts = field(AgentManager.class, manager, "supplyRoster");
        kitchen = AgentManager.class.getDeclaredMethod("siteKitchen", List.class, Map.class, int.class);
        kitchen.setAccessible(true);

        var model = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{1,1,1,1,1,1,1,1,1}, 9, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("empty-kitchen.schem", model, List.of(), Map.of());
        house = new SchematicBuild(plan, new BlockPos(96, SiteStage.FLOOR, 32),
                List.of(patient), tasks, null, List.of(), null);
        tasks.claims().reserveYard(house, house.area());
        // Test-only established wheat rows and a natural-style tree. No wood, table or sightings are supplied.
        plot = new RiversideGarden.Site(house.rally().east(70), Direction.EAST, true);
        SiteStage.put(SiteStage.player(server, grower), plot.center().south(8));
        for (int i = -1; i <= 1; i++)
            level.setBlockAndUpdate(plot.center().east(i).below(), Blocks.DIRT_PATH.defaultBlockState());
        for (var at : plot.plots()) {
            level.setBlockAndUpdate(at.below(), Blocks.FARMLAND.defaultBlockState());
            level.setBlockAndUpdate(at, ((CropBlock) Blocks.WHEAT).getStateForAge(7));
        }
        tasks.village.gardenFor(grower).restore(plot.plots().stream()
                .map(at -> new FieldNotes.Point(at.getX(), at.getY(), at.getZ())).toList(), true);
        p = SiteStage.player(server, helper);
        SiteStage.put(p, house.rally().east(12));
        if (bone) SiteStage.give(p, "bone", 1);
        root = p.blockPosition().north(6);
        for (int i = 0; i < 4; i++)
            level.setBlockAndUpdate(root.above(i), (spruce ? Blocks.SPRUCE_LOG : Blocks.OAK_LOG).defaultBlockState());
        var leaves = (spruce ? Blocks.SPRUCE_LEAVES : Blocks.OAK_LEAVES).defaultBlockState()
                .setValue(BlockStateProperties.DISTANCE, 1);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            level.setBlockAndUpdate(root.offset(x, 4, z), leaves);

        manager.mode(helper, "civilization");
        manager.mode(patient, "civilization");
        // Setting a mode resumes planning, so isolate dispatch only after both mode changes.
        resumes.setInt(manager, staged + limit());
        enabled.setBoolean(manager, false);
        builder = SiteStage.player(server, patient);
        SiteStage.put(builder, house.rally().east(2).south(2));
        SiteStage.give(builder, "spruce_log", 1);
        builder.setHealth(5);
        builder.getFoodData().setFoodLevel(13);
        builder.getFoodData().setSaturation(0);
        tasks.start(patient, builder, build, house.member(patient), ignored -> {});
    }

    private boolean startingPack() {
        var pack = p.getInventory();
        if (!bone) return pack.isEmpty();
        for (int i = 0; i < pack.getContainerSize(); i++) {
            var stack = pack.getItem(i);
            if (!stack.isEmpty() && !stack.is(Items.BONE)) return false;
        }
        return pack.countItem(Items.BONE) == 1 && p.containerMenu == p.inventoryMenu;
    }

    private boolean dispatch(MinecraftServer server, int now) throws ReflectiveOperationException {
        var claims = tasks.claims();
        var feet = p.blockPosition();
        var reserve = AgentManager.kitchenReserve(List.of(house.need()));
        var tree = claims.vision.tree(p, 16, claims);
        String log = spruce ? "spruce_log" : "oak_log";
        check(now - opened == 200 && reflexes.requestsFood(patient) && tasks.activeCount() == 1
                && !tasks.busy(helper) && startingPack() && p.onGround() && Farm.ready(p)
                && claims.meetingPoint().distSqr(feet) <= 64 * 64 && plot.center().distSqr(feet) > 48 * 48
                && tasks.village.gardenFor(grower).worthChecking(now) && plot.accessible(p, claims)
                && claims.availableStation(p, plot.center()) && reserve.contains("spruce_log")
                && !reserve.contains("oak_log") && !reserve.contains("oak_planks")
                && (!bone || !reserve.contains("bone")), "Invalid kitchen setup bone=" + bone + " reserve=" + reserve);
        check(tree != null && tree.getX() == root.getX() && tree.getZ() == root.getZ() && Sight.spots(p, tree)
                && claims.vision.forage.sighted(log, feet.getX(), feet.getZ(), 16, now), "No witnessed " + log + " at " + root);
        boolean started = launch(now);
        Object cooks = field(AgentManager.class, manager, "cooks");
        DecisionTurns turns = cooks instanceof DecisionTurns direct ? direct : field(cooks.getClass(), cooks, "turns");
        check(helper.equals(field(DecisionTurns.class, turns, "last")), "Helper was never surveyed bone=" + bone);
        if (!spruce) {
            check(started, "Free cook surveyed but no FOOD shift for witnessed spare oak at " + tree
                    + " bone=" + bone + " field=" + plot.center() + " busy=" + tasks.busy(helper) + " reserve=" + reserve);
            return false;
        }
        check(!started && !tasks.busy(helper) && p.getInventory().isEmpty() && tasks.activeCount() == 1
                && shifts.count(SupplyRoster.Duty.FOOD) == 0 && tasks.village.gardenFor(grower).worthChecking(now)
                && p.level().getBlockState(root).is(Blocks.SPRUCE_LOG)
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG) == 0, "Diverted reserved spruce");
        Olympus.LOG.info("LAB_RESULT scene=emptyKitchen tree=spruce surveyed=1 shifts=0 builderSpruce=1");
        return finish(server);
    }

    private boolean launch(int now) throws ReflectiveOperationException {
        if (bone) check(!tasks.busy(helper) && !house.working(helper) && !house.volunteers(helper)
                && tasks.activeCount() == 1 && shifts.count(SupplyRoster.Duty.FOOD) == 0,
                "Cook did not get a free turn before shift " + (starts + 1));
        if (!(boolean) kitchen.invoke(manager, List.of(house), Map.of(helper, p), now)) return false;
        check(++starts <= 2 && tasks.busy(helper) && tasks.activeCount() == 2
                && shifts.count(SupplyRoster.Duty.FOOD) == 1, "Expected one kitchen job");
        Olympus.LOG.info("LAB_PROGRESS scene=emptyKitchen tick={} shift={} job={}", now - opened, starts, tasks.report(helper));
        return true;
    }

    private boolean observe(MinecraftServer server, int now) throws ReflectiveOperationException {
        var stats = p.getStats();
        var bag = p.getInventory();
        int logs = stats.getValue(Stats.ITEM_PICKED_UP, Items.OAK_LOG);
        int wheat = stats.getValue(Stats.ITEM_PICKED_UP, Items.WHEAT);
        int planted = stats.getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS);
        int boards = stats.getValue(Stats.ITEM_CRAFTED, Items.OAK_PLANKS);
        if (pickup == 0 && logs > 0 && bag.countItem(Items.OAK_LOG) > 0) pickup = now - opened;
        if (harvest == 0 && wheat >= 3 && planted >= 3) harvest = now - opened;
        if (harvest == 0) check(boards == 0 && bag.countItem(Items.OAK_LOG) == logs, "Milled before replanting a loaf");
        if (tasks.busy(helper)) {
            check(shifts.count(SupplyRoster.Duty.FOOD) == 1, "Lost kitchen shift");
            return false;
        }
        check(tasks.report(helper).startsWith("succeeded ") && shifts.count(SupplyRoster.Duty.FOOD) == 0
                && tasks.activeCount() == 1 && pickup > 0, "Failed empty shift " + tasks.report(helper) + " at " + p.position());
        // A standalone gather must release its slot before carryLog can admit the next field shift.
        if (starts == 1 && harvest == 0) {
            check(launch(now), "Picked up oak but no portable field shift after release");
            return false;
        }
        int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.WHEAT);
        int bread = stats.getValue(Stats.ITEM_CRAFTED, Items.BREAD);
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.OAK_LOG);
        if (bone) check(starts == 2, "Expected separate free turns for timber and baking");
        check(harvest > pickup && mined >= logs && mined <= 4 && bag.countItem(Items.OAK_LOG) == logs - 1
                && boards == 4 && bag.countItem(Items.OAK_PLANKS) == 0 && bag.countItem(Items.CRAFTING_TABLE) == 1
                && stats.getValue(Stats.ITEM_CRAFTED, Items.CRAFTING_TABLE) == 1
                && stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) == 1
                && stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == 1
                && p.containerMenu == p.inventoryMenu, "Unpaid field table or missing recovery");
        check(cut >= 3 && cut <= 6 && planted == cut && wheat <= cut && bread >= 1
                && bag.countItem(Items.BREAD) == bread && wheat == 3 * bread + bag.countItem(Items.WHEAT)
                && plot.plots().stream().allMatch(at -> p.level().getBlockState(at).is(Blocks.WHEAT))
                && tasks.claims().availableStation(p, plot.center()), "Incomplete harvest, replanting or aisle release");
        Olympus.LOG.info("LAB_RESULT scene=emptyKitchen tree=oak shifts={} ticks={} mined={} picked={} pickup={} harvest={} "
                        + "replanted={} bread={} recovered=1 builderSpruce=1 bone={}", starts, now - opened, mined, logs,
                pickup, harvest, planted, bread, bag.countItem(Items.BONE));
        return finish(server);
    }

    private boolean finish(MinecraftServer server) {
        tasks.cancel(patient, builder);
        tasks.claims().releaseYard(house);
        server.overworld().getGameRules().set(GameRules.RANDOM_TICK_SPEED, randomSpeed, server);
        return true;
    }
}
