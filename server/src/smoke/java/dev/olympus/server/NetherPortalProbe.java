package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * Test-only portal fixture on the flat test plane: a one-deep lava pool and a gravel patch in view of a worker
 * carrying a diamond pick, a water bucket, one iron ingot and cobblestone. The production job must cast and mine
 * ten obsidian, dig flint, craft flint and steel, build the frame and light it.
 */
public final class NetherPortalProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    static final BlockPos START = new BlockPos(24, -60, 44);
    private static final int GROUND = -61;
    private int ticks, deaths = -1, finished;
    private ServerPlayer body;
    private Tasks tasks;
    private float lastHealth = -1, lowest = 20;
    private double damage;
    private String last = "";
    /** Test-only: knock the builder off its scaffold twice, as a mob or a teammate can. */
    private int shoves = Boolean.getBoolean("olympus.test.portalShove") ? 2 : 0;

    /** Test-only: a lake three deep in place of the shallow pool, as in caves. What is mined over it can fall in and burn. */
    private static final boolean DEEP = Boolean.getBoolean("olympus.test.portalDeep");

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(p != null, "missing worker");
        int died = p.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS));
        if (deaths < 0) deaths = died;
        check(died == deaths && p.isAlive() && (body == null || body == p), "worker died at " + p.position() + " after " + ticks);
        check(++ticks < 30000, "portal build stalled: " + (tasks == null ? "" : tasks.state(ATLAS)) + " at " + p.position());
        var level = server.overworld();
        if (ticks == 1) {
            server.tickRateManager().setTickRate(75);
            body = p;
            build(level);
            p.snapTo(Vec3.atBottomCenterOf(START), 90, 20);
            p.connection.resetPosition();
            var inv = p.getInventory();
            inv.clearContent();
            inv.add(new ItemStack(Items.DIAMOND_PICKAXE));
            inv.add(new ItemStack(Items.WATER_BUCKET));
            inv.add(new ItemStack(Items.IRON_INGOT));
            inv.add(new ItemStack(Items.COBBLESTONE, 16));
            inv.add(new ItemStack(Items.BREAD, 8));
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            tasks = StockProbe.tasks();
            return false;
        }
        if (lastHealth >= 0 && p.getHealth() < lastHealth) damage += lastHealth - p.getHealth();
        lastHealth = p.getHealth();
        lowest = Math.min(lowest, p.getHealth());
        if (ticks == 30) command.accept("work Atlas nether_portal");
        if (ticks < 40) return false;
        if (tasks.busy(ATLAS)) {
            var state = tasks.state(ATLAS);
            int left = p.getInventory().countItem(Items.OBSIDIAN);
            if (shoves > 0 && state.contains("placing") && p.getY() > GROUND + 2.9 && p.onGround() && left <= (shoves == 2 ? 6 : 1)) {
                shoves--;
                p.push(shoves == 1 ? 0.7 : -0.7, 0.2, 0.7);
                LOG.info("NETHER_PORTAL shoved ticks={} at={} obsidian={}", ticks, p.blockPosition().toShortString(), left);
            }
            if (!state.equals(last) || ticks % 600 == 0) LOG.info("NETHER_PORTAL ticks={} at={} state={} obsidian={} flint={} health={}",
                    ticks, p.blockPosition().toShortString(), state, p.getInventory().countItem(Items.OBSIDIAN),
                    p.getInventory().countItem(Items.FLINT_AND_STEEL), p.getHealth());
            last = state;
            return false;
        }
        if (finished == 0) {
            finished = ticks;
            int portal = 0, frame = 0;
            BlockPos seen = null;
            for (var pos : BlockPos.betweenClosed(START.offset(-12, -2, -12), START.offset(12, 6, 12))) {
                var state = level.getBlockState(pos);
                if (state.is(Blocks.NETHER_PORTAL)) {
                    portal++;
                    if (seen == null) seen = pos.immutable();
                }
                if (state.is(Blocks.OBSIDIAN)) frame++;
            }
            int lava = 0;
            for (var pos : BlockPos.betweenClosed(new BlockPos(29, GROUND, 46), new BlockPos(36, GROUND, 50)))
                if (level.getBlockState(pos).is(Blocks.LAVA)) lava++;
            LOG.info("NETHER_PORTAL done ticks={} result={} portalBlocks={} obsidianInView={} lavaLeft={} carried={} damage={} lowest={} at={} portal={}",
                    ticks - 30, tasks.report(ATLAS), portal, frame, lava, p.getInventory().countItem(Items.OBSIDIAN),
                    Math.round(damage * 10) / 10.0, lowest, p.blockPosition().toShortString(), seen == null ? "none" : seen.toShortString());
            check(shoves == 0, "the fixture never shoved the builder");
            check(portal == 6, "no lit portal: " + tasks.report(ATLAS));
            check(p.getInventory().countItem(Items.FLINT_AND_STEEL) == 1, "flint and steel not kept");
        }
        return ticks > finished + 5;
    }

    /** A one-deep pool of eighteen lava sources set into the grass, and twelve gravel on the ground nearby. */
    private static void build(ServerLevel level) {
        for (int cx = 0; cx <= 3; cx++) for (int cz = 1; cz <= 4; cz++) level.getChunk(cx, cz);
        for (int x = 30; x <= 35; x++) for (int z = 47; z <= 49; z++)
            level.setBlock(new BlockPos(x, GROUND, z), Blocks.LAVA.defaultBlockState(), 2);
        if (DEEP) for (int x = 30; x <= 39; x++) for (int z = 43; z <= 53; z++) for (int down = 0; down < 3; down++)
            if (Math.hypot(x - 35, z - 48) < 5.6) level.setBlock(new BlockPos(x, GROUND - down, z), Blocks.LAVA.defaultBlockState(), 2);
        for (int x = 18; x <= 21; x++) for (int z = 38; z <= 40; z++)
            level.setBlock(new BlockPos(x, GROUND + 1, z), Blocks.GRAVEL.defaultBlockState(), 2);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
