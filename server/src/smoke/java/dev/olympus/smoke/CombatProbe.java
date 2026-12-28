package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static dev.olympus.smoke.ServerScenario.check;

/**
 * Isolated arena on a disposable flat world. The fixture supplies gear, places mobs and stages one
 * neutral provocation. Every swing, shot, block, kill and point of wear is vanilla.
 */
final class CombatProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private enum Stage { NEUTRAL, BOW, SHIELD, PACK, CREEPER, STOP, ASSIST, ARM, FIST, KITE, WOUNDED, NIGHT }
    private static final Stage LAST = Stage.NIGHT;
    private static final List<String> NIGHT_CREW = List.of("AI.Atlas", "AI.Ares", "AI.Athena", "AI.Apollo");
    private Stage stage = Stage.NEUTRAL;
    private int ticks;
    private Vec3 start;
    private final List<Mob> mobs = new ArrayList<>();
    private final InterceptProbe interception = new InterceptProbe();
    private Mob bystander;
    private Mob pet;
    private BlockPos log;
    private int provokedAt;
    private int waited;
    private int blockedBefore;
    private int shieldTries;
    private int stoppedAt;
    private float frozen;
    private float lowest = 20;
    private final StringBuilder report = new StringBuilder();
    private final List<Mob> sealed = new ArrayList<>();
    private final List<BlockPos> shell = new ArrayList<>();
    private BlockPos second;
    private long logOffset;
    private double worstMspt;
    private double msptSum;
    private int msptSamples;
    private int cleared;
    private double farthest;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(atlas != null && atlas.isAlive(), "Atlas died in " + stage + (atlas == null ? "" : " at " + atlas.position()));
        var level = atlas.level();
        ++ticks;
        String night = System.getProperty("olympus.test.swarmDefense", "");
        if (night.equals("intercept")) return interception.tick(server, atlas, command);
        if (night.equals("dive") || night.equals("bareDive")) return dive(server, atlas, command, night.equals("bareDive"));
        if (night.equals("gap")) return gap(server, atlas, command);
        if (night.equals("standoff") || night.equals("bridge")) return standoff(server, atlas, command);
        if (night.equals("smelter")) return smelter(server, atlas, command);
        if (night.equals("flanked")) return flanked(server, atlas, command);
        if (Boolean.getBoolean("olympus.test.cornerDefense")) return corner(server, atlas, command);
        if (Boolean.getBoolean("olympus.test.skeletonDefense")) return skeleton(server, atlas, command);
        if (Boolean.getBoolean("olympus.test.spawnDefense")) return corner(server, atlas, command);
        if (Boolean.getBoolean("olympus.test.swarmDefense")) return escape(server, atlas, command);
        if (ticks == 1) {
            if (start == null) {
                server.tickRateManager().setTickRate(60);
                start = Vec3.atBottomCenterOf(atlas.blockPosition());
            }
            command.accept("stop");
            reset(level, atlas);
            command.accept("combat Atlas true");
            command.accept("resume");
            return false;
        }
        if (ticks < 15) return false;
        if (ticks == 15) {
            if (stage == Stage.NIGHT && !crewReady(server, command)) {
                check(++waited < 600, "Night crew did not join");
                ticks = 14;
                return false;
            }
            lowest = atlas.getHealth();
            setup(server, level, atlas, command);
            return false;
        }
        lowest = Math.min(lowest, atlas.getHealth());
        boolean done = switch (stage) {
            case NEUTRAL -> neutral(level, atlas);
            case BOW -> bow(atlas);
            case SHIELD -> shield(atlas);
            case PACK -> pack(atlas);
            case CREEPER -> creeper(atlas);
            case STOP -> stop(level, atlas, command);
            case ASSIST -> assist(server, atlas, command);
            case ARM -> arm(atlas);
            case FIST -> fist(atlas);
            case KITE -> kite(server, atlas, command);
            case WOUNDED -> wounded(atlas);
            case NIGHT -> night(server, level, command);
        };
        if (!done) return false;
        clear(level);
        if (stage == LAST) {
            for (var name : NIGHT_CREW) command.accept("combat " + name.substring(3) + " false");
            LOG.info("COMBAT {}", report.toString().trim());
            return true;
        }
        stage = Stage.values()[stage.ordinal() + 1];
        ticks = 0;
        return false;
    }

    /** Keep both sides of these duels inside the same vanilla protected area. */
    static Vec3 duelStart(MinecraftServer server, ServerPlayer p) {
        if (!Boolean.getBoolean("olympus.test.spawnDefense")) return Vec3.atBottomCenterOf(p.blockPosition());
        var from = p.level().getRespawnData().pos().atY(p.getBlockY()).north(7);
        check(server.isUnderSpawnProtection(p.level(), from, p)
                && server.isUnderSpawnProtection(p.level(), from.south(14), p), "Expected vanilla spawn protection");
        return Vec3.atBottomCenterOf(from);
    }

    /** A hungry night worker must interrupt a real swoop, even below the
     * normal fighting threshold. No scripted mob motion or damage. */
    private boolean dive(MinecraftServer server, ServerPlayer p, Consumer<String> command, boolean bare) {
        var level = p.level();
        if (ticks == 1) {
            server.tickRateManager().setTickRate(100);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(WorldClocks.OVERWORLD), 18000L);
            command.accept("stop");
            start = duelStart(server, p);
            stage = Stage.FIST;
            reset(level, p);
            p.getStats().setValue(p, Stats.CUSTOM.get(Stats.TIME_SINCE_REST), 100_000);
            p.setHealth(3);
            p.getFoodData().setFoodLevel(16);
            p.getFoodData().setSaturation(0);
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            if (!bare) p.getInventory().setItem(6, new ItemStack(Items.STONE_SWORD));
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 15) return false;
        if (mobs.isEmpty()) {
            var phantom = EntityTypes.PHANTOM.spawn(level, p.blockPosition().offset(6, 12, 2), EntitySpawnReason.EVENT);
            check(phantom != null && p.hasLineOfSight(phantom), "No visible phantom");
            phantom.setTarget(p);
            mobs.add(phantom);
        }
        var phantom = mobs.getFirst();
        check(ticks < 1800 && p.getHealth() == 3 && p.getInventory().countItem(Items.DIAMOND) == 1,
                "Missed the dive at " + p.position() + " health " + p.getHealth() + " ticks " + ticks);
        if (stoppedAt == 0) {
            var source = phantom.getLastDamageSource(2);
            if (source == null || source.getDirectEntity() != p) return false;
            check(bare ? p.getMainHandItem().isEmpty()
                    : p.getMainHandItem().is(Items.STONE_SWORD) && p.getMainHandItem().getDamageValue() > 0,
                    "Wrong counter");
            LOG.info("DIVE counter bare={} ticks={} hp={} remaining={} wear={}", bare, ticks,
                    p.getHealth(), phantom.getHealth(), p.getMainHandItem().getDamageValue());
            stoppedAt = ticks;
        }
        return ticks >= stoppedAt + 40;
    }

    /** Reproduce a blocked archer approach above a cut. The other bank
     * is one block lower and the initial gap is beyond attack reach. */
    private boolean gap(MinecraftServer server, ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        if (ticks == 1) {
            server.tickRateManager().setTickRate(80);
            command.accept("stop");
            start = duelStart(server, p);
            stage = Stage.FIST;
            reset(level, p);
            var origin = BlockPos.containing(start);
            for (int x = -6; x <= 6; x++) for (int z = 1; z <= 5; z++) {
                level.setBlockAndUpdate(origin.offset(x,-1,z), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(origin.offset(x,-2,z), z < 3
                        ? Blocks.LAVA.defaultBlockState() : Blocks.STONE.defaultBlockState());
            }
            p.setHealth(4);
            p.getFoodData().setFoodLevel(15);
            p.getFoodData().setSaturation(0);
            p.getInventory().setItem(0, new ItemStack(Items.STONE_SWORD));
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 15) return false;
        if (mobs.isEmpty()) {
            var skeleton = archer(level, start.add(0,-1,3.52), true);
            check(p.hasLineOfSight(skeleton) && !p.isWithinEntityInteractionRange(skeleton, 0), "Invalid starting gap");
            mobs.add(skeleton);
        }
        var skeleton = mobs.getFirst();
        check(ticks < 100 && p.getHealth() == 4 && !p.isInLava() && p.onGround()
                && p.blockPosition().equals(BlockPos.containing(start)), "Unsafe or stalled crossing " + p.position());
        var source = skeleton.getLastDamageSource(2);
        if (source == null || source.getDirectEntity() != p) return false;
        check(p.getMainHandItem().getDamageValue() > 0 && p.isWithinEntityInteractionRange(skeleton, 0), "No paid swing");
        LOG.info("GAP counter ticks={} hp={} travel={} remaining={}", ticks, p.getHealth(),
                p.position().distanceTo(start), skeleton.getHealth());
        return true;
    }

    /**
     * A live archer across a lava cut nobody can pass. The shield holds, but it wears out. First with one, then without:
     * both times the worker has to leave the archer's range instead of standing there until something gives.
     * The bridge is one block wide over a drop, so there is no room to step out of an arrow's way: only the way back is open.
     */
    private boolean standoff(MinecraftServer server, ServerPlayer p, Consumer<String> command) throws IOException {
        var level = p.level();
        if (ticks == 1) {
            boolean bridge = System.getProperty("olympus.test.swarmDefense", "").equals("bridge"), second = bridge || stage == Stage.SHIELD;
            if (stage != Stage.SHIELD) {
                server.tickRateManager().setTickRate(80);
                start = duelStart(server, p);
                level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                        .getOrThrow(WorldClocks.OVERWORLD), 18000L);
                stage = bridge ? Stage.SHIELD : Stage.FIST;
            }
            command.accept("stop");
            reset(level, p);
            p.getInventory().clearContent();
            var origin = BlockPos.containing(start);
            if (bridge) for (int z = -9; z <= 3; z++) for (int x = -6; x <= 6; x++) for (int y = -4; y <= -1; y++)
                if (x != 0) level.setBlockAndUpdate(origin.offset(x, y, z), Blocks.AIR.defaultBlockState());
            for (int x = -30; x <= 30; x++) for (int z = 4; z <= 9; z++) {
                level.setBlockAndUpdate(origin.offset(x, -1, z), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(origin.offset(x, -2, z), Blocks.LAVA.defaultBlockState());
            }
            // Arrows fly over a fence. The archer does not walk into the lava behind it, which would burn a wooden one.
            for (int x = -30; x <= 30; x++) level.setBlockAndUpdate(origin.offset(x, 0, 10), Blocks.NETHER_BRICK_FENCE.defaultBlockState());
            p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
            p.setItemSlot(EquipmentSlot.OFFHAND, second ? ItemStack.EMPTY : new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 15) return false;
        if (ticks == 15) {
            lowest = p.getHealth();
            logOffset = Files.readString(Path.of("logs/latest.log")).length();
            var skeleton = archer(level, start.add(0, 0, 12.5), false);
            skeleton.setTarget(p);
            mobs.add(skeleton);
            LOG.info("STANDOFF stage={} worn={}", stage, p.getOffhandItem().getDamageValue());
        }
        var enemy = mobs.getFirst();
        lowest = Math.min(lowest, p.getHealth());
        check(!p.isInLava() && !p.isOnFire(), "Entered lava " + p.position());
        check(ticks < 1500, "Still held by an archer out of reach at " + p.position() + " health " + p.getHealth());
        // The archer may lose sight of a worker first, or walk into the cut by itself.
        boolean gone = !enemy.isAlive() || p.distanceTo(enemy) > 16 && ticks > 60;
        if (!gone) return false;
        LOG.info("STANDOFF stage={} left ticks={} distance={} lowest={} worn={} archer={}", stage, ticks - 15, round(p.distanceTo(enemy)),
                round(lowest), p.getOffhandItem().getDamageValue(), enemy.isAlive());
        check(enemy.isAlive(), "The archer is gone (" + enemy.getRemovalReason() + ", health " + enemy.getHealth() + ", last hurt by "
                + (enemy.getLastDamageSource() == null ? "nothing" : enemy.getLastDamageSource().getMsgId()) + ", at " + enemy.position()
                + "), so nothing was measured");
        check(lowest >= 8, "Took too many arrows, health " + lowest);
        if (stage == Stage.SHIELD) return true;
        stage = Stage.SHIELD;
        ticks = 0;
        return false;
    }

    /** Empty pack, wounded ascent, half wall, high bow shot and a cut. Fixture changes stay on this test world. */
    private boolean skeleton(MinecraftServer server, ServerPlayer p, Consumer<String> command) throws IOException {
        if (stage == Stage.PACK) return halfWall(p, command);
        var level = p.level();
        if (ticks == 1) {
            if (start == null) {
                server.tickRateManager().setTickRate(60);
                start = duelStart(server, p);
                level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                        .getOrThrow(WorldClocks.OVERWORLD), 18000L);
                stage = Stage.FIST;
            }
            command.accept("stop");
            reset(level, p);
            if (stage == Stage.BOW) {
                level.setBlockAndUpdate(BlockPos.containing(start).south(9).above(12), Blocks.STONE.defaultBlockState());
            } else if (stage != Stage.FIST) {
                p.getInventory().clearContent();
                p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                p.setHealth(6);
                p.getFoodData().setFoodLevel(5);
                p.getFoodData().setSaturation(0);
                var from = BlockPos.containing(start);
                for (int x = -24; x <= 24; x++) for (int z = 3; z <= 32; z++) {
                    for (int y = 0; y < Math.min(4, z / 3); y++)
                        level.setBlockAndUpdate(from.offset(x, y, z), Blocks.STONE.defaultBlockState());
                    if (stage == Stage.STOP && z <= 9) {
                        for (int y = -1; y < 4; y++)
                            level.setBlockAndUpdate(from.offset(x, y, z), Blocks.AIR.defaultBlockState());
                        level.setBlockAndUpdate(from.offset(x, -2, z), Blocks.LAVA.defaultBlockState());
                    }
                }
            }
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 15) return false;
        if (ticks == 15) {
            lowest = p.getHealth();
            blockedBefore = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
            logOffset = Files.readString(Path.of("logs/latest.log")).length();
            var at = stage == Stage.BOW ? start.add(0, 13, 9) : start.add(0, stage == Stage.FIST ? 0 : 4, 14);
            var skeleton = spawn(level, EntityTypes.SKELETON, at, stage == Stage.STOP || stage == Stage.BOW, null);
            skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            check(p.hasLineOfSight(skeleton), "Skeleton not visible from arena start");
            if (stage != Stage.STOP && stage != Stage.BOW) skeleton.setTarget(p);
            mobs.add(skeleton);
        }
        var enemy = mobs.getFirst();
        lowest = Math.min(lowest, p.getHealth());
        if (stage == Stage.BOW) {
            if (!bow(p)) return false;
            check(p.position().distanceToSqr(start) < 1, "Chased a high ledge with a usable bow");
            LOG.info("SKELETON_DEFENSE high=13 arrows={} ticks={}", 16 - p.getInventory().countItem(Items.ARROW), ticks - 15);
            level.setBlockAndUpdate(BlockPos.containing(start).south(9).above(12), Blocks.AIR.defaultBlockState());
            stage = Stage.STOP;
            ticks = 0;
            return false;
        }
        // A strafing skeleton can circle behind the start after a punch.
        if (enemy.getLastHurtByMob() != p) check(p.getZ() > start.z - 2, "Fled before the first hit " + p.position());
        check(!p.isInLava() && !p.isOnFire(), "Entered lava " + p.position());
        if (stage == Stage.STOP) {
            check(p.getZ() < start.z + 2.6 && p.getY() >= start.y && enemy.getHealth() == enemy.getMaxHealth(),
                    "Unsafe approach across the cut " + p.position());
            if (ticks < 150) return false;
            check(p.isBlocking(), "Shield down at impassable ledge");
            LOG.info("SKELETON_DEFENSE lava=held advance={} blocking=true", round(p.getZ() - start.z));
            return true;
        }
        check(ticks < 650 && (ticks < 300 || enemy.getHealth() < enemy.getMaxHealth()),
                "Skeleton still at " + enemy.getHealth() + " at " + enemy.position() + " player " + p.position());
        if (enemy.isAlive()) return false;
        check(enemy.getLastHurtByMob() == p && p.isAlive(), "No attributed skeleton kill");
        int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD) - blockedBefore;
        if (stage == Stage.SHIELD) check(blocked > 0 && p.getY() >= start.y + 2, "No blocked arrow or climb");
        var events = since();
        check(!events.contains("plan=KITE") && !events.contains("response=RETREAT"), "Fled from skeleton");
        LOG.info("SKELETON_DEFENSE stage={} ticks={} blockedDamage={} lowest={} hits={}", stage, ticks - 15, blocked / 10.0,
                round(lowest), count(events, "event=combat_hit agent=Atlas target=skeleton"));
        stage = stage == Stage.FIST ? Stage.SHIELD : Stage.PACK;
        ticks = 0;
        return false;
    }

    /** A low stone wall intersects the center ray to an archer's torso. Only a
     * visible upper hit is legal. Reproduce the stranded miner's health and hunger. */
    private boolean halfWall(ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        var wall = BlockPos.containing(start).south();
        if (ticks == 1) {
            command.accept("stop");
            reset(level, p);
            p.setHealth(1);
            p.getFoodData().setFoodLevel(0);
            p.getFoodData().setSaturation(0);
            level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.STONE_SLAB.defaultBlockState());
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 15) return false;
        if (ticks == 15) {
            var enemy = archer(level, start.add(0, 0, 2.3), true);
            mobs.add(enemy);
            var ray = level.clip(new ClipContext(p.getEyePosition(), enemy.getBoundingBox().getCenter(),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            check(p.hasLineOfSight(enemy) && ray.getType() == HitResult.Type.BLOCK
                    && ray.getBlockPos().equals(wall.above()), "Expected exposed head and occluded torso");
        }
        var enemy = mobs.getFirst();
        check(ticks < 100 && p.position().distanceToSqr(start) < 0.1, "Could not hit the exposed archer from this tread");
        if (enemy.getHealth() == enemy.getMaxHealth()) return false;
        check(enemy.getLastHurtByMob() == p && level.getBlockState(wall.above()).is(Blocks.STONE_SLAB),
                "Missing attributed hit over the intact slab");
        LOG.info("SKELETON_DEFENSE lowWall=hit health={} ticks={}", p.getHealth(), ticks - 15);
        level.setBlockAndUpdate(wall.above(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
        stage = Stage.BOW;
        ticks = 0;
        return false;
    }

    /** The two live fuses start on either side of a miner against a
     * tunnel wall. Running directly away from either one closes on the other. */
    private boolean flanked(MinecraftServer server, ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        if (ticks == 1) {
            server.tickRateManager().setTickRate(80);
            command.accept("stop");
            start = duelStart(server, p);
            stage = Stage.FIST;
            reset(level, p);
            p.setHealth(13);
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(0);
            var legs = new ItemStack(Items.DIAMOND_LEGGINGS);
            legs.setDamageValue(41);
            p.setItemSlot(EquipmentSlot.LEGS, legs);
            p.getInventory().setItem(0, new ItemStack(Items.STONE_SWORD));
            p.getInventory().setItem(1, new ItemStack(Items.DIAMOND_PICKAXE));
            var from = p.blockPosition();
            for (int x = -10; x <= 10; x++) for (int y = 0; y <= 2; y++)
                level.setBlockAndUpdate(from.offset(x, y, -1), Blocks.STONE.defaultBlockState());
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 25) return false;
        if (mobs.isEmpty()) {
            for (int side : new int[]{-1, 1}) {
                var c = spawn(level, EntityTypes.CREEPER, start.add(side * 2.45, 0, 0), false, null);
                check(p.hasLineOfSight(c), "Hidden creeper");
                c.setTarget(p);
                mobs.add(c);
            }
        }
        double nearest = Double.POSITIVE_INFINITY;
        int fuses = 0;
        for (var mob : mobs) {
            var c = (net.minecraft.world.entity.monster.Creeper) mob;
            check(c.isAlive() && c.getHealth() == c.getMaxHealth(), "Creeper exploded or was hit");
            if (c.getSwelling(1) > 0) fuses++;
            nearest = Math.min(nearest, p.distanceTo(c));
        }
        waited = Math.max(waited, fuses);
        var worn = p.getItemBySlot(EquipmentSlot.LEGS);
        check(ticks < 240 && p.getHealth() == 13 && p.getInventory().countItem(Items.DIAMOND_PICKAXE) == 1
                && worn.is(Items.DIAMOND_LEGGINGS) && worn.getDamageValue() == 41,
                "Failed to clear both creepers at " + p.position() + " nearest=" + nearest);
        if (fuses > 0 || nearest < 7) return false;
        check(waited == 2 && p.getZ() > start.z + 5, "Expected two live fuses and a lateral escape");
        LOG.info("FLANKED fuses={} ticks={} nearest={} health={} travel={}", waited, ticks - 25,
                round(nearest), p.getHealth(), round(p.getZ() - start.z));
        return true;
    }

    /** A miner with just enough spare rock to replace a starter sword.
     * Recover the bench, then meet a zombie at low health in a blind cut. */
    private boolean smelter(MinecraftServer server, ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        var pack = p.getInventory();
        if (ticks == 1) {
            server.tickRateManager().setTickRate(80);
            command.accept("stop");
            start = duelStart(server, p);
            stage = Stage.FIST;
            reset(level, p);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(WorldClocks.OVERWORLD), 11000L);
            pack.setItem(0, new ItemStack(Items.STONE_PICKAXE));
            pack.setItem(1, new ItemStack(Items.WOODEN_SWORD));
            pack.setItem(2, new ItemStack(Items.COBBLESTONE, 13));
            pack.setItem(3, new ItemStack(Items.OAK_PLANKS, 8));
            pack.setItem(4, new ItemStack(Items.STICK, 3));
            pack.setItem(5, new ItemStack(Items.CRAFTING_TABLE));
            command.accept("mode Atlas civilization");
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        check(ticks < 600, "No upgrade and zombie kill");
        if (stoppedAt == 0) {
            if (pack.countItem(Items.STONE_SWORD) != 1 || pack.countItem(Items.CRAFTING_TABLE) != 1) return false;
            command.accept("stop");
            command.accept("mode Atlas manual");
            pack.setSelectedSlot(0);
            p.setHealth(7.5f);
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(0);
            var from = p.blockPosition();
            for (int z = -1; z <= 6; z++) for (int x = -1; x <= 1; x++) for (int y = -1; y <= 2; y++)
                if (x != 0 || y == -1 || y == 2 || z == -1 || z == 6)
                    level.setBlockAndUpdate(from.offset(x, y, z), Blocks.STONE.defaultBlockState());
            stoppedAt = ticks;
            start = p.position();
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        check(pack.countItem(Items.COBBLESTONE) == 11 && pack.countItem(Items.OAK_PLANKS) == 8
                && pack.countItem(Items.STICK) == 2 && pack.countItem(Items.WOODEN_SWORD) == 1
                && pack.countItem(Items.CRAFTING_TABLE) == 1, "Spent the mine reserve");
        if (ticks < stoppedAt + 20) return false;
        if (mobs.isEmpty()) {
            var zombie = spawn(level, EntityTypes.ZOMBIE, start.add(0,0,4.6), false, null);
            zombie.setTarget(p);
            mobs.add(zombie);
        }
        var zombie = mobs.getFirst();
        check(p.getZ() <= start.z + .4, "Pursued the zombie while wounded");
        if (zombie.isAlive()) return false;
        var held = p.getMainHandItem();
        check(zombie.getLastHurtByMob() == p && held.is(Items.STONE_SWORD) && held.getDamageValue() > 0,
                "No attributed stone sword kill");
        LOG.info("UPGRADE bench={} kill={} hp={} wear={}", stoppedAt, ticks - stoppedAt - 20,
                p.getHealth(), held.getDamageValue());
        return true;
    }

    /** An injured miner in an open tunnel needs to clear a pursuer from striking range. */
    private boolean escape(MinecraftServer server, ServerPlayer p, Consumer<String> command) throws IOException {
        var level = p.level();
        if (stage == Stage.FIST) {
            // Orion's observed tool reserves, no sword or spare sticks. Only the stone pick can wear.
            if (ticks < 20) return false;
            if (ticks == 20) {
                var zombie = spawn(level, EntityTypes.ZOMBIE, start.add(0, 0, 5), false);
                zombie.setTarget(p);
                mobs.add(zombie);
            }
            var zombie = mobs.getFirst();
            var stone = p.getInventory().getItem(0);
            var iron = p.getInventory().getItem(1);
            check(stone.is(Items.STONE_PICKAXE) && stone.getMaxDamage() - stone.getDamageValue() >= 64,
                    "Spent the stone reserve");
            check(iron.is(Items.IRON_PICKAXE) && iron.getMaxDamage() - iron.getDamageValue() == 233,
                    "Spent the ore pick");
            check(ticks < 500, "Could not clear the zombie with a spare pick");
            if (zombie.isAlive()) return false;
            int left = stone.getMaxDamage() - stone.getDamageValue();
            check(zombie.getLastHurtByMob() == p && left < 105, "Missing attributed pick damage");
            LOG.info("SWARM_DEFENSE killed=zombie stoneCuts={} ironCuts=233 hp={} ticks={}", left, p.getHealth(), ticks - 20);
            return true;
        }
        if (stage == Stage.ARM) {
            var pack = p.getInventory();
            // A wooden axe wins as many close fights as a wooden sword and also cuts timber, so either will do.
            // The same three logs pay for the pickaxe as well, and the workbench has to come back into the pack.
            check(ticks < 600, "The free worker was not armed and equipped at dusk");
            int axes = pack.countItem(Items.WOODEN_AXE), swords = pack.countItem(Items.WOODEN_SWORD);
            if (axes + swords == 0 || pack.countItem(Items.WOODEN_PICKAXE) != 1 || pack.countItem(Items.CRAFTING_TABLE) != 1
                    || !since().contains("status=succeeded detail=making a wooden pickaxe")) return false;
            LOG.info("SWARM_DEFENSE duskWeapon={} pickaxe=wooden table=recovered ticks={}", axes > 0 ? "axe" : "sword", ticks - 96);
            command.accept("stop");
            command.accept("mode Atlas manual");
            stage = Stage.FIST;
            ticks = 0;
            reset(level, p);
            var stone = new ItemStack(Items.STONE_PICKAXE);
            stone.setDamageValue(stone.getMaxDamage() - 105);
            pack.setItem(0, stone);
            var iron = new ItemStack(Items.IRON_PICKAXE);
            iron.setDamageValue(iron.getMaxDamage() - 233);
            pack.setItem(1, iron);
            command.accept("combat Atlas true");
            command.accept("resume");
            return false;
        }
        if (ticks == 1) {
            server.tickRateManager().setTickRate(60);
            start = Vec3.atBottomCenterOf(p.blockPosition());
            command.accept("stop");
            reset(level, p);
            p.getInventory().clearContent();
            p.getInventory().setItem(p.getInventory().getSelectedSlot(), new ItemStack(Items.STONE_AXE));
            p.setHealth(7);
            p.getFoodData().setFoodLevel(5);
            p.getFoodData().setSaturation(0);
            var from = p.blockPosition();
            for (int z = -26; z <= 6; z++) for (int x = -1; x <= 1; x++) for (int y = -1; y <= 2; y++)
                if (x != 0 || y == -1 || y == 2)
                    level.setBlockAndUpdate(from.offset(x, y, z), Blocks.STONE.defaultBlockState());
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        // The miner is already holding an axe. Allow a full vanilla swing cooldown before contact.
        if (ticks < 36) return false;
        if (ticks == 36) {
            logOffset = Files.readString(Path.of("logs/latest.log")).length();
            var enemy = spawn(level, EntityTypes.ZOMBIE, start.add(0, 0, 2.4), false);
            enemy.setTarget(p);
            mobs.add(enemy);
        }
        var enemy = mobs.getFirst();
        check(p.getZ() <= start.z + .4, "Pursued the zombie while injured");
        if (ticks < 96 && enemy.isAlive()) return false;
        check(enemy.getLastHurtByMob() == p && enemy.getHealth() < enemy.getMaxHealth(),
                "Never pushed the zombie back, hp=" + p.getHealth() + " at " + p.position());
        check(p.getZ() < start.z - 2 && p.getHealth() >= 7, "Failed to break contact unharmed");
        LOG.info("SWARM_DEFENSE hp={} distance={} enemyHealth={} counters={}", p.getHealth(),
                round(start.z - p.getZ()), enemy.getHealth(), count(since(), "event=escape_counter"));
        // Second phase. The tunnel and its pursuer are out of play, only three logs in the pack.
        command.accept("stop");
        stage = Stage.ARM;
        start = start.add(12, 0, 0);
        reset(level, p);
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(WorldClocks.OVERWORLD), 11000L);
        command.accept("mode Atlas civilization");
        command.accept("combat Atlas true");
        command.accept("resume");
        return false;
    }

    /** A starving miner reaches the end of a tunnel with no room to flee. */
    private boolean corner(MinecraftServer server, ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        if (ticks == 1) {
            server.tickRateManager().setTickRate(60);
            start = duelStart(server, p);
            command.accept("stop");
            reset(level, p);
            p.getInventory().clearContent();
            p.getInventory().setItem(0, new ItemStack(Items.WOODEN_AXE));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setHealth(6);
            p.getFoodData().setFoodLevel(0);
            p.getFoodData().setSaturation(0);
            var from = p.blockPosition();
            for (int z = -1; z <= 5; z++) for (int x = -1; x <= 1; x++) for (int y = -1; y <= 2; y++)
                if (x != 0 || y == -1 || y == 2 || z == -1 || z == 5)
                    level.setBlockAndUpdate(from.offset(x, y, z), Blocks.STONE.defaultBlockState());
            blockedBefore = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 20) return false;
        if (ticks == 20) mobs.add(spawn(level, EntityTypes.ZOMBIE, start.add(0, 0, 3), false));
        var mob = mobs.getFirst();
        int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD) - blockedBefore;
        check(ticks < 440, "Corner stalemate, enemy HP " + mob.getHealth() + ", blocked " + blocked);
        if (mob.isAlive()) return false;
        int kills = p.getStats().getValue(Stats.ENTITY_KILLED, EntityTypes.ZOMBIE);
        LOG.info("CORNER_DEFENSE hp={} blocked={} kills={} ticks={}", p.getHealth(), blocked, kills, ticks);
        check(blocked > 0 && kills == 1, "Missing shield block or confirmed kill");
        return true;
    }

    private void reset(ServerLevel level, ServerPlayer p) {
        clear(level);
        p.snapTo(start);
        p.connection.resetPosition();
        p.removeAllEffects();
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        p.getFoodData().setSaturation(5);
        p.getInventory().clearContent();
        var pack = p.getInventory();
        switch (stage) {
            case NEUTRAL -> {
                pack.setItem(0, new ItemStack(Items.IRON_SWORD));
                pack.setItem(1, new ItemStack(Items.IRON_AXE));
            }
            case BOW -> {
                pack.setItem(0, new ItemStack(Items.IRON_SWORD));
                pack.setItem(1, new ItemStack(Items.BOW));
                pack.setItem(2, new ItemStack(Items.ARROW, 16));
            }
            case SHIELD -> {
                pack.setItem(0, new ItemStack(Items.IRON_SWORD));
                pack.setItem(9, new ItemStack(Items.SHIELD));
                pack.setItem(10, new ItemStack(Items.IRON_CHESTPLATE));
                pack.setItem(11, new ItemStack(Items.IRON_HELMET));
            }
            case ARM -> pack.setItem(0, new ItemStack(Items.OAK_LOG, 3));
            case FIST, KITE -> {
            }
            case WOUNDED -> {
                pack.setItem(0, new ItemStack(Items.IRON_SWORD));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            }
            case NIGHT -> {
                pack.setItem(0, new ItemStack(Items.IRON_SWORD));
                // Armed workers carry a meal, as a player out at night would.
                pack.setItem(1, new ItemStack(Items.BREAD, 3));
                p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            }
            case PACK, CREEPER, STOP, ASSIST -> {
                pack.setItem(0, new ItemStack(Items.IRON_SWORD));
                p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            }
        }
    }

    private void setup(MinecraftServer server, ServerLevel level, ServerPlayer p, Consumer<String> command) throws IOException {
        check(p.onGround(), "Atlas is not standing in the arena");
        mobs.clear();
        logOffset = Files.readString(Path.of("logs/latest.log")).length();
        switch (stage) {
            case NEUTRAL -> {
                // A calm zombified piglin, a villager inside its sweep box and a wild wolf.
                var piglin = spawn(level, EntityTypes.ZOMBIFIED_PIGLIN, start.add(0, 0, 2.6), true);
                bystander = spawn(level, EntityTypes.VILLAGER, start.add(1.1, 0, 2.6), true);
                pet = spawn(level, EntityTypes.WOLF, start.add(-3, 0, 0), true);
                check(bystander.getBoundingBox().intersects(piglin.getBoundingBox().inflate(1, 0.25, 1)),
                        "Villager outside the sweep area");
                mobs.add(piglin);
            }
            case BOW -> mobs.add(archer(level, start.add(0, 0, 14), true));
            case SHIELD -> {
                blockedBefore = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
                mobs.add(archer(level, start.add(0, 0, 12), false));
            }
            case PACK -> {
                for (int i = -1; i <= 1; i++) mobs.add(spawn(level, EntityTypes.ZOMBIE, start.add(i * 1.6, 0, 8), false));
            }
            case CREEPER -> mobs.add(spawn(level, EntityTypes.CREEPER, start.add(0, 0, 7), false));
            case STOP -> {
                mobs.add(spawn(level, EntityTypes.ZOMBIE, start.add(0, 0, 5), true));
                stoppedAt = 0;
            }
            case ARM -> {
                park(level.getServer(), "AI.Ares", start.add(0, 0, -26));
                mobs.add(spawn(level, EntityTypes.ZOMBIE, start.add(0, 0, 16), false));
            }
            case FIST -> {
                park(level.getServer(), "AI.Ares", start.add(0, 0, -26));
                mobs.add(spawn(level, EntityTypes.ZOMBIE, start.add(0, 0, 9), false, Items.LEATHER_HELMET));
            }
            case KITE -> {
                var ares = gear(level.getServer(), "AI.Ares", start.add(18, 0, 0), true);
                command.accept("combat Ares true");
                // Out of Ares's sight at first, beside the unarmed Atlas.
                var vindicator = spawn(level, EntityTypes.VINDICATOR, start.add(-7, 0, 0), false);
                check(ares.distanceTo(vindicator) > 24.5, "Vindicator placed inside Ares's sight");
                mobs.add(vindicator);
            }
            case WOUNDED -> {
                park(level.getServer(), "AI.Ares", start.add(0, 0, -70));
                farthest = 0;
                // Hurt and a little hungry, as after a night fight: too weak to meet a creeper, too fed to heal.
                p.setHealth(7.5f);
                p.getFoodData().setFoodLevel(17);
                p.getFoodData().setSaturation(0);
                p.getInventory().setItem(1, new ItemStack(Items.BREAD, 3));
                lowest = p.getHealth();
                mobs.add(spawn(level, EntityTypes.CREEPER, start.add(0, 0, 8), false));
            }
            case NIGHT -> nightSetup(level, p, command);
            case ASSIST -> {
                command.accept("spawn Ares");
                log = BlockPos.containing(start).west(6);
                level.setBlockAndUpdate(log, Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(log.above(), Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
            }
        }
        for (var mob : mobs) {
            if (stage == Stage.NIGHT) continue;
            check(p.hasLineOfSight(mob), "Hidden fixture " + mob.getType());
            if (!mob.isNoAi() && mob.getType() != EntityTypes.ZOMBIFIED_PIGLIN) mob.setTarget(p);
        }
    }

    private boolean neutral(ServerLevel level, ServerPlayer p) {
        var piglin = mobs.getFirst();
        check(bystander.getHealth() == bystander.getMaxHealth() && pet.getHealth() == pet.getMaxHealth(),
                "Bystander or wild wolf harmed");
        if (provokedAt == 0) {
            check(piglin.getHealth() == piglin.getMaxHealth(), "Attacked a calm neutral mob");
            if (ticks < 60) return false;
            check(piglin.doHurtTarget(level, p), "Fixture provocation rejected");
            provokedAt = ticks;
            return false;
        }
        check(ticks - provokedAt < 120, "Did not answer a neutral attacker");
        if (piglin.getHealth() == piglin.getMaxHealth()) return false;
        var hit = piglin.getLastDamageSource(1);
        check(hit != null && hit.getDirectEntity() == p && p.getMainHandItem().is(Items.IRON_AXE)
                && p.getInventory().countItem(Items.IRON_SWORD) == 1, "Expected a non-sweeping counter beside a villager");
        report.append(" neutral=answered responseTicks=").append(ticks - provokedAt).append(" weapon=iron_axe bystanderUnhurt=true");
        provokedAt = 0;
        return true;
    }

    private boolean bow(ServerPlayer p) {
        var skeleton = mobs.getFirst();
        check(ticks < 260, "No arrow hit on a distant archer");
        if (skeleton.getHealth() == skeleton.getMaxHealth()) return false;
        var hit = skeleton.getLastDamageSource(1);
        check(hit != null && hit.getEntity() == p && hit.getDirectEntity() instanceof AbstractArrow
                && p.getInventory().countItem(Items.ARROW) < 16, "Damage was not a fired arrow");
        report.append(" bow=hit distance=").append(round(p.distanceTo(skeleton))).append(" ticks=").append(ticks - 15)
                .append(" damage=").append(round(skeleton.getMaxHealth() - skeleton.getHealth()));
        return true;
    }

    private boolean shield(ServerPlayer p) {
        var skeleton = mobs.getFirst();
        check(ticks < 900, "Shield duel unresolved, hp " + p.getHealth() + " skeleton " + skeleton.getHealth());
        if (skeleton.isAlive()) return false;
        int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD) - blockedBefore;
        check(skeleton.getLastHurtByMob() == p, "Skeleton was not killed by Atlas");
        // Atlas can close the 12 blocks and win before the archer looses an arrow. That duel proves
        // nothing about the shield, so it is fought again from the start, at most three times in all.
        if (blocked == 0 && ++shieldTries < 3) {
            LOG.info("COMBAT_SHIELD_RETRY try={} reason=killed_before_a_blocked_arrow ticks={}", shieldTries, ticks - 15);
            ticks = 0;
            return false;
        }
        check(blocked > 0 && p.getOffhandItem().is(Items.SHIELD), "No arrow damage blocked by the shield");
        check(p.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE)
                && p.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "Carried armor was not worn");
        report.append(" shield=blocked blockedTenths=").append(blocked).append(" skeletonKilled=true armorWorn=true ticks=")
                .append(ticks - 15).append(" lowest=").append(round(lowest)).append(" shieldTries=")
                .append(shieldTries + 1);
        return true;
    }

    private boolean pack(ServerPlayer p) {
        check(ticks < 1500, "Zombie pack unresolved, hp " + p.getHealth());
        int alive = 0;
        for (var zombie : mobs) if (zombie.isAlive()) alive++;
        if (alive > 0) return false;
        for (var zombie : mobs) check(zombie.getLastHurtByMob() == p, "A zombie was not killed by Atlas");
        report.append(" pack=3 killed ticks=").append(ticks - 15).append(" lowest=").append(round(lowest))
                .append(" hp=").append(round(p.getHealth()));
        return true;
    }

    private boolean creeper(ServerPlayer p) {
        var creeper = mobs.getFirst();
        check(ticks < 1200, "Creeper unresolved");
        intact(creeper, p);
        if (!creeper.isDeadOrDying()) return false;
        check(creeper.getLastHurtByMob() == p && p.getHealth() == p.getMaxHealth(), "Creeper blast or missing kill");
        report.append(" creeper=killed ticks=").append(ticks - 15).append(" hp=").append(round(p.getHealth()));
        return true;
    }

    /** Stop and the combat flag end a fight at once. Re-enabling defense lets it finish. */
    private boolean stop(ServerLevel level, ServerPlayer p, Consumer<String> command) throws IOException {
        var zombie = mobs.getFirst();
        check(ticks < 900, "Stop stage unresolved");
        if (stoppedAt == 0) {
            if (zombie.getHealth() == zombie.getMaxHealth()) return false;
            command.accept("stop Atlas");
            frozen = zombie.getHealth();
            stoppedAt = ticks;
            return false;
        }
        int since = ticks - stoppedAt;
        if (since <= 100) check(zombie.getHealth() == frozen, "Atlas kept fighting after stop or with defense disabled");
        if (since == 3) check(!p.isUsingItem() && !p.isSprinting(), "Inputs still held after stop");
        if (since == 40) {
            var events = Files.readString(Path.of("logs/latest.log"));
            check(events.contains("event=combat_end agent=Atlas target=zombie reason=interrupted"), "Stop did not end the fight");
            command.accept("combat Atlas false");
            command.accept("resume Atlas");
            // A fresh hit while defense is disabled must not be answered.
            check(zombie.doHurtTarget(level, p), "Fixture provocation rejected");
        }
        if (since == 100) {
            command.accept("combat Atlas true");
            // Retreat may have opened the gap. A second hit makes the attacker unmistakable.
            check(zombie.doHurtTarget(level, p), "Fixture provocation rejected");
        }
        if (since <= 100 || zombie.isAlive()) return false;
        check(zombie.getLastHurtByMob() == p, "The zombie was not finished by Atlas");
        report.append(" stop=halted frozenTicks=100 resumedKillTicks=").append(since - 100);
        return true;
    }

    private boolean assist(MinecraftServer server, ServerPlayer atlas, Consumer<String> command) throws IOException {
        var ares = server.getPlayerList().getPlayerByName("AI.Ares");
        check(ticks < 1400, "Assist unresolved");
        if (ares == null) return false;
        check(ares.isAlive(), "Ares died");
        var level = atlas.level();
        if (mobs.isEmpty()) {
            if (!ares.onGround()) return false;
            // Ares stands still with armor and no weapon. Atlas is busy with a gather job.
            command.accept("stop Ares");
            ares.snapTo(start.add(9, 0, 0));
            ares.connection.resetPosition();
            ares.getInventory().clearContent();
            ares.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            ares.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            command.accept("gather Atlas 1");
            // Peckish but busy: the meal should wait for the pause a fight creates.
            atlas.getFoodData().setFoodLevel(15);
            atlas.getInventory().setItem(5, new ItemStack(Items.BREAD, 3));
            var zombie = spawn(level, EntityTypes.ZOMBIE, start.add(9, 0, 3.5), false);
            zombie.setTarget(ares);
            check(atlas.hasLineOfSight(zombie), "Atlas cannot see the attacker");
            mobs.add(zombie);
            provokedAt = ticks;
            return false;
        }
        var zombie = mobs.getFirst();
        if (zombie.isAlive() || atlas.getInventory().countItem(Items.OAK_LOG) != 1) return false;
        check(zombie.getLastHurtByMob() == atlas, "Atlas did not finish the attacker");
        check(atlas.getInventory().countItem(Items.BREAD) < 3, "No meal during the pause after the fight");
        var events = Files.readString(Path.of("logs/latest.log"));
        var engage = Pattern.compile("event=combat_engage agent=Atlas target=zombie id=" + zombie.getId() + " reason=(\\w+)")
                .matcher(events);
        var yield = Pattern.compile("event=task_yield agent=Atlas id=([a-f0-9-]+)").matcher(events);
        // On sight, Atlas may take the zombie before it reaches Ares. Either way it must be Atlas's fight.
        check(engage.find() && (engage.group(1).equals("defend") || engage.group(1).equals("hostile")) && yield.find()
                && events.contains("event=task_resume agent=Atlas id=" + yield.group(1))
                && level.getBlockState(log).isAir(), "Atlas did not defend Ares and resume the gather job");
        // The resumed job must finish on its own, not only pick the log up.
        if (!events.contains("event=task_end agent=Atlas id=" + yield.group(1) + " status=succeeded")) return false;
        report.append(" assist=").append(engage.group(1)).append(" aresHp=").append(round(ares.getHealth()))
                .append(" ticks=").append(ticks - provokedAt).append(" breadEaten=").append(3 - atlas.getInventory().countItem(Items.BREAD))
                .append(" resumed=true");
        command.accept("resume Ares");
        return true;
    }

    /** An unarmed worker with three logs makes a wooden sword at once and kills the zombie with it. */
    private boolean arm(ServerPlayer p) throws IOException {
        var zombie = mobs.getFirst();
        check(ticks < 1500, "Arming stage unresolved, hp " + p.getHealth() + " zombie " + zombie.getHealth());
        if (zombie.isAlive()) return false;
        check(zombie.getLastHurtByMob() == p, "The zombie was not killed by Atlas");
        var hit = zombie.getLastDamageSource(1);
        check(hit == null || hit.getDirectEntity() == p, "The last hit did not come from Atlas");
        check(p.getInventory().countItem(Items.WOODEN_SWORD) == 1, "No crafted wooden sword");
        var events = since();
        check(events.contains("event=combat_arm agent=Atlas target=zombie recipe=wooden_sword"), "No arming decision");
        var outcome = Pattern.compile("event=combat_arm agent=Atlas outcome=(\\w+)").matcher(events);
        report.append(" arm=").append(outcome.find() ? outcome.group(1) : "none").append(" logsLeft=")
                .append(p.getInventory().countItem(Items.OAK_LOG)).append(" killTicks=").append(ticks - 15)
                .append(" lowest=").append(round(lowest));
        return true;
    }

    /** No weapon and nothing to make one from: a lone zombie is still fought bare-handed. */
    private boolean fist(ServerPlayer p) throws IOException {
        var zombie = mobs.getFirst();
        check(ticks < 1500, "Bare-handed stage unresolved, hp " + p.getHealth() + " zombie " + zombie.getHealth());
        if (zombie.isAlive()) return false;
        check(zombie.getLastHurtByMob() == p, "The zombie was not killed by Atlas");
        check(p.getInventory().countItem(Items.WOODEN_SWORD) == 0 && p.getMainHandItem().isEmpty(), "Atlas was not bare-handed");
        var events = since();
        check(events.contains("event=combat_engage agent=Atlas target=zombie") && events.contains("plan=BARE"),
                "No bare-handed plan");
        int punches = count(events, "event=combat_hit agent=Atlas target=zombie");
        report.append(" fist=killed punches=").append(punches).append(" ticks=").append(ticks - 15)
                .append(" lowest=").append(round(lowest));
        return true;
    }

    /** An unarmed Atlas leads a vindicator to the armed Ares, who kills it. */
    private boolean kite(MinecraftServer server, ServerPlayer atlas, Consumer<String> command) throws IOException {
        var vindicator = mobs.getFirst();
        var ares = server.getPlayerList().getPlayerByName("AI.Ares");
        check(ares != null && ares.isAlive(), "Ares died");
        check(ticks < 1500, "Kite stage unresolved, atlas " + atlas.getHealth() + " vindicator " + vindicator.getHealth());
        if (vindicator.isAlive()) return false;
        check(vindicator.getLastHurtByMob() == ares, "Ares did not kill the vindicator");
        var events = since();
        check(Pattern.compile("event=combat_engage agent=Atlas target=vindicator id=\\d+ reason=\\w+ distance=\\S+ sighted=\\S+ plan=KITE")
                .matcher(events).find(), "Atlas did not lead the vindicator to Ares");
        check(events.contains("event=combat_engage agent=Ares target=vindicator"), "Ares never engaged");
        report.append(" kite=handed ticks=").append(ticks - 15).append(" atlasLowest=").append(round(lowest))
                .append(" aresHp=").append(round(ares.getHealth()));
        command.accept("combat Ares false");
        return true;
    }

    /**
     * A wounded worker followed by a live creeper on open ground. It must not lead the creeper away:
     * it breaks contact, finishes a meal, heals and kills the creeper close to where it started.
     */
    private boolean wounded(ServerPlayer p) throws IOException {
        var creeper = mobs.getFirst();
        farthest = Math.max(farthest, p.position().subtract(start).horizontalDistance());
        intact(creeper, p);
        check(farthest <= 48, "Led the creeper " + round(farthest) + " blocks from the start");
        check(ticks < 2400, "Wounded stage unresolved: hp " + round(p.getHealth()) + " food " + p.getFoodData().getFoodLevel()
                + " bread " + p.getInventory().countItem(Items.BREAD) + " farthest " + round(farthest)
                + " creeper " + round(p.distanceTo(creeper)) + " away");
        if (!creeper.isDeadOrDying()) return false;
        check(creeper.getLastHurtByMob() == p, "The creeper was not killed by Atlas");
        var events = since();
        int meals = count(events, "event=meal agent=Atlas consumed=true");
        check(meals >= 1, "Atlas never finished a meal");
        report.append(" wounded=killed ticks=").append(ticks - 15).append(" meals=").append(meals)
                .append(" mealStarts=").append(count(events, "event=survival agent=Atlas response=EAT"))
                .append(" creeperResponses=").append(count(events, "event=survival agent=Atlas response=CREEPER"))
                .append(" farthest=").append(round(farthest)).append(" lowest=").append(round(lowest))
                .append(" hp=").append(round(p.getHealth()));
        return true;
    }

    private boolean crewReady(MinecraftServer server, Consumer<String> command) {
        boolean ready = true;
        for (var name : NIGHT_CREW) {
            var player = server.getPlayerList().getPlayerByName(name);
            if (player == null) {
                if (waited == 0) command.accept("spawn " + name.substring(3));
                ready = false;
            } else ready &= player.onGround();
        }
        return ready;
    }

    /**
     * A natural night around a camp: two workers chop trees, two stand idle. Atlas and Ares are armed,
     * Athena carries logs and Apollo nothing; the armed pair carry bread. Six mobs with their own AI arrive from 16 to 22 blocks.
     * Twelve still zombies sealed in a stone box nearby must cost rays, not fights.
     */
    private void nightSetup(ServerLevel level, ServerPlayer atlas, Consumer<String> command) throws IOException {
        var server = level.getServer();
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(WorldClocks.OVERWORLD), 18000L);
        gear(server, "AI.Ares", start.add(-3, 0, -3), true).getInventory().setItem(1, new ItemStack(Items.BREAD, 3));
        var athena = gear(server, "AI.Athena", start.add(3, 0, 2), false);
        athena.getInventory().setItem(0, new ItemStack(Items.OAK_LOG, 2));
        gear(server, "AI.Apollo", start.add(2, 0, -4), false);
        log = BlockPos.containing(start).west(6);
        second = BlockPos.containing(start).east(7).south(2);
        for (var base : List.of(log, second)) {
            for (int y = 0; y < 3; y++) level.setBlockAndUpdate(base.above(y), Blocks.OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(base.above(3), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1));
        }
        // The sealed box: a 4x3x4 room of stone, 20 blocks out, full of still zombies.
        var corner = BlockPos.containing(start).offset(-21, 0, -9);
        shell.clear();
        for (int x = 0; x <= 5; x++)
            for (int y = 0; y <= 3; y++)
                for (int z = 0; z <= 5; z++) {
                    var pos = corner.offset(x, y, z);
                    boolean inside = x > 0 && x < 5 && z > 0 && z < 5 && y < 3;
                    level.setBlockAndUpdate(pos, inside ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState());
                    if (!inside) shell.add(pos);
                }
        sealed.clear();
        for (int i = 0; i < 12; i++) {
            var at = Vec3.atBottomCenterOf(corner.offset(1 + i % 4, 0, 1 + i / 4));
            sealed.add(spawn(level, EntityTypes.ZOMBIE, at, true, null));
        }
        for (var zombie : sealed) check(!atlas.hasLineOfSight(zombie), "A sealed zombie is visible");
        mobs.add(spawn(level, EntityTypes.ZOMBIE, start.add(1, 0, 16), false, null));
        mobs.add(spawn(level, EntityTypes.ZOMBIE, start.add(-14, 0, 9), false, null));
        mobs.add(spawn(level, EntityTypes.ZOMBIE, start.add(12, 0, -15), false, null));
        mobs.add(archer(level, start.add(18, 0, 7), false));
        mobs.add(spawn(level, EntityTypes.SPIDER, start.add(-10, 0, -17), false, null));
        mobs.add(spawn(level, EntityTypes.CREEPER, start.add(16, 0, 15), false, null));
        worstMspt = msptSum = 0;
        msptSamples = cleared = 0;
        for (var name : List.of("Ares", "Athena", "Apollo")) command.accept("combat " + name + " true");
        command.accept("resume");
        command.accept("gather Atlas 3");
        command.accept("gather Athena 3");
    }

    private boolean night(MinecraftServer server, ServerLevel level, Consumer<String> command) throws IOException {
        for (var name : NIGHT_CREW) {
            var player = server.getPlayerList().getPlayerByName(name);
            check(player != null && player.isAlive(), name + " died at night");
            lowest = Math.min(lowest, player.getHealth());
        }
        double mspt = server.getAverageTickTimeNanos() / 1e6;
        worstMspt = Math.max(worstMspt, mspt);
        msptSum += mspt;
        msptSamples++;
        int alive = 0;
        for (var mob : mobs) if (mob.isAlive()) alive++;
        if (ticks >= 4200) {
            var left = new StringBuilder();
            for (var mob : mobs) if (mob.isAlive()) left.append(' ').append(label(mob)).append('@').append(mob.blockPosition().toShortString());
            for (var name : NIGHT_CREW) {
                var player = server.getPlayerList().getPlayerByName(name);
                left.append(' ').append(name).append('@').append(player.blockPosition().toShortString())
                        .append(" food=").append(player.getFoodData().getFoodLevel());
            }
            check(false, "Night unresolved, " + alive + " hostiles left:" + left);
        }
        for (var zombie : sealed)
            check(zombie.isAlive() && zombie.getHealth() == zombie.getMaxHealth(), "A sealed zombie was attacked");
        for (var pos : shell) check(level.getBlockState(pos).is(Blocks.STONE), "The sealed box was opened at " + pos);
        var creeper = mobs.getLast();
        intact(creeper, server.getPlayerList().getPlayerByName("AI.Atlas"));
        if (alive > 0) return false;
        if (cleared == 0) cleared = ticks;
        var events = since();
        // Both chopping jobs must survive the fights and finish on their own.
        boolean atlasDone = events.contains("event=task_end agent=Atlas") && finished(server, events, "Atlas");
        boolean athenaDone = events.contains("event=task_end agent=Athena") && finished(server, events, "Athena");
        if (!atlasDone || !athenaDone) {
            check(ticks - cleared < 1500, "Jobs did not resume after the night fights");
            return false;
        }
        // Allocation: one or two fighters at once per mob, two more only when someone called for help.
        var engage = Pattern.compile("event=combat_engage agent=(\\w+) target=[\\w ]+ id=(\\d+) reason=\\w+ distance=\\S+ sighted=\\S+ plan=(\\w+)")
                .matcher(events);
        var plans = new java.util.TreeMap<String, Integer>();
        while (engage.find()) plans.merge(engage.group(1) + ":" + engage.group(3), 1, Integer::sum);
        var crowding = CombatLoadProbe.together(events);
        for (var mob : mobs) crowding.check(mob.getId(), label(mob));
        int most = CombatLoadProbe.Crowding.most(crowding.sent());
        int plain = CombatLoadProbe.Crowding.most(crowding.plain());
        var kills = Pattern.compile("event=combat_kill agent=(\\w+)").matcher(events);
        var byAgent = new java.util.TreeMap<String, Integer>();
        while (kills.find()) byAgent.merge(kills.group(1), 1, Integer::sum);
        var load = Pattern.compile("event=combat_load agent=\\w+ ticks=\\d+ scans=(\\d+) rays=(\\d+) candidates=(\\d+) peak=(\\d+) micros=(\\d+)")
                .matcher(events);
        int scans = 0, rays = 0, peak = 0;
        long micros = 0;
        int reports = 0;
        while (load.find()) {
            scans += Integer.parseInt(load.group(1));
            rays += Integer.parseInt(load.group(2));
            peak = Math.max(peak, Integer.parseInt(load.group(4)));
            micros = Math.max(micros, Long.parseLong(load.group(5)));
            reports++;
        }
        boolean armed = events.contains("event=combat_arm agent=Athena");
        int mostAny = CombatLoadProbe.Crowding.most(crowding.anyone());
        report.append(" night=cleared ticks=").append(cleared - 15).append(" jobsResumed=true mostSent=").append(most)
                .append(" mostUncalled=").append(plain).append(" mostWithSelfDefence=").append(mostAny)
                .append(" kills=").append(byAgent).append(" plans=").append(plans).append(" athenaArmed=").append(armed)
                .append(" sealedUntouched=12 lowest=").append(round(lowest))
                .append(" mspt=").append(round(msptSum / Math.max(1, msptSamples))).append(" worstMspt=").append(round(worstMspt))
                .append(" loadReports=").append(reports).append(" scans=").append(scans).append(" rays=").append(rays)
                .append(" peakCandidates=").append(peak).append(" worstScanMicros=").append(micros);
        return true;
    }

    private static String label(Mob mob) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).getPath() + "#" + mob.getId();
    }

    /**
     * A creeper that went off dies with health left. One that vanished without dying despawned, which vanilla only
     * does out of everyone's reach. The two need different answers, so the message tells them apart.
     */
    private void intact(Mob creeper, ServerPlayer p) {
        if (!creeper.isRemoved()) return;
        String where = " tick " + ticks + ", " + round(p.distanceTo(creeper)) + " from " + p.getScoreboardName() + " at "
                + p.blockPosition().toShortString() + " hp " + round(p.getHealth());
        if (creeper.getTarget() instanceof ServerPlayer hunted) where += ", after " + hunted.getScoreboardName() + " "
                + round(hunted.distanceTo(creeper)) + " away with hp " + round(hunted.getHealth());
        check(creeper.isDeadOrDying(), "Creeper despawned: " + creeper.getRemovalReason() + where);
        check(creeper.getHealth() <= 0, "Creeper exploded:" + where);
    }

    /** Where every log of the two trees is now: standing, on the ground or in somebody's pack. */
    private String logs(MinecraftServer server) {
        var line = new StringBuilder();
        for (var name : NIGHT_CREW) {
            var player = server.getPlayerList().getPlayerByName(name);
            if (player != null) line.append(' ').append(name).append('@').append(player.blockPosition().toShortString()).append('=')
                    .append(player.getInventory().countItem(Items.OAK_LOG));
        }
        var level = server.overworld();
        for (var base : List.of(log, second)) for (int y = 0; y < 3; y++)
            if (level.getBlockState(base.above(y)).is(Blocks.OAK_LOG)) line.append(" standing@").append(base.above(y).toShortString());
        for (var item : level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(BlockPos.containing(start)).inflate(64), found -> found.getItem().is(Items.OAK_LOG)))
            line.append(" dropped@").append(item.blockPosition().toShortString()).append('x').append(item.getItem().getCount());
        return line.toString();
    }

    private boolean finished(MinecraftServer server, String events, String alias) {
        var end = Pattern.compile("event=task_end agent=" + alias + " id=\\S+ status=(\\w+)").matcher(events);
        String last = null;
        while (end.find()) last = end.group(1);
        check(last == null || last.equals("succeeded"), alias + "'s chopping job ended " + last + ", logs:" + logs(server));
        return "succeeded".equals(last);
    }

    private ServerPlayer gear(MinecraftServer server, String name, Vec3 at, boolean armed) {
        var player = park(server, name, at);
        player.removeAllEffects();
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(5);
        player.getInventory().clearContent();
        if (armed) {
            player.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
            player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        }
        return player;
    }

    private static ServerPlayer park(MinecraftServer server, String name, Vec3 at) {
        var player = server.getPlayerList().getPlayerByName(name);
        check(player != null, name + " is missing");
        player.snapTo(at);
        player.connection.resetPosition();
        return player;
    }

    private String since() throws IOException {
        var all = Files.readString(Path.of("logs/latest.log"));
        return logOffset > 0 && logOffset <= all.length() ? all.substring((int) logOffset) : all;
    }

    private static int count(String events, String needle) {
        int n = 0;
        for (int at = events.indexOf(needle); at >= 0; at = events.indexOf(needle, at + 1)) n++;
        return n;
    }

    static Mob archer(ServerLevel level, Vec3 at, boolean still) {
        var skeleton = spawn(level, EntityTypes.SKELETON, at, still);
        skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        return skeleton;
    }

    private static <T extends Mob> T spawn(ServerLevel level, EntityType<T> type, Vec3 at, boolean still) {
        return spawn(level, type, at, still, Items.IRON_HELMET);
    }

    static <T extends Mob> T spawn(ServerLevel level, EntityType<T> type, Vec3 at, boolean still,
                                           net.minecraft.world.item.Item helmet) {
        var mob = type.create(level, EntitySpawnReason.EVENT);
        check(mob != null, "Missing fixture " + type);
        mob.setNoAi(still);
        // Daylight must not decide the duel.
        if (helmet != null) mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(helmet));
        mob.snapTo(at, 180, 0);
        check(level.addFreshEntity(mob), "Fixture rejected " + type);
        return mob;
    }

    private void clear(ServerLevel level) {
        if (start == null) return;
        for (Entity entity : level.getEntities((Entity) null, new AABB(start, start).inflate(48),
                e -> !(e instanceof Player))) entity.discard();
        if (log != null && !level.getBlockState(log.above()).isAir()) level.setBlockAndUpdate(log.above(), Blocks.AIR.defaultBlockState());
        mobs.clear();
        sealed.clear();
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
