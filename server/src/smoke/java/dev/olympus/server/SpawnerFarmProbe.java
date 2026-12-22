package dev.olympus.server;

import dev.olympus.server.TechBuild.Facing;
import dev.olympus.server.TechBuild.Mob;
import dev.olympus.server.TechBuild.SpawnerFarm;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Phase 161. A disposable flat world gets a fixture dungeon with a real skeleton spawner. Atlas must
 * see it through FieldOfView before the desk accepts the farm. The farm is then fixture-placed (test
 * only) and Atlas finishes skeletons at the window with the shipped KillSpot skill.
 */
public final class SpawnerFarmProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int MEASURE = 6000;
    private final SpawnerSightProbe sight = Boolean.getBoolean("olympus.test.spawnerSight") ? new SpawnerSightProbe() : null;
    private enum Stage { DUNGEON, SIGHT, APPROVE, BUILD, SETTLE, FARM, DONE }
    private Stage stage = Stage.DUNGEON;
    private int ticks;
    private int elapsed;
    private BlockPos spawner;
    private TechPlan plan;
    private BlockPos origin;
    private BlockPos chest;
    private BlockPos kill;
    private AABB room;
    private int startXp;
    private float lowest = 20;
    private final Set<UUID> seen = new HashSet<>();
    private final Set<UUID> tracked = new HashSet<>();
    private final Set<UUID> fell = new HashSet<>();
    private int deaths;

    private static void check(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) throws java.io.IOException {
        if (sight != null) return sight.tick(server, command);
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(atlas != null && atlas.isAlive(), "Atlas died in " + stage);
        var level = (ServerLevel) atlas.level();
        ++ticks;
        ++elapsed;
        switch (stage) {
            case DUNGEON -> {
                if (elapsed == 1) {
                    server.tickRateManager().setTickRate(70);
                    var rules = level.getGameRules();
                    rules.set(GameRules.SPAWNER_BLOCKS_WORK, false, server);
                    rules.set(GameRules.ADVANCE_TIME, false, server);
                    level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                            .getOrThrow(WorldClocks.OVERWORLD), 6000L);
                    spawner = new BlockPos(24, -30, 24);
                    return false;
                }
                if (elapsed < 10) return false;
                // TEST ONLY: a closed vanilla-style dungeon box around a real skeleton spawner. This
                // superflat world has no rock, so the box and later the farm's casing stand in the air.
                for (int x = -4; x <= 4; x++) for (int y = -2; y <= 4; y++) for (int z = -4; z <= 4; z++) {
                    var pos = spawner.offset(x, y, z);
                    boolean shell = Math.abs(x) == 4 || Math.abs(z) == 4 || y == -2 || y == 4;
                    var block = shell ? Blocks.COBBLESTONE : y == -1 ? Blocks.MOSSY_COBBLESTONE : Blocks.AIR;
                    level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_ALL);
                }
                level.setBlock(spawner, Blocks.SPAWNER.defaultBlockState(), Block.UPDATE_ALL);
                check(level.getBlockEntity(spawner) instanceof SpawnerBlockEntity, "No spawner entity");
                ((SpawnerBlockEntity) level.getBlockEntity(spawner)).setEntityId(EntityTypes.SKELETON, RandomSource.create(7));
                atlas.snapTo(Vec3.atBottomCenterOf(spawner.offset(2, 0, 2)), 135, 10);
                atlas.connection.resetPosition();
                atlas.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                // A desk must refuse a farm before anyone has seen the spawner.
                var desk = new TechnicalDesk(Path.of("config"));
                boolean refused = false;
                try {
                    desk.preview(server, "spawner_xp/skeleton/south/11/latest");
                } catch (IllegalStateException expected) {
                    refused = expected.getMessage().contains("Nobody has seen");
                }
                check(refused, "Previewed a farm around an unseen spawner");
                next(Stage.SIGHT);
            }
            case SIGHT -> {
                check(elapsed < 1200, "Atlas never noticed the spawner");
                var sighting = KnownSpawners.of(server).at("minecraft:overworld", spawner);
                if (sighting == null) return false;
                check(sighting.mob().equals("skeleton") && sighting.witness().equals("Atlas"), "Wrong sighting " + sighting);
                LOG.info("SPAWNER sighted after {} ticks: {}", elapsed, sighting);
                // A mismatched mob and a spawner nobody saw are both refused.
                var desk = new TechnicalDesk(Path.of("config"));
                for (var wrong : new String[]{"spawner_xp/zombie/south/11/24,-30,24", "spawner_xp/skeleton/south/11/30,-30,24"}) {
                    boolean refused = false;
                    try {
                        desk.preview(server, wrong);
                    } catch (IllegalStateException expected) {
                        refused = true;
                    }
                    check(refused, "Accepted " + wrong);
                }
                command.accept("technical spawners");
                command.accept("technical preview spawner_xp/skeleton/south/11/24,-30,24");
                next(Stage.APPROVE);
            }
            case APPROVE -> {
                if (elapsed == 1) command.accept("technical approve");
                var file = Path.of("config", "olympus-blueprints", "spawner_xp-skeleton-south-11-24_-30_24.schem");
                check(elapsed < 400, "The approved schematic was not saved");
                if (!Files.isRegularFile(file)) return false;
                var bytes = Files.readAllBytes(file);
                check(bytes.length > 100 && (bytes[0] & 0xff) == 0x1f && (bytes[1] & 0xff) == 0x8b, "Not a gzip schematic");
                var live = Path.of("olympus-live.json");
                if (!Files.isRegularFile(live)) return false;
                var frame = Files.readString(live);
                if (!frame.contains("\"code\":\"spawner_xp/skeleton/south/11/24,-30,24\"") || !frame.contains("\"approved\":true")
                        || !frame.contains("\"file\":\"spawner_xp-skeleton-south-11-24_-30_24.schem\"")) return false;
                // Keep the desktop's view of this exact frame for schema checks after the run.
                Files.writeString(Path.of("technical-live.json"), frame);
                plan = TechDesigns.plan(new SpawnerFarm(Mob.SKELETON, Facing.SOUTH, 11, new TechBuild.Anchor(24, -30, 24)));
                var mark = plan.mark("spawner");
                origin = spawner.offset(-mark.x(), -mark.y(), -mark.z());
                LOG.info("SPAWNER schematic {} bytes, live snapshot shows the preview", bytes.length);
                next(Stage.BUILD);
            }
            case BUILD -> {
                // TEST ONLY: dig the farm into rock and place its blocks directly.
                TechFixture.encase(level, origin, plan, 2);
                TechFixture.place(level, origin, plan, c -> true);
                var stand = origin.offset(plan.mark("stand").x(), plan.mark("stand").y(), plan.mark("stand").z());
                chest = origin.offset(plan.mark("chest").x(), plan.mark("chest").y(), plan.mark("chest").z());
                kill = origin.offset(plan.mark("kill").x(), plan.mark("kill").y(), plan.mark("kill").z());
                room = new AABB(spawner).inflate(4.5, 3, 4.5);
                check(level.getBlockState(spawner).is(Blocks.SPAWNER), "The fixture replaced the spawner");
                atlas.snapTo(Vec3.atBottomCenterOf(stand), 0, 0);
                atlas.connection.resetPosition();
                next(Stage.SETTLE);
            }
            case SETTLE -> {
                if (elapsed < 120) return false;
                var wrong = TechFixture.fluidMismatches(level, origin, plan);
                check(wrong.isEmpty(), "Water did not settle as planned: " + wrong.subList(0, Math.min(4, wrong.size())));
                check(level.getMaxLocalRawBrightness(spawner.above()) == 0, "Spawn room is lit");
                level.getGameRules().set(GameRules.SPAWNER_BLOCKS_WORK, true, server);
                startXp = atlas.totalExperience;
                command.accept("technical kill Atlas");
                next(Stage.FARM);
            }
            case FARM -> {
                lowest = Math.min(lowest, atlas.getHealth());
                check(atlas.getHealth() >= 12, "Atlas was hurt at the window: " + atlas.getHealth());
                for (var skeleton : level.getEntitiesOfClass(AbstractSkeleton.class, room, s -> true)) seen.add(skeleton.getUUID());
                var cell = new AABB(kill.getX(), kill.getY() - 0.5, kill.getZ(), kill.getX() + 1, kill.getY() + 2, kill.getZ() + 1);
                for (var skeleton : level.getEntitiesOfClass(AbstractSkeleton.class, cell, s -> true)) {
                    if (fell.add(skeleton.getUUID())) tracked.add(skeleton.getUUID());
                }
                for (var it = tracked.iterator(); it.hasNext(); ) {
                    var entity = level.getEntity(it.next());
                    if (entity == null || !entity.isAlive()) {
                        deaths++;
                        it.remove();
                    }
                }
                if (elapsed < MEASURE) return false;
                int xp = atlas.totalExperience - startXp;
                int bones = count(level, chest, Items.BONE) + atlas.getInventory().countItem(Items.BONE);
                int arrows = count(level, chest, Items.ARROW) + atlas.getInventory().countItem(Items.ARROW);
                int chestBones = count(level, chest, Items.BONE);
                LOG.info("SPAWNERFARM fall=11 ticks={} spawned={} reachedWindow={} died={} xp={} levels={} bones={} chestBones={} arrows={} lowestHealth={}",
                        MEASURE, seen.size(), fell.size(), deaths, xp, atlas.experienceLevel, bones, chestBones, arrows, lowest);
                check(seen.size() >= 4 && fell.size() >= 3, "Too few skeletons reached the window: " + seen.size() + "/" + fell.size());
                check(deaths >= 3 && xp >= 15, "Too few kills: " + deaths + " xp " + xp);
                check(chestBones + count(level, chest, Items.ARROW) > 0, "Nothing reached the chest");
                next(Stage.DONE);
                return true;
            }
            case DONE -> { return true; }
        }
        return false;
    }

    private void next(Stage stage) {
        this.stage = stage;
        elapsed = 0;
    }

    private static int count(ServerLevel level, BlockPos pos, net.minecraft.world.item.Item item) {
        if (!(level.getBlockEntity(pos) instanceof Container box)) return 0;
        int total = 0;
        for (int i = 0; i < box.getContainerSize(); i++) if (box.getItem(i).is(item)) total += box.getItem(i).getCount();
        return total;
    }
}
