package dev.olympus.server;

import dev.olympus.server.TechBuild.CreeperFarm;
import dev.olympus.server.TechBuild.Facing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Phase 160. A fixture-placed (test only) creeper farm on a disposable flat world in daylight, with
 * Atlas AFK in the collection room. Natural spawning is vanilla. Measures gunpowder in the chest.
 */
public final class CreeperFarmProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int MEASURE = Integer.getInteger("olympus.test.creeperTicks", 12_000);
    private enum Stage { MOVE, BUILD, SETTLE, MEASURE }
    private Stage stage = Stage.MOVE;
    private int elapsed;
    private TechPlan plan;
    private BlockPos origin;
    private BlockPos chest;
    private AABB platform;
    private AABB hopper;
    private final Set<UUID> creepers = new HashSet<>();
    private final TreeMap<String, Integer> intruders = new TreeMap<>();
    private final Set<UUID> intruderIds = new HashSet<>();
    private int survivors;
    private int peak;
    private int culled;

    private static void check(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(atlas != null && atlas.isAlive(), "Atlas died in " + stage);
        var level = (ServerLevel) atlas.level();
        ++elapsed;
        switch (stage) {
            case MOVE -> {
                if (elapsed == 1) {
                    server.tickRateManager().setTickRate(70);
                    var rules = level.getGameRules();
                    rules.set(GameRules.ADVANCE_TIME, false, server);
                    level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                            .getOrThrow(WorldClocks.OVERWORLD), 6000L);
                    plan = TechDesigns.plan(new CreeperFarm(7, 2, 24, Facing.SOUTH));
                    // Away from world spawn, in chunks that cannot spawn slimes.
                    int x = 88;
                    while (slimy(level, x, -8)) x += 16;
                    origin = new BlockPos(x, -61, -8);
                    var stand = plan.mark("stand");
                    atlas.snapTo(Vec3.atBottomCenterOf(origin.offset(stand.x(), stand.y(), stand.z())), 0, 0);
                    atlas.connection.resetPosition();
                    LOG.info("CREEPERFARM origin={} size={}x{}x{} blocks={}", origin.toShortString(), plan.width(),
                            plan.height(), plan.depth(), plan.cells().size());
                    return false;
                }
                if (elapsed < 60) return false;
                stage = Stage.BUILD;
                elapsed = 0;
            }
            case BUILD -> {
                // TEST ONLY: place the plan's blocks directly. The crew builds it in survival.
                TechFixture.place(level, origin, plan, c -> true);
                var c = plan.mark("chest");
                chest = origin.offset(c.x(), c.y(), c.z());
                var h = plan.mark("collect");
                var top = plan.mark("platform");
                platform = new AABB(origin.getX(), origin.getY() + top.y() - 2, origin.getZ(), origin.getX() + plan.width(),
                        origin.getY() + plan.height(), origin.getZ() + plan.depth());
                hopper = new AABB(origin.offset(h.x(), h.y(), h.z())).expandTowards(0, 1, 0);
                stage = Stage.SETTLE;
                elapsed = 0;
            }
            case SETTLE -> {
                if (elapsed < 120) return false;
                var wrong = TechFixture.fluidMismatches(level, origin, plan);
                check(wrong.isEmpty(), "Channels did not settle as planned: " + wrong.subList(0, Math.min(4, wrong.size())));
                var top = plan.mark("platform");
                var lane = origin.offset(top.x() + 1, top.y() + 1, top.z() + 1);
                check(level.getMaxLocalRawBrightness(lane) == 0, "Spawning lane is lit: " + level.getMaxLocalRawBrightness(lane));
                var rules = level.getGameRules();
                rules.set(GameRules.SPAWN_MOBS, true, server);
                rules.set(GameRules.SPAWN_MONSTERS, true, server);
                stage = Stage.MEASURE;
                elapsed = 0;
            }
            case MEASURE -> {
                check(atlas.getHealth() >= 18, "Atlas was hurt in the collection room: " + atlas.getHealth());
                if (elapsed % 20 == 0) {
                    // TEST ONLY: this superflat world lies wholly below y 40, so every slime chunk spawns
                    // slimes in daylight and they fill the monster cap. A real site has few spawnable spaces.
                    for (var slime : level.getEntities(net.minecraft.world.entity.EntityTypes.SLIME, s -> true)) {
                        slime.discard();
                        culled++;
                    }
                }
                if (elapsed % 10 == 0) {
                    int alive = 0;
                    for (var mob : level.getEntitiesOfClass(Mob.class, platform, m -> m instanceof Enemy)) {
                        if (mob instanceof Creeper) {
                            creepers.add(mob.getUUID());
                            alive++;
                        } else if (intruderIds.add(mob.getUUID())) {
                            intruders.merge(mob.getType().toShortString(), 1, Integer::sum);
                        }
                    }
                    peak = Math.max(peak, alive);
                    for (var survivor : level.getEntitiesOfClass(Creeper.class, hopper, Creeper::isAlive)) {
                        if (survivor.onGround()) survivors++;
                    }
                }
                if (elapsed % 2000 == 0) {
                    int monsters = 0;
                    for (var e : level.getAllEntities()) if (e instanceof Enemy && e.isAlive()) monsters++;
                    LOG.info("CREEPERFARM progress ticks={} gunpowder={} creepers={} monstersLoaded={} slimesCulled={}", elapsed,
                            count(level, chest), creepers.size(), monsters, culled);
                }
                if (elapsed < MEASURE) return false;
                int gunpowder = count(level, chest);
                double hours = MEASURE / 1000.0;
                LOG.info("CREEPERFARM arm=7 layers=2 drop=24 ticks={} gunpowder={} perHour={} creepersSpawned={} peakInside={} "
                                + "otherHostilesInside={} survivedFall={} atlasHealth={} slimesCulled={}",
                        MEASURE, gunpowder, String.format(java.util.Locale.ROOT, "%.2f", gunpowder / hours), creepers.size(),
                        peak, intruders, survivors, atlas.getHealth(), culled);
                check(intruders.isEmpty(), "Non-creeper hostiles spawned inside: " + intruders);
                check(survivors == 0, "A creeper survived the fall");
                check(creepers.size() >= 3 && gunpowder >= 2, "Too little gunpowder: " + gunpowder + " from " + creepers.size());
                return true;
            }
        }
        return false;
    }

    private static boolean slimy(ServerLevel level, int x, int z) {
        for (int cx = x >> 4; cx <= (x + 17) >> 4; cx++) for (int cz = z >> 4; cz <= (z + 17) >> 4; cz++)
            if (WorldgenRandom.seedSlimeChunk(cx, cz, level.getSeed(), 987234911L).nextInt(10) == 0) return true;
        return false;
    }

    private static int count(ServerLevel level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof Container box)) return 0;
        int total = 0;
        for (int i = 0; i < box.getContainerSize(); i++) if (box.getItem(i).is(Items.GUNPOWDER)) total += box.getItem(i).getCount();
        return total;
    }
}
