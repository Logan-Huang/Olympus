package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * "Go to the nether" from a pack without a diamond pick, a bucket or a lighter, and with nothing useful in view. The
 * fixture places gravel, water and a lava pool in three directions, the pool beyond the first look. The shipped job
 * must find them on foot, make the portal back where it started, cross into the generated Nether and, on a second
 * order, come home through it. With {@code -PnetherWild=true} there is no fixture terrain at all: a generated world with
 * monsters on, the same pack plus the iron armour a diamond-age worker wears, and whatever the land offers.
 */
public final class NetherSearchProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    private static final boolean WILD = Boolean.getBoolean("olympus.test.netherWild");
    /** Begin with the diamond pick, a full bucket and a lighter, so that only the obsidian is missing. */
    private static final boolean READY = Boolean.getBoolean("olympus.test.netherReady");
    /** Time of day to begin at, to meet the night early. */
    private static final int CLOCK = Integer.getInteger("olympus.test.netherClock", -1);
    /** Begin on top of a stone table with sheer sides, twelve blocks up. Getting off it unhurt is the whole test. */
    private static final boolean MESA = Boolean.getBoolean("olympus.test.netherMesa");
    /** A finished portal near the start, and a zombie that turns up once the traveler stands in it. */
    private static final boolean GUEST = Boolean.getBoolean("olympus.test.netherGuest");
    private static int guests = GUEST ? 1 : 0;
    private static BlockPos START = new BlockPos(24, -60, 24);
    private static final int GROUND = -61;
    private int ticks, deaths = -1, arrived, returning;
    private Tasks tasks;
    private String last = "";
    private float lowest = 20;

    public static int limit() { return WILD ? 120_000 : 80_000; }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(p != null, "missing worker");
        int died = p.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS));
        if (deaths < 0) deaths = died;
        check(died == deaths && p.isAlive(), "worker died at " + p.position() + " after " + ticks + " while " + last);
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(200);
            if (WILD) {
                START = p.blockPosition();
                server.overworld().getGameRules().set(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS, true, server);
            } else {
                build(server.overworld());
                if (GUEST) gate(server.overworld());
                if (MESA) for (int y = 1; y <= 12; y++) fill(server.overworld(), 21, 21, 27, 27, y, Blocks.STONE);
                p.snapTo(Vec3.atBottomCenterOf(MESA ? START.above(12) : START), 0, 0);
                p.connection.resetPosition();
            }
            if (CLOCK >= 0) server.overworld().clockManager().setTotalTicks(server.overworld().registryAccess()
                    .lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), CLOCK);
            kit(p);
            tasks = StockProbe.tasks();
            return false;
        }
        lowest = Math.min(lowest, p.getHealth());
        // On unless a player turns it off. The scenario turns it off for every worker first.
        if (ticks == 20 && (WILD || GUEST)) command.accept("combat Atlas true");
        if (ticks == 30) command.accept("work Atlas nether");
        if (ticks < 40) return false;
        if (MESA && p.onGround() && p.getY() <= START.getY() + 1 && (Math.abs(p.getX() - 24.5) > 5 || Math.abs(p.getZ() - 24.5) > 5)) {
            LOG.info("NETHER_SEARCH mesa=left ticks={} at={} lowest={}", ticks - 30, p.blockPosition().toShortString(), lowest);
            check(lowest >= 16, "Hurt on the way down, health " + lowest);
            return true;
        }
        check(!MESA || ticks < 12_000, "Still on the table at " + p.blockPosition().toShortString() + ": " + tasks.state(ATLAS));
        if (tasks.busy(ATLAS)) {
            var state = tasks.state(ATLAS);
            var activity = state.replaceAll("[0-9]+", "#");
            if (guests > 0 && state.contains("waiting inside the portal")) {
                guests--;
                var zombie = net.minecraft.world.entity.EntityTypes.ZOMBIE.create(server.overworld(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                check(zombie != null, "no zombie");
                zombie.snapTo(p.getX(), p.getY(), p.getZ() - 4, 0, 0);
                zombie.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                server.overworld().addFreshEntity(zombie);
                zombie.setTarget(p);
                LOG.info("NETHER_SEARCH guest ticks={} at={}", ticks, p.blockPosition().toShortString());
            }
            if (!activity.equals(last) && !WILD || ticks % 1000 == 0) LOG.info("NETHER_SEARCH ticks={} dim={} at={} state={} obsidian={} health={} food={} clock={}",
                    ticks, p.level().dimension().identifier().getPath(), p.blockPosition().toShortString(), state,
                    p.getInventory().countItem(Items.OBSIDIAN), p.getHealth(), p.getFoodData().getFoodLevel(), MobDrops.dayTime(server.overworld().getOverworldClockTime()));
            last = activity;
            return false;
        }
        if (arrived == 0) {
            check(p.level().dimension() == Level.NETHER, "not in the Nether: " + tasks.report(ATLAS));
            arrived = ticks;
            check(guests == 0, "nobody turned up at the portal");
            var built = portal(server.overworld());
            // A generated world may have a ruined or finished portal of its own to use.
            check(built != null || WILD, "no portal within 24 blocks of where the job began");
            LOG.info("NETHER_SEARCH arrived ticks={} at={} portal={} lowest={} report={}", ticks - 30,
                    p.blockPosition().toShortString(), built == null ? "elsewhere" : built.toShortString(), lowest, tasks.report(ATLAS));
            command.accept("work Atlas overworld");
            returning = ticks;
            return false;
        }
        if (ticks < returning + 10) return false;
        check(p.level().dimension() == Level.OVERWORLD, "did not come home: " + tasks.report(ATLAS));
        LOG.info("NETHER_SEARCH home ticks={} at={} lowest={} report={}", ticks - returning, p.blockPosition().toShortString(), lowest,
                tasks.report(ATLAS));
        return true;
    }

    private static void kit(ServerPlayer p) {
        var inv = p.getInventory();
        inv.clearContent();
        inv.add(new ItemStack(Items.IRON_PICKAXE));
        inv.add(new ItemStack(Items.DIAMOND, 3));
        inv.add(new ItemStack(Items.IRON_INGOT, 4));
        inv.add(new ItemStack(Items.OAK_LOG, 6));
        inv.add(new ItemStack(Items.COBBLESTONE, 32));
        inv.add(new ItemStack(Items.BREAD, 24));
        if (WILD || GUEST) {
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            inv.add(new ItemStack(Items.IRON_SWORD));
            inv.add(new ItemStack(Items.TORCH, 16));
        }
        if (READY) {
            inv.add(new ItemStack(Items.DIAMOND_PICKAXE));
            inv.add(new ItemStack(Items.WATER_BUCKET));
            inv.add(new ItemStack(Items.FLINT_AND_STEEL));
        }
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
    }

    private static void build(ServerLevel level) {
        fill(level, 24, 88, 29, 92, 0, Blocks.GRAVEL);
        fill(level, -50, 22, -46, 26, 0, Blocks.WATER);
        // Past the 96 blocks of the first look from the start, and in nobody's line of travel to the other two.
        fill(level, 146, 20, 151, 23, 0, Blocks.LAVA);
    }

    private static void gate(ServerLevel level) {
        var corner = new BlockPos(START.getX() - 1, GROUND, START.getZ() + 8);
        for (int x = 0; x <= 3; x++) for (int y = 0; y <= 4; y++) {
            boolean frame = x == 0 || x == 3 || y == 0 || y == 4;
            level.setBlock(corner.offset(x, y, 0), (frame ? Blocks.OBSIDIAN : Blocks.NETHER_PORTAL).defaultBlockState(), 18);
        }
    }

    private static void fill(ServerLevel level, int x0, int z0, int x1, int z1, int up, Block block) {
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) level.getChunk(cx, cz);
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            level.setBlock(new BlockPos(x, GROUND + up, z), block.defaultBlockState(), 2);
    }

    private static BlockPos portal(ServerLevel level) {
        for (var pos : BlockPos.betweenClosed(START.offset(-24, -2, -24), START.offset(24, 6, 24)))
            if (level.getBlockState(pos).is(Blocks.NETHER_PORTAL)) return pos.immutable();
        return null;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
