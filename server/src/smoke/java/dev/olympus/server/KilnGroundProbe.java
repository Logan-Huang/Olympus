package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;

/**
 * A furnace in the pack, sand and coal, and nowhere to set it down: the worker stands at the end of a jetty of one block with
 * shallow water on both sides. Four furnaces of the site burn on dry ground thirty blocks away. At a lodge of the 25th somebody in such
 * a place was refused five times on the same spot and walked for logs in between, 1,600 ticks each time. The errand that the
 * builder sends is asked for up to six times, as at a site. With {@code -PlabCase=shore} dry ground begins three steps behind the worker, and
 * the furnace goes there. {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class KilnGroundProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final boolean SHORE = System.getProperty("olympus.test.labCase", "jetty").equals("shore");
    private static final BlockPos SITE = new BlockPos(120, -51, 70), END = new BlockPos(100, -51, 40);
    private static final int TIME = 1200, LOAD = 8, ERRANDS = 6, ROW = 4;

    private final Agent worker = new Agent("Atlas", "Atlas");
    private Tasks tasks;
    private SiteErrand work;
    private int ticks, since, errands, pause;

    @Override public int limit() { return 4000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn " + worker.alias());
        }
        if (!(server.getPlayerList().getPlayer(worker.id()) instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 80));
        if (ticks == 40) command.accept("mode " + worker.alias() + " manual");
        if (ticks < 60) return false;
        var loads = tasks.claims().loads;
        int now = server.getTickCount();
        if (ticks == 60) {
            // The jetty leads south to dry land. Whoever looks along it has water at both hands and at all corners.
            for (int x = -6; x <= 6; x++) for (int z = -8; z <= (SHORE ? 2 : 6); z++) if (x != 0 || z < 0) block(p, END.offset(x, -1, z), Blocks.WATER);
            put(p, END);
            p.setYRot(0);
            p.setYHeadRot(0);
            p.getInventory().clearContent();
            for (var id : List.of("furnace", "stone_pickaxe")) give(p, id, 1);
            give(p, "sand", LOAD);
            give(p, "coal", 2);
            for (int i = 0; i < ROW; i++) {
                block(p, oven(i), Blocks.FURNACE);
                tasks.claims().kilns.placed(p, oven(i));
                var kiln = loads.learn(SiteKiln.cell(oven(i)), SiteKiln.cell(SITE), SiteKiln.cell(oven(i).north()), false, now);
                loads.closed(kiln, "glass", 0, 64, SiteKiln.cell(oven(i).north()), now);
            }
            return false;
        }
        if (ticks < 80) return false;
        p.getFoodData().setFoodLevel(20);
        since++;
        if (pause > 0) {
            pause--;
            return false;
        }
        if (work == null) {
            errands++;
            work = new SiteErrand(tasks, worker, new SupplyPlan.Load(SupplyPlan.Work.SMELT, "glass", LOAD), SchematicRecipes.capture(server), SITE, SITE, needs);
        }
        var outcome = Solo.tick(work, p);
        boolean burns = loads.smelting(SiteKiln.cell(SITE), "glass", now) == ROW * 64 + LOAD;
        if (outcome == Skill.Outcome.RUNNING && since < TIME && !burns) return false;
        LOG.info("LAB_PROGRESS errand={} {} at={} ended=\"{}\"", errands, outcome, p.blockPosition().subtract(END).toShortString(), work.ended());
        work.stop(p);
        work = null;
        pause = 40;
        if (!burns && errands < ERRANDS && since < TIME) return false;
        LOG.info("LAB_RESULT case={} burns={} ticks={} errands={} at={}", SHORE ? "shore" : "ground", burns, since, errands, p.blockPosition().subtract(END).toShortString());
        if (!REPORT && SHORE) check(p.blockPosition().distManhattan(END) <= 8, "Walked off to the furnaces of the others at " + p.blockPosition().subtract(END).toShortString());
        if (!REPORT) check(burns && errands == 1, "No fire from the first errand: burns=" + burns + " errands=" + errands);
        return true;
    }

    /** What a building crew says to it. Nothing here needs a second thought. */
    private final SiteErrand.Needs needs = new SiteErrand.Needs() {
        @Override public boolean needs(String item) { return item.equals("glass"); }
        @Override public int smelting(String product) { return product.equals("glass") ? 40 : 0; }
        @Override public SiteKiln.Row kilns() { return new SiteKiln.Row(ROW + 4, ROW + 4); }
        @Override public Skill approve(EntityPlayerMPFake p, Skill step, int count) { return step; }
        @Override public void begun(EntityPlayerMPFake p, Skill step) {}
        @Override public void report(EntityPlayerMPFake p, Skill step, Skill.Outcome outcome) {}
    };

    private static BlockPos oven(int i) { return END.offset(-4 + 2 * i, 0, 30); }

    private static void block(EntityPlayerMPFake p, BlockPos at, Block block) { p.level().setBlockAndUpdate(at, block.defaultBlockState()); }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        check(p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count)), "Cannot carry " + id);
    }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void check(boolean valid, String message) { if (!valid) throw new AssertionError("Kiln ground: " + message); }
}
