package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Both free hands could join the same survey. Give the first turn to the kitchen. */
public final class KitchenRecruitmentProbe implements SiteLab {
    private final List<Agent> crew = Roster.SLOTS.stream().limit(12).map(s -> new Agent(s, s)).toList();
    private final Agent patient = crew.get(2);
    private final UUID build = UUID.randomUUID();
    private Agent empty, baker;
    private EntityPlayerMPFake hand, cook, builder;
    private SchematicArchive archive;
    private SchematicBuild site;
    private AgentManager manager;
    private Tasks tasks;
    private Reflexes reflexes;
    private MealRequests meals;
    private SupplyRoster shifts;
    private Method recruit, deliver;
    private Skill baking;
    private int staged, opened, age, paid, pickup, rechecks;

    @Override public int limit() { return 3000; }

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
            if (site == null) {
                if (SiteStage.here(server, crew)) stage(server);
                return false;
            }
            int now = server.getTickCount();
            if (now < staged + 10) return false;
            if (opened == 0) {
                if (!reflexes.requestsFood(patient) || !MealRequests.needs(builder)
                        || (boolean) deliver.invoke(manager, List.of(), now)) throw blocked("Expected an unanswered request");
                opened = now;
            }
            age = now - opened;
            if (age > 1400 || !site.active() || !site.working(patient) || !tasks.current(patient, build)
                    || builder.getInventory().countItem(Items.SPRUCE_LOG) != 1 || site.volunteers(baker)
                    || !tasks.settlement.completed().isEmpty() || !tasks.storage().entries().isEmpty()
                    || Math.floorMod(server.overworld().getOverworldClockTime(), 24000L) >= 11000L)
                throw blocked("Timed out or lost the unfinished daylight job, builder or cargo");
            if (age < 200) {
                if (meals.overdue(patient, now) || tasks.activeCount() != 1) throw blocked("Unexpected early dispatch");
            } else if (age == 200) {
                compete(now);
            } else if (paid == 0) {
                if (!tasks.busy(baker)) handoff(now);
                else {
                    if (age % 20 == 0) {
                        var other = tasks.job(empty);
                        recruit.invoke(manager);
                        if (other != null && tasks.job(empty) != other) throw blocked("Replaced a working volunteer");
                        rechecks++;
                    }
                    if (!tasks.assigned(baker, baking) || shifts.count(SupplyRoster.Duty.FOOD) != 1)
                        throw blocked("Duplicate or interrupted cook");
                }
            } else if (received()) {
                for (var a : site.pause()) tasks.cancel(a, SiteStage.player(server, a));
                archive.close();
                return true;
            }
            return false;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private void stage(MinecraftServer server) throws ReflectiveOperationException {
        tasks = StockProbe.tasks();
        Map<Agent, ?> active = field(AgentManager.class, manager, "active");
        List<ConstructionJob> jobs = field(AgentManager.class, manager, "commissions");
        check(server.overworld().getSeed() == 20261217L && jobs.isEmpty() && tasks.claims().sites().isEmpty()
                && active.size() == crew.size() && tasks.activeCount() == 0
                && crew.stream().allMatch(a -> SiteStage.player(server, a).getInventory().isEmpty()), "Expected fresh SiteLab");
        // Miners cannot start a scout bake during deliverMeal. The second free hand has to win on ingredients.
        var hands = active.keySet().stream().filter(Civilization::miner).limit(2).toList();
        empty = hands.getFirst();
        baker = hands.getLast();
        for (var a : List.of(empty, baker, patient)) manager.mode(a, "civilization");
        server.tickRateManager().setTickRate(100);
        staged = server.getTickCount();
        // Drive just the two real scheduling calls. Normal player, task and safety ticks continue.
        var enabled = AgentManager.class.getDeclaredField("planningEnabled");
        var resumes = AgentManager.class.getDeclaredField("planningResumes");
        enabled.setAccessible(true);
        resumes.setAccessible(true);
        resumes.setInt(manager, staged + limit());
        enabled.setBoolean(manager, false);
        recruit = AgentManager.class.getDeclaredMethod("helpOnSite");
        deliver = AgentManager.class.getDeclaredMethod("deliverMeal", List.class, int.class);
        recruit.setAccessible(true);
        deliver.setAccessible(true);
        meals = field(AgentManager.class, manager, "meals");
        shifts = field(AgentManager.class, manager, "supplyRoster");
        reflexes = field(AgentManager.class, manager, "reflexes");

        var model = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{1,1,1,1,1,1,1,1,1}, 9, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("kitchen-competition.schem", model, List.of(), Map.of());
        archive = new SchematicArchive(Path.of("kitchen-competition.json"));
        site = new SchematicBuild(plan, new BlockPos(96, SiteStage.FLOOR, 32), List.of(patient), tasks, archive, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        site.commissioned = true;
        jobs.add(site);
        hand = SiteStage.player(server, empty);
        cook = SiteStage.player(server, baker);
        builder = SiteStage.player(server, patient);
        SiteStage.put(hand, site.rally().west(6));
        SiteStage.put(cook, site.rally().east(15));
        SiteStage.put(builder, site.rally().east(6));
        SiteStage.give(cook, "wheat", 6);
        SiteStage.give(cook, "crafting_table", 1);
        SiteStage.give(builder, "spruce_log", 1);
        builder.setHealth(5);
        builder.getFoodData().setFoodLevel(13);
        builder.getFoodData().setSaturation(0);
        tasks.start(patient, builder, build, site.member(patient), site::finished);
    }

    private void compete(int now) throws ReflectiveOperationException {
        var free = new LinkedHashMap<Agent, EntityPlayerMPFake>();
        free.put(empty, hand);
        free.put(baker, cook);
        var offers = CrewBalance.round(List.of(site), free, now, a -> !tasks.busy(a));
        if (!free.keySet().equals(offers.keySet()) || free.values().stream().anyMatch(p -> !Farm.ready(p)
                || !p.onGround() || site.away(p.blockPosition()) > 16) || !hand.getInventory().isEmpty()
                || cook.getInventory().countItem(Items.WHEAT) != 6 || cook.getInventory().countItem(Items.CRAFTING_TABLE) != 1
                || MealRun.portions(cook) != 0 || shifts.count(SupplyRoster.Duty.FOOD) != 0
                || !reflexes.requestsFood(patient) || !meals.overdue(patient, now)
                || (boolean) deliver.invoke(manager, List.of(), now)) throw blocked("Missing competition or premature food");
        if (!(boolean) recruit.invoke(manager) || !(tasks.job(baker) instanceof Workshop.BenchJob)
                || shifts.count(SupplyRoster.Duty.FOOD) != 1 || tasks.activeCount() != 2
                || tasks.busy(empty) || site.volunteers(baker)) throw blocked("First launch did not go to the baker");
        baking = tasks.job(baker);
        if (!(boolean) recruit.invoke(manager) || !site.volunteers(empty) || !tasks.busy(empty))
            throw blocked("Second launch lost the empty volunteer");
        var survey = tasks.job(empty);
        if ((boolean) recruit.invoke(manager) || tasks.activeCount() != 3 || !tasks.assigned(empty, survey)
                || !tasks.assigned(baker, baking) || shifts.count(SupplyRoster.Duty.FOOD) != 1)
            throw blocked("Third launch duplicated or replaced a job");
        Olympus.LOG.info("LAB_PROGRESS scene=kitchenRecruitment age={} offers=2 cook={} survey={} foodShifts=1",
                age, baker.alias(), empty.alias());
    }

    private void handoff(int now) throws ReflectiveOperationException {
        var bag = cook.getInventory();
        var stats = cook.getStats();
        // The yard shift pays for one loaf. The three remaining wheat cannot count as a ration.
        if (rechecks == 0 || !tasks.report(baker).startsWith("succeeded ") || shifts.count(SupplyRoster.Duty.FOOD) != 0
                || cook.containerMenu != cook.inventoryMenu || bag.countItem(Items.WHEAT) != 3 || bag.countItem(Items.BREAD) != 1
                || stats.getValue(Stats.ITEM_CRAFTED, Items.BREAD) != 1 || bag.countItem(Items.CRAFTING_TABLE) != 1
                || stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) != 1
                || stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) != 1) throw blocked("Unpaid bake or lost table");
        paid = age;
        Olympus.LOG.info("LAB_PROGRESS scene=kitchenRecruitment paid={} rechecks={} wheatSpent=3 bread=1 bench=1 foodShifts=0",
                paid, rechecks);
        if (!MealRun.lastResort(cook, builder) || !(boolean) deliver.invoke(manager, List.of(), now)
                || !(tasks.job(baker) instanceof MealRun)) throw blocked("Paid loaf but no emergency handoff");
    }

    private boolean received() {
        int bread = builder.getInventory().countItem(Items.BREAD);
        if (pickup == 0 && bread == 1) pickup = age;
        if (tasks.busy(baker)) return false;
        if (!tasks.report(baker).startsWith("succeeded ")) throw blocked("Delivery failed");
        var stats = builder.getStats();
        if (stats.getValue(Stats.ITEM_USED, Items.BREAD) == 0) return false;
        var donor = cook.getStats();
        if (pickup <= paid || age <= pickup || bread != 0 || stats.getValue(Stats.ITEM_PICKED_UP, Items.BREAD) != 1
                || stats.getValue(Stats.ITEM_USED, Items.BREAD) != 1 || builder.getFoodData().getFoodLevel() <= 13
                || donor.getValue(Stats.ITEM_DROPPED, Items.BREAD) - donor.getValue(Stats.ITEM_PICKED_UP, Items.BREAD) != 1
                || cook.getInventory().countItem(Items.BREAD) != 0 || cook.getInventory().countItem(Items.WHEAT) != 3
                || cook.getInventory().countItem(Items.CRAFTING_TABLE) != 1 || shifts.count(SupplyRoster.Duty.FOOD) != 0)
            throw blocked("Missing toss, pickup, meal or retained stock");
        Olympus.LOG.info("LAB_RESULT scene=kitchenRecruitment age={} paid={} pickup={} eaten=1 food={} spruce=1 jobRetained=true",
                age, paid, pickup, builder.getFoodData().getFoodLevel());
        return true;
    }

    private AssertionError blocked(String why) {
        return new AssertionError(why + " age=" + age + " baker=" + tasks.report(baker) + " other=" + tasks.report(empty)
                + " shifts=" + shifts.count(SupplyRoster.Duty.FOOD) + " patient=" + reflexes.state(patient)
                + " urgent=" + reflexes.requestsFood(patient) + " distance=" + cook.distanceTo(builder)
                + " hp=" + cook.getHealth() + " food=" + cook.getFoodData().getFoodLevel() + " portions=" + MealRun.portions(cook)
                + " drops=" + cook.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD)
                + " caught=" + builder.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD)
                + " pickedUp=" + pickup + " builderFood=" + builder.getFoodData().getFoodLevel());
    }
}
