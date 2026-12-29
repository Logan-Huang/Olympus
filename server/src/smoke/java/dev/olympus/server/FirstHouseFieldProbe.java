package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable first-house shift. Borrow a free field table or carry a spare log to a distant harvest. */
public final class FirstHouseFieldProbe implements SiteLab {
    private final boolean borrow = "bench".equals(System.getProperty("olympus.test.labCase"));
    private final Agent helper = new Agent("Atlas", "Atlas"), planter = new Agent("Demeter", "Demeter");
    private final Delivery delivery = "delivery".equals(System.getProperty("olympus.test.labCase")) ? new Delivery() : null;
    private final List<Agent> crew = delivery == null ? List.of(helper, planter)
            : Roster.SLOTS.stream().limit(12).map(slot -> new Agent(slot, slot)).toList();
    private Tasks tasks;
    private Initiative initiative;
    private SchematicBuild house;
    private RiversideGarden.Site plot;
    private BlockPos table;
    private EntityPlayerMPFake p;
    private Tasks.Completion result;
    private int ticks, departed;
    private boolean checked;

    @Override public int limit() { return 3500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        try {
            return step(server, command);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private boolean step(MinecraftServer server, Consumer<String> command) throws ReflectiveOperationException {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            for (var a : crew) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            return false;
        }
        if (p == null) {
            if (SiteStage.here(server, crew)) stage(server);
            return false;
        }
        if (++ticks < 10) return false;
        check(ticks < 2400 && house.active() && tasks.settlement.completed().isEmpty()
                && Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 11000,
                "Expected an unfinished house in daylight " + p.position() + " " + tasks.report(helper));
        if (!checked) {
            var claims = tasks.claims();
            boolean loaded = p.level().isLoaded(plot.center());
            if (ticks == 10) Olympus.LOG.info("LAB_PROGRESS scene=firstHouseField bench={} loaded={} grounded={} field={} at={}",
                    borrow, loaded, p.onGround(), plot.center(), p.blockPosition());
            if ((!loaded || !p.onGround()) && ticks < 120) return false;
            check(loaded, "Plot still unloaded " + plot.center());
            check(p.onGround() && Farm.ready(p), "Helper not ready " + p.position());
            check(Protection.permits(p, p.blockPosition()), "Protected starting position " + p.blockPosition());
            check(claims.meetingPoint().distSqr(p.blockPosition()) <= 64 * 64, "Outside the yard radius");
            check(plot.accessible(p, claims), "Plot access denied " + plot.center());
            check(claims.availableStation(p, plot.center()), "Aisle claimed");
            check(tasks.village.gardenFor(planter).worthChecking(server.getTickCount()), "Plot on cooldown");
            var kitchen = AgentManager.kitchenReserve(List.of(house.need()));
            check(kitchen.contains("spruce_log") && !kitchen.contains("oak_log") && !kitchen.contains("oak_planks"),
                    "Unexpected wood reserve " + kitchen);
            var pack = MenuActions.inventory(p);
            check(CraftPlan.prepare("crafting_table", 1, 2, pack).isEmpty()
                    && CraftPlan.prepare("planks", 1, 2, pack).isPresent(), "Expected one log and no boards");
            checked = true;
            if (borrow) {
                check(table.equals(Workshop.withinReach(p, Blocks.CRAFTING_TABLE, at -> claims.availableStation(p, at)))
                        && plot.established(p, claims) && FieldHelp.visible(p, plot, claims).ripe() >= 3, "Bench or crop hidden");
            } else {
                // Separate visit history so the real shift never needs a forced cooldown reset.
                var recent = new VillageWork();
                remember(recent);
                recent.gardenFor(planter).checking(server.getTickCount());
                check(recent.helpFields(helper, p, tasks, null) == null, "Dispatched during the plot cooldown");
            }
            var occupied = new Workbench(claims, new Craft("bread", 1));
            check(claims.acquire(p, borrow ? table : plot.center(), occupied), "Could not reserve control station");
            try {
                check(initiative.foodShift(helper, p, tasks) == null, "Dispatched to a busy table or aisle");
                check(tasks.village.gardenFor(planter).worthChecking(server.getTickCount()), "Refusal spent the survey");
            } finally {
                claims.release(occupied);
            }
            return false;
        }
        if (delivery != null && !delivery.ready(server.getTickCount())) return false;
        if (departed == 0) {
            var bag = p.getInventory();
            check(bag.countItem(Items.OAK_LOG) == 1 && bag.countItem(Items.OAK_PLANKS) == 0
                    && bag.countItem(Items.WHEAT) == 0 && bag.countItem(Items.BREAD) == 0
                    && bag.countItem(Items.CRAFTING_TABLE) == 0
                    && p.getStats().getValue(Stats.ITEM_CRAFTED, Items.OAK_PLANKS) == 0,
                    "Unpaid preparation");
            var visit = delivery == null ? initiative.foodShift(helper, p, tasks) : delivery.dispatch(server.getTickCount());
            check(visit instanceof FieldHelp, "Expected a field visit, got " + visit);
            check(!tasks.village.gardenFor(planter).worthChecking(server.getTickCount())
                    && tasks.village.helpFields(helper, p, tasks, null) == null, "Duplicate dispatch");
            departed = ticks;
            Olympus.LOG.info("LAB_PROGRESS scene=firstHouseField bench={} boards={} distance={} task=garden",
                    borrow, bag.countItem(Items.OAK_PLANKS), p.blockPosition().distManhattan(plot.center()));
            if (delivery == null) start(visit);
            return false;
        }
        if (p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.WHEAT) < 3
                || p.getStats().getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS) < 3)
            check(p.getInventory().countItem(Items.OAK_LOG) == 1, "Spent timber before harvesting and replanting a loaf");
        if (delivery != null) return delivery.observe(server.getTickCount());
        if (result == null) return false;
        check(result.status().equals("succeeded"), "Failed at " + p.position() + " " + result);
        verify();
        tasks.claims().releaseYard(house);
        return true;
    }

    private void stage(MinecraftServer server) throws ReflectiveOperationException {
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.claims().sites().isEmpty() && tasks.storage().entries().isEmpty()
                && crew.stream().allMatch(a -> SiteStage.player(server, a).getInventory().isEmpty()), "Expected fresh SiteLab");
        server.tickRateManager().setTickRate(100);
        AgentManager manager = field(Olympus.class, null, "manager");
        initiative = field(AgentManager.class, manager, "initiative");
        var model = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{1,1,1,1,1,1,1,1,1}, 9, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("first-field.schem", model, List.of(), Map.of());
        house = new SchematicBuild(plan, new BlockPos(96, SiteStage.FLOOR, 32),
                List.of(delivery == null ? planter : delivery.patient), tasks, null, List.of(), null);
        tasks.claims().reserveYard(house, house.area());
        p = SiteStage.player(server, helper);
        // A delivery must start within 64 blocks of the builder, even after leaving the aisle.
        plot = new RiversideGarden.Site(house.rally().east(borrow ? 62 : delivery == null ? 71 : 58), Direction.EAST, true);
        // Keep the far plot loaded by a normal player ticket, outside the three-block aisle clearance.
        SiteStage.put(SiteStage.player(server, planter), borrow ? house.rally().west(6) : plot.center().south(8));
        SiteStage.put(p, borrow ? plot.center().west(2) : house.rally().east(6));
        SiteStage.give(p, "oak_log", 1);
        SiteStage.give(p, "wheat_seeds", 6);
        level.getChunkAt(plot.center());
        for (int i = -1; i <= 1; i++)
            level.setBlockAndUpdate(plot.center().east(i).below(), Blocks.DIRT_PATH.defaultBlockState());
        for (var at : plot.plots()) {
            level.setBlockAndUpdate(at.below(), Blocks.FARMLAND.defaultBlockState());
            level.setBlockAndUpdate(at, ((CropBlock) Blocks.WHEAT).getStateForAge(7));
        }
        if (borrow) {
            table = plot.center().south(2).above();
            level.setBlockAndUpdate(table.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
        }
        remember(tasks.village);
        if (delivery != null) delivery.stage(server, manager);
    }

    private void remember(VillageWork village) {
        village.gardenFor(planter).restore(plot.plots().stream()
                .map(at -> new FieldNotes.Point(at.getX(), at.getY(), at.getZ())).toList(), true);
    }

    private void start(Skill job) {
        check(tasks.activeCount() == 0, "Unexpected other job");
        result = null;
        tasks.start(helper, p, UUID.randomUUID(), job, end -> result = end);
    }

    private void verify() {
        var stats = p.getStats();
        var bag = p.getInventory();
        int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.WHEAT);
        int wheat = stats.getValue(Stats.ITEM_PICKED_UP, Items.WHEAT);
        int bread = stats.getValue(Stats.ITEM_CRAFTED, Items.BREAD);
        int portable = borrow ? 0 : 1;
        check(cut >= 3 && cut <= 6 && wheat <= cut && wheat == 3 * bread + bag.countItem(Items.WHEAT)
                && bread >= 1 && bag.countItem(Items.BREAD) == bread && stats.getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS) == cut
                && plot.plots().stream().allMatch(at -> p.level().getBlockState(at).is(Blocks.WHEAT)),
                "Unpaid harvest cut=" + cut + " picked=" + wheat + " bread=" + bread);
        check(bag.countItem(Items.OAK_LOG) == (borrow ? 1 : 0) && bag.countItem(Items.OAK_PLANKS) == 0
                && stats.getValue(Stats.ITEM_CRAFTED, Items.OAK_PLANKS) == (borrow ? 0 : 4)
                && bag.countItem(Items.CRAFTING_TABLE) == portable
                && stats.getValue(Stats.ITEM_CRAFTED, Items.CRAFTING_TABLE) == portable
                && stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) == portable
                && stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == portable
                && (!borrow || p.level().getBlockState(table).is(Blocks.CRAFTING_TABLE) && tasks.claims().availableStation(p, table))
                && tasks.claims().availableStation(p, plot.center()), "Missing bench or aisle release");
        Olympus.LOG.info("{} scene=firstHouseField bench={} ticks={} fieldTicks={} harvested={} replanted={} wheat={} bread={} milled={} boards={} recovered={}",
                delivery == null ? "LAB_RESULT" : "LAB_PROGRESS", borrow, ticks, ticks - departed, cut, cut, wheat, bread,
                stats.getValue(Stats.ITEM_CRAFTED, Items.OAK_PLANKS),
                bag.countItem(Items.OAK_PLANKS), bag.countItem(Items.CRAFTING_TABLE));
    }

    /** Only select the two production dispatch turns. Tasks, recovery, the toss and eating tick normally. */
    private final class Delivery {
        private final Agent patient = new Agent("Apollo", "Apollo");
        private final UUID build = UUID.randomUUID();
        private AgentManager manager;
        private EntityPlayerMPFake builder;
        private Method kitchen, deliver;
        private Reflexes reflexes;
        private MealRequests meals;
        private SupplyRoster shifts;
        private int opened, baked, loaves, pickup, drops;

        void stage(MinecraftServer server, AgentManager manager) throws ReflectiveOperationException {
            this.manager = manager;
            manager.mode(helper, "civilization");
            manager.mode(patient, "civilization");
            var enabled = AgentManager.class.getDeclaredField("planningEnabled");
            var resumes = AgentManager.class.getDeclaredField("planningResumes");
            enabled.setAccessible(true);
            resumes.setAccessible(true);
            resumes.setInt(manager, server.getTickCount() + limit());
            enabled.setBoolean(manager, false);
            reflexes = field(AgentManager.class, manager, "reflexes");
            meals = field(AgentManager.class, manager, "meals");
            shifts = field(AgentManager.class, manager, "supplyRoster");
            kitchen = AgentManager.class.getDeclaredMethod("siteKitchen", List.class, Map.class, int.class);
            deliver = AgentManager.class.getDeclaredMethod("deliverMeal", List.class, int.class);
            kitchen.setAccessible(true);
            deliver.setAccessible(true);
            builder = SiteStage.player(server, patient);
            SiteStage.put(builder, house.rally().east(2).south(2));
            SiteStage.give(builder, "spruce_log", 1);
            builder.setHealth(5);
            builder.getFoodData().setFoodLevel(13);
            builder.getFoodData().setSaturation(0);
            tasks.start(patient, builder, build, house.member(patient), ignored -> {});
        }

        boolean ready(int now) throws ReflectiveOperationException {
            if (!house.working(patient) || !tasks.current(patient, build) || builder.getInventory().countItem(Items.SPRUCE_LOG) != 1
                    || ticks > 2000) throw blocked("Builder lost the job or cargo, or timed out");
            if (opened == 0) {
                check(reflexes.requestsFood(patient) && MealRequests.needs(builder) && MealRun.portions(p) == 0
                        && !(boolean) deliver.invoke(manager, List.of(), now), "Expected one unanswered recovery request");
                opened = now;
            }
            return meals.overdue(patient, now);
        }

        Skill dispatch(int now) throws ReflectiveOperationException {
            check(now - opened == 200 && tasks.activeCount() == 1 && reflexes.requestsFood(patient),
                    "Expected one overdue builder");
            if (!(boolean) kitchen.invoke(manager, List.of(house), Map.of(helper, p), now)
                    || shifts.count(SupplyRoster.Duty.FOOD) != 1 || tasks.activeCount() != 2)
                throw blocked("No unique field shift");
            return tasks.job(helper);
        }

        boolean observe(int now) throws ReflectiveOperationException {
            if (baked == 0) {
                if (tasks.busy(helper)) return false;
                if (!tasks.report(helper).startsWith("succeeded ") || shifts.count(SupplyRoster.Duty.FOOD) != 0)
                    throw blocked("Field shift failed");
                verify();
                baked = ticks;
                loaves = p.getInventory().countItem(Items.BREAD);
                check(builder.getInventory().countItem(Items.BREAD) == 0 && builder.distanceToSqr(p) > 48 * 48,
                        "Expected a distant builder still waiting");
                if (!(boolean) deliver.invoke(manager, List.of(), now) || !(tasks.job(helper) instanceof MealRun))
                    throw blocked("Paid bread but no delivery");
                return false;
            }
            var stats = builder.getStats();
            int bread = builder.getInventory().countItem(Items.BREAD);
            int thrown = p.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD);
            int returned = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD);
            if (thrown != drops) {
                if (thrown != drops + 1 || thrown > 2 || returned != drops || pickup != 0)
                    throw blocked("Repeated toss without a confirmed return");
                drops = thrown;
                Olympus.LOG.info("LAB_PROGRESS scene=firstHouseFieldDelivery tick={} drop={} returned={} donor={} builder={}",
                        ticks, drops, returned, p.position(), builder.position());
            }
            if (pickup == 0 && bread == 1) pickup = ticks;
            if (tasks.busy(helper)) return false;
            if (!tasks.report(helper).startsWith("succeeded ")) throw blocked("Ration trip failed");
            if (stats.getValue(Stats.ITEM_USED, Items.BREAD) == 0) return false;
            check(pickup > baked && ticks > pickup && bread == 0 && builder.getFoodData().getFoodLevel() > 13
                    && stats.getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 1 && stats.getValue(Stats.ITEM_USED, Items.BREAD) == 1
                    && drops - returned == 1
                    && p.getInventory().countItem(Items.BREAD) == loaves - 1 && p.getInventory().countItem(Items.CRAFTING_TABLE) == 1,
                    "Missing drop, pickup, consumption or recovered bench");
            Olympus.LOG.info("LAB_RESULT scene=firstHouseFieldDelivery ticks={} departed={} baked={} loaves={} drops={} returned={} pickup={} eaten=1 food={} spruce=1",
                    ticks, departed, baked, loaves, drops, returned, pickup, builder.getFoodData().getFoodLevel());
            tasks.cancel(patient, builder);
            tasks.claims().releaseYard(house);
            return true;
        }

        private AssertionError blocked(String reason) {
            return new AssertionError(reason + " tick=" + ticks + " helper=" + tasks.report(helper)
                    + " distance=" + p.distanceTo(builder) + " portions=" + MealRun.portions(p) + " spare=" + MealRun.spare(p)
                    + " health=" + p.getHealth() + " food=" + p.getFoodData().getFoodLevel()
                    + " urgent=" + reflexes.requestsFood(patient) + " builder=" + reflexes.state(patient)
                    + " drops=" + p.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD)
                    + " returned=" + p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD)
                    + " caught=" + builder.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD)
                    + " pickup=" + pickup + " food=" + builder.getFoodData().getFoodLevel());
        }
    }
}
