package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. One laden volunteer on the way back to the yard, one neighbour with spare food. */
public final class SeedMealProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final BlockPos CORNER = START.offset(15, 0, -8);
    private final Agent carrier = new Agent("Demeter", "Demeter");
    private final Agent donor = new Agent("Hermes", "Hermes");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private Reflexes reflexes;
    private SchematicArchive archive;
    private SchematicBuild site;
    private Skill worker;
    private Tasks.Completion end;
    private SiteTimber planting;
    private BlockPos patch;
    private int age, injured, resumed;
    private boolean yielded, sent, picked, ate, arrived;

    @Override public int limit() { return 3600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            reflexes = field(AgentManager.class, field(Olympus.class, null, "manager"), "reflexes");
            command.accept("spawn Demeter");
            command.accept("spawn Hermes");
        }
        var p = SiteStage.player(server, carrier);
        var h = SiteStage.player(server, donor);
        if (age == 0 && (p == null || h == null)) return false;
        check(p != null && h != null && p.isAlive() && h.isAlive()
                && Survival.allowed(carrier, p) && Survival.allowed(donor, h), "Lost a survival resident");
        if (++age == 40) {
            command.accept("mode Demeter manual");
            command.accept("mode Hermes manual");
        }
        if (age == 60) {
            // Test-only load, starting positions and rations. No inventory changes by the fixture after this.
            server.tickRateManager().setTickRate(180);
            SiteStage.put(p, START);
            SiteStage.put(h, START.south(4));
            SiteStage.kit(p, Map.of("spruce_log", 4, "spruce_sapling", 1));
            SiteStage.kit(h, Map.of("bread", 2));
        }
        if (age < 90) return false;
        if (worker == null) {
            check(age < 900, "No observed flat planting ground before dispatch");
            var soil = tasks.claims().sighted(START.getX() + 4, START.getZ());
            if (!p.onGround() || !h.onGround() || soil == null || !soil.block().equals("grass_block")) return false;
            command.accept("mode Demeter civilization");
            start(server, p);
            return false;
        }
        if (end != null || !tasks.current(carrier, id) || tasks.job(carrier) != worker || !site.volunteers(carrier))
            throw failure("Original volunteer released", p, h);
        if (age > 3200) throw failure("Timed out", p, h);
        Skill child = field(worker.getClass(), worker, "child");
        if (injured == 0) {
            if (age > 950) throw failure("No approach to interrupt", p, h);
            if (child == null || child != field(worker.getClass(), worker, "siteApproach")) return false;
            check(site.away(p.blockPosition()) > 12 && p.onGround() && MealRun.spare(h), "Unexpected approach setup");
            // Single test injury before the approach advances. Reflexes must interrupt the actual Worker.
            injured = age;
            p.setHealth(4);
            p.getFoodData().setFoodLevel(16);
            p.getFoodData().setSaturation(0);
            command.accept("mode Hermes civilization");
            return false;
        }
        if (resumed == 0) {
            if (age - injured > 1200) throw failure("No meal and resume", p, h);
            check(p.getInventory().countItem(Items.SPRUCE_LOG) == 4
                    && p.getInventory().countItem(Items.SPRUCE_SAPLING) == 1, "Cargo changed during relief");
            yielded |= !tasks.assigned(carrier, worker) && reflexes.state(carrier).startsWith("survival RECOVER");
            sent |= tasks.job(donor) instanceof MealRun;
            picked |= sent && h.getInventory().countItem(Items.BREAD) == 1 && p.getInventory().countItem(Items.BREAD) == 1
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 1;
            ate |= picked && p.getInventory().countItem(Items.BREAD) == 0
                    && p.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 1 && p.getFoodData().getFoodLevel() >= 18;
            if (!tasks.assigned(carrier, worker)) return false;
            if (!yielded || !ate || p.getHealth() <= 6) throw failure("Resumed without verified recovery", p, h);
            resumed = age;
            Olympus.LOG.info("SEED_MEAL delivered=1 eaten=1 hp={} resumed={} at={}", p.getHealth(), age, p.blockPosition());
        }
        arrived |= p.onGround() && !p.isInLiquid() && site.away(p.blockPosition()) <= 10;
        if (child instanceof SiteTimber trees) {
            if (planting == null) {
                planting = trees;
                patch = field(SiteTimber.class, trees, "patch");
                var seen = tasks.claims().sighted(patch.getX(), patch.getZ());
                check(arrived && seen != null && seen.y() == patch.getY() - 1 && seen.block().equals("grass_block")
                        && !tasks.claims().inYard(patch), "No observed outside-yard patch on return " + patch);
                Olympus.LOG.info("SEED_PLANTING volunteer={} at={} patch={} ticks={}", carrier.alias(), p.blockPosition(), patch, age);
            }
            return false;
        }
        if (planting == null) {
            if (age - resumed > 1200 || p.getInventory().countItem(Items.SPRUCE_LOG) != 4)
                throw failure("Worker did not select planting with the returned load", p, h);
            return false;
        }
        // The Worker has stopped its child. Inspect its receipt without selecting a patch or driving any planting.
        Replant use = field(SiteTimber.class, planting, "plant");
        var root = use == null ? null : use.plantedAt();
        if (root == null || p.getInventory().countItem(Items.SPRUCE_LOG) != 4
                || p.getInventory().countItem(Items.SPRUCE_SAPLING) != 0
                || p.getStats().getValue(Stats.ITEM_USED, Items.SPRUCE_SAPLING) != 1
                || tasks.claims().inYard(root) || tasks.claims().inUse(p, root)
                || !Sight.spots(p, root) || !p.level().getBlockState(root).is(Blocks.SPRUCE_SAPLING))
            throw failure("No verified paid sapling at " + root + " after " + planting.detail(), p, h);
        tasks.cancel(carrier, p);
        check(end != null && end.id().equals(id) && !site.volunteers(carrier), "Volunteer cleanup failed");
        tasks.claims().releaseYard(site);
        archive.close();
        Olympus.LOG.info("LAB_RESULT seed-meal ticks={} resumed={} logs=4 planted=1 root={}", age, resumed, root);
        return true;
    }

    private void start(MinecraftServer server, EntityPlayerMPFake p) {
        // A single unbuilt layer leaves 102 spruce logs due. The core builder has not arrived.
        var cells = new short[6 * 17];
        Arrays.fill(cells, (short) 1);
        var model = new SchematicFile.Model("schem", 6, 1, 17, List.of("minecraft:air", "minecraft:spruce_log"),
                cells, cells.length, 0, 0, 0, 1);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-seed-meal.schem", model, recipes, Map.of());
        archive = new SchematicArchive(Path.of("seed-meal.json"));
        site = new SchematicBuild(plan, CORNER, List.of(new Agent("Atlas", "Atlas")), tasks, archive, recipes, null);
        tasks.claims().reserveYard(site, site.area());
        worker = site.volunteer(carrier, p);
        check(worker != null && site.volunteers(carrier), "No volunteer at the staging point");
        tasks.start(carrier, p, id, worker, result -> end = result);
    }

    private AssertionError failure(String reason, EntityPlayerMPFake p, EntityPlayerMPFake h) {
        return new AssertionError(reason + " tick=" + age + " hp=" + p.getHealth() + " food=" + p.getFoodData().getFoodLevel()
                + " yielded=" + yielded + " donor=" + tasks.state(donor) + " bread=" + h.getInventory().countItem(Items.BREAD)
                + " sent=" + sent + " picked=" + picked + " ate=" + ate + " resumed=" + resumed + " arrived=" + arrived
                + " logs=" + p.getInventory().countItem(Items.SPRUCE_LOG) + " seeds=" + p.getInventory().countItem(Items.SPRUCE_SAPLING)
                + " away=" + site.away(p.blockPosition()) + " attemptedPlant=" + ((int) field(worker.getClass(), worker, "nextPlant") > 0)
                + " at=" + p.blockPosition() + " patch=" + patch + " recovery=" + reflexes.state(carrier)
                + " worker=" + worker.detail() + " end=" + end);
    }
}
