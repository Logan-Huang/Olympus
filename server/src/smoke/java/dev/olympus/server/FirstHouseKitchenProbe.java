package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Isolate the two real dispatchers while normal tasks and survival reflexes keep ticking. */
public final class FirstHouseKitchenProbe implements SiteLab {
    private final List<Agent> crew = Roster.SLOTS.stream().limit(12).map(s -> new Agent(s, s)).toList();
    private final Agent baker = crew.get(0), yard = crew.get(1), patient = crew.get(2);
    private final Map<Agent, EntityPlayerMPFake> free = new LinkedHashMap<>();
    private AgentManager manager;
    private Tasks tasks;
    private MealRequests meals;
    private SupplyRoster shifts;
    private DecisionTurns rotation;
    private Method kitchen, deliver;
    private SchematicBuild site;
    private EntityPlayerMPFake cook, sick;
    private Skill baking;
    private int staged, opened, paid, pickup;

    @Override public int limit() { return 3000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        try {
            if (manager == null) {
                manager = field(Olympus.class, null, "manager");
                for (var agent : crew) {
                    command.accept("spawn " + agent.alias());
                    command.accept("mode " + agent.alias() + " manual");
                }
                return false;
            }
            int now = server.getTickCount();
            if (site == null) {
                if (SiteStage.here(server, crew)) stage(server);
                return false;
            }
            if (now < staged + 10) return false;
            check(site.active() && tasks.settlement.completed().isEmpty() && tasks.storage().entries().isEmpty()
                    && !tasks.busy(yard) && free.get(yard).getInventory().isEmpty(), "Unexpected site, pantry or yard job");
            if (opened == 0) {
                check(MealRequests.needs(sick) && !(boolean) deliver.invoke(manager, List.of(), now),
                        "Expected one unanswered request");
                opened = now;
            }
            int age = now - opened;
            if (age > 1400) throw new AssertionError("Meal timeout " + tasks.report(baker) + " " + tasks.report(patient));
            if (age < 200) {
                check(!meals.overdue(patient, now) && tasks.activeCount() == 0, "Early meal or other work");
                return false;
            }
            if (paid == 0) {
                if (!bake(now, age)) return false;
                paid = age;
                check((boolean) deliver.invoke(manager, List.of(), now) && tasks.job(baker) instanceof MealRun
                        && tasks.busy(patient) && tasks.activeCount() == 2, "Missing donor or receiver");
            }
            return verifyMeal(age);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private void stage(MinecraftServer server) throws ReflectiveOperationException {
        tasks = StockProbe.tasks();
        check(server.overworld().getSeed() == 20261217L && tasks.claims().sites().isEmpty()
                && tasks.settlement.completed().isEmpty() && tasks.activeCount() == 0
                && crew.stream().allMatch(a -> SiteStage.player(server, a).getInventory().isEmpty()), "Expected fresh SiteLab");
        server.tickRateManager().setTickRate(100);
        staged = server.getTickCount();
        var origin = new BlockPos(96, SiteStage.FLOOR, 32);
        var floor = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air", "minecraft:stone_bricks"),
                new short[]{1,1,1,1,1,1,1,1,1}, 9, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("first-house.schem", floor, List.of(), Map.of());
        site = new SchematicBuild(plan, origin, crew.subList(3, 12), tasks, null, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        // Put the distant baker first so only the yard preference can put the empty volunteer ahead.
        for (var agent : List.of(baker, yard, patient)) {
            manager.mode(agent, "civilization");
            free.put(agent, SiteStage.player(server, agent));
        }
        cook = free.get(baker);
        sick = free.get(patient);
        SiteStage.put(free.get(yard), origin.west(6));
        SiteStage.put(cook, origin.east(80));
        SiteStage.put(sick, origin.east(84));
        SiteStage.give(cook, "wheat", 6);
        SiteStage.give(cook, "crafting_table", 1);
        sick.setHealth(11);
        sick.getFoodData().setFoodLevel(10);
        sick.getFoodData().setSaturation(0);

        // Keep unrelated personal jobs and automatic construction out of this disposable scene.
        var enabled = AgentManager.class.getDeclaredField("planningEnabled");
        var resumes = AgentManager.class.getDeclaredField("planningResumes");
        enabled.setAccessible(true);
        resumes.setAccessible(true);
        resumes.setInt(manager, staged + limit());
        enabled.setBoolean(manager, false);
        meals = field(AgentManager.class, manager, "meals");
        shifts = field(AgentManager.class, manager, "supplyRoster");
        var turns = field(AgentManager.class, manager, "cooks");
        rotation = field(AgentManager.KitchenTurns.class, turns, "turns");
        kitchen = AgentManager.class.getDeclaredMethod("siteKitchen", List.class, Map.class, int.class);
        deliver = AgentManager.class.getDeclaredMethod("deliverMeal", List.class, int.class);
        kitchen.setAccessible(true);
        deliver.setAccessible(true);
    }

    private boolean bake(int now, int age) throws ReflectiveOperationException {
        check(meals.overdue(patient, now) && MealRequests.needs(sick), "Missing overdue patient");
        if (age <= 240 || tasks.busy(baker)) {
            check(cook.blockPosition().distSqr(site.rally()) > 64 * 64
                    && free.get(yard).blockPosition().distSqr(site.rally()) <= 64 * 64, "Wrong kitchen distances");
            boolean started = (boolean) kitchen.invoke(manager, List.of(site), free, now);
            check(started == (age == 240), "Unexpected survey result at " + age + " " + tasks.report(baker));
            Agent surveyed = field(DecisionTurns.class, rotation, "last");
            if (age < 240) {
                check(yard.equals(surveyed) && tasks.activeCount() == 0 && shifts.count(SupplyRoster.Duty.FOOD) == 0,
                        "Expected only a yard miss at " + age);
                return false;
            }
            if (started) {
                baking = tasks.job(baker);
                check(baking instanceof Workshop.BenchJob && cook.getInventory().countItem(Items.WHEAT) == 6
                        && cook.getInventory().countItem(Items.CRAFTING_TABLE) == 1, "Wrong baker loadout");
            }
            check(baker.equals(surveyed) && tasks.assigned(baker, baking) && tasks.activeCount() == 1
                    && shifts.count(SupplyRoster.Duty.FOOD) == 1, "Duplicate or replaced kitchen shift");
            return false;
        }
        var bag = cook.getInventory();
        var stats = cook.getStats();
        check(tasks.report(baker).startsWith("succeeded ") && tasks.activeCount() == 0
                && shifts.count(SupplyRoster.Duty.FOOD) == 0 && cook.containerMenu == cook.inventoryMenu
                && bag.countItem(Items.WHEAT) == 0 && bag.countItem(Items.BREAD) == 2
                && stats.getValue(Stats.ITEM_CRAFTED, Items.BREAD) == 2 && bag.countItem(Items.CRAFTING_TABLE) == 1
                && stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) == 1
                && stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == 1,
                "Missing paid loaves or recovered bench " + tasks.report(baker));
        Olympus.LOG.info("LAB_PROGRESS scene=firstHouseKitchen yardMiss=200 bakerStart=240 paid={} wheat=6 bread=2 bench=1", age);
        return true;
    }

    private boolean verifyMeal(int age) {
        int bread = sick.getInventory().countItem(Items.BREAD);
        if (bread == 1 && pickup == 0) pickup = age;
        if (tasks.busy(baker) || sick.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 0) return false;
        check(tasks.report(baker).startsWith("succeeded ") && pickup > paid && bread == 0
                && sick.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 1
                && sick.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 1 && sick.getFoodData().getFoodLevel() > 10
                && cook.getInventory().countItem(Items.BREAD) == 1 && cook.getInventory().countItem(Items.CRAFTING_TABLE) == 1
                && shifts.count(SupplyRoster.Duty.FOOD) == 0, "Missing ration receipt " + tasks.report(baker));
        tasks.claims().releaseYard(site);
        Olympus.LOG.info("LAB_RESULT scene=firstHouseKitchen ticks={} gap=40 paid={} pickedUp={} eaten=1 retained=1 food={}",
                age, paid, pickup, sick.getFoodData().getFoodLevel());
        return true;
    }
}
