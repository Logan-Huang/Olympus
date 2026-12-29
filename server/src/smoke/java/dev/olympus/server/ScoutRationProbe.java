package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Compare -PlabCase=loaf and empty. Only observe after the single arrow. */
public final class ScoutRationProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final BlockPos TABLE = START.west();
    private final String scene = System.getProperty("olympus.test.labCase", "loaf");
    private final boolean paid = scene.equals("loaf");
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private Reflexes reflexes;
    private Workbench bake;
    private MaterialTrip trip;
    private Arrow arrow;
    private int ticks, staged, shot, hits, other, hurt, paused, checkpoint, using, ate, requested, resumed;
    private float wound;
    private Vec3 release;
    private double advance;

    @Override public int limit() { return 5400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            check(paid || scene.equals("empty"), "Use loaf or empty");
            check(level.getSeed() == 20261217L, "Expected disposable SiteLab");
            server.tickRateManager().setTickRate(100);
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14_000);
            command.accept("spawn Atlas");
            return false;
        }
        if (staged == 0) {
            p = SiteStage.player(server, scout);
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas true");
            tasks = StockProbe.tasks();
            AgentManager manager = field(Olympus.class, null, "manager");
            reflexes = field(AgentManager.class, manager, "reflexes");
            check(p.getInventory().isEmpty() && tasks.claims().sites().isEmpty()
                    && tasks.storage().entries().isEmpty(), "Expected fresh solo scene");
            SiteStage.put(p, START);
            level.setBlock(TABLE, Blocks.CRAFTING_TABLE.defaultBlockState(), 2);
            SiteStage.kit(p, paid ? Map.of("wheat", 3) : Map.of());
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(12);
            if (paid) bake = new Workbench(tasks.claims(), new Craft("bread", 1), TABLE, null);
            ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
                if (entity != p || blocked || taken <= 0) return;
                if (arrow != null && source.getDirectEntity() == arrow) hits++;
                else other++;
            });
            staged = ticks;
            return false;
        }
        long time = Math.floorMod(level.getOverworldClockTime(), 24_000L);
        if (time < 13_000 || time >= 23_000 || server.getPlayerList().getPlayerCount() != 1
                || other != 0 || hits > 1 || !p.isAlive() || !Survival.allowed(scout, p))
            unexercised("lost quiet solo night");
        if (trip == null) {
            if (ticks - staged < 20 || !p.onGround()) return false;
            if (bake != null) {
                var outcome = bake.tick(p);
                if (outcome == Skill.Outcome.RUNNING) return false;
                bake.stop(p);
                check(outcome == Skill.Outcome.SUCCESS, "Failed paid bake " + bake.detail());
                bake = null;
            }
            if (ticks - staged < 60) return false;
            check(p.blockPosition().equals(START) && !tasks.busy(scout) && tasks.claims().availableStation(p, TABLE)
                    && p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                    && p.getInventory().countItem(Items.WHEAT) == 0 && bread() == (paid ? 1 : 0)
                    && p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD) == bread(), "Wrong payment or station");
            command.accept("mode Atlas civilization");
            trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 46, START, START.offset(1, 1, 1),
                    15 ^ (1 << Direction.EAST.get2DDataValue()));
            tasks.start(scout, p, job, trip, ignored -> {});
            return false;
        }
        boolean same = tasks.current(scout, job) && tasks.job(scout) == trip;
        boolean active = tasks.assigned(scout, trip);
        int used = p.getStats().getValue(Stats.ITEM_USED, Items.BREAD);
        int food = p.getFoodData().getFoodLevel();
        float hp = p.getHealth();
        if (shot == 0) {
            if (!same || trip.homebound() || ticks > 4600 || food != 17 || hp != 20
                    || used != 0 || bread() != (paid ? 1 : 0) || p.isUsingItem())
                unexercised("lost matched outbound conditions");
            if (!active || range() < 210 || trip.farthest() < 200 || !p.onGround()
                    || !(field(MaterialTrip.class, trip, "child") instanceof Walk)
                    || !"OUT".equals(field(MaterialTrip.class, trip, "step").toString())) return false;
            check(p.getArmorValue() == 0 && p.getOffhandItem().isEmpty() && p.getInventory().getFreeSlot() >= 0
                    && p.getInventory().getNonEquipmentItems().stream().allMatch(i -> i.isEmpty() || i.is(Items.BREAD)),
                    "Unexpected protection or supplies");
            // A single full-speed noncritical arrow. No shooter left nearby to renew the threat.
            var bow = new ItemStack(Items.BOW);
            bow.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.POWER), 5);
            // A tick ahead of a runner, who is out from under it otherwise.
            var ahead = p.position().add(p.getDeltaMovement().horizontal());
            arrow = new Arrow(level, ahead.x, ahead.y + 3.1, ahead.z, new ItemStack(Items.ARROW), bow);
            arrow.shoot(0, -1, 0, 3, 0);
            check(level.addFreshEntity(arrow), "Could not stage arrow");
            shot = ticks;
            Olympus.LOG.info("LAB_PROGRESS scene=scoutRation case={} job={} shot={} night={} out={} hp={} food={} saturation={} bread={}",
                    scene, job, shot, time, range(), hp, food, p.getFoodData().getSaturationLevel(), bread());
            return false;
        }
        if (hurt == 0) {
            if (hits == 0 && ticks - shot < 8) return false;
            if (hits != 1 || hp > 6 || range() <= 200 || food != 17 || used != 0 || bread() != (paid ? 1 : 0))
                unexercised("missing matched critical wound");
            hurt = ticks;
            wound = hp;
            Olympus.LOG.info("LAB_PROGRESS scene=scoutRation case={} hurt={} out={} hp={} food={} state={}",
                    scene, hurt, range(), wound, food, reflexes.state(scout));
        }
        int age = ticks - hurt;
        check(same, "Lost original expedition at +" + age + " state=" + reflexes.state(scout));
        int work = field(MaterialTrip.class, trip, "ticks");
        if (!active && paused == 0) {
            paused = ticks;
            checkpoint = work;
        }
        if (reflexes.requestsFood(scout) && requested == 0) requested = ticks;
        if (!active && p.isUsingItem() && p.getUseItem().is(Items.BREAD) && using == 0) using = ticks;
        if (used == 1 && ate == 0) {
            check(paid && using > 0 && food > 17 && bread() == 0, "Missing physical meal");
            ate = ticks;
        }
        if (active && paused > 0 && resumed == 0) {
            check(ate > 0 && hp > 6, "Resumed without eating and recovering at +" + age);
            resumed = ticks;
            release = p.position();
        }
        if (resumed > 0 && active) advance = Math.max(advance, p.position().distanceTo(release));
        if (age < 600) return false;
        Olympus.LOG.info("LAB_RESULT scene=scoutRation case={} job={} quiet={} hits={} wound={} paused={} request={} "
                        + "using={} ate={} used={} bread={} hp={} food={} resumed={} work={} advance={} homebound={} out={} state={}",
                scene, job, age, hits, wound, paused, requested, using, ate, used, bread(), hp, food, resumed,
                work - checkpoint, advance, trip.homebound(), range(), reflexes.state(scout));
        check(paused >= hurt && arrow.isRemoved() && bread() == 0 && p.getInventory().isEmpty()
                && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 0
                && p.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD) == 0, "Missing interruption or changed stock");
        if (paid) check(used == 1 && ate > using && resumed >= ate && active && work > checkpoint && advance > 3,
                "Missing paid meal and physical same-trip continuation");
        else check(used == 0 && using == 0 && hp == wound && food == 17 && requested >= hurt
                && reflexes.requestsFood(scout) && !active && resumed == 0 && work == checkpoint,
                "Expected unresolved request on the same paused expedition");
        return true;
    }

    private int bread() { return p.getInventory().countItem(Items.BREAD); }
    private double range() { return Math.hypot(p.getX() - START.getX() - .5, p.getZ() - START.getZ() - .5); }

    private void unexercised(String reason) {
        Olympus.LOG.info("LAB_RESULT scene=scoutRation case={} outcome=NOT_EXERCISED reason={} tick={} shot={} hits={} "
                        + "other={} out={} hp={} food={} bread={} used={} state={}", scene, reason, ticks, shot, hits,
                other, range(), p.getHealth(), p.getFoodData().getFoodLevel(), bread(),
                p.getStats().getValue(Stats.ITEM_USED, Items.BREAD), reflexes.state(scout));
        throw new AssertionError("Scout ration comparison not exercised: " + reason);
    }
}
