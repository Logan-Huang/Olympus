package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Empty-handed first kit from bot8's observed position on a generated frozen inlet. */
public final class IceTimberProbe {
    private static final boolean BANK = "bank".equals(System.getProperty("olympus.test.iceHaul"));
    private static final boolean HAUL = BANK || Boolean.getBoolean("olympus.test.iceHaul");
    private static final BlockPos START = BANK ? new BlockPos(499, 63, 640)
            : HAUL ? new BlockPos(520, 63, 635) : new BlockPos(564, 63, 669);
    private static final BlockPos YARD = new BlockPos(499, 71, 657);
    private int ticks;
    private Skill work;

    public boolean tick(EntityPlayerMPFake player, Consumer<String> command) {
        var level = player.level();
        if (++ticks == 1) {
            command.accept("mode Atlas manual");
            level.getServer().tickRateManager().setTickRate(100);
            level.getChunkAt(START);
            if (!level.getBlockState(START.below()).is(Blocks.ICE)) throw new AssertionError("Expected frozen inlet");
            player.snapTo(Vec3.atBottomCenterOf(START));
            player.connection.resetPosition();
            return false;
        }
        if (ticks < 20) return false;
        if (!player.isAlive() || player.isInWater() || player.getHealth() < player.getMaxHealth())
            throw new AssertionError("Unsafe crossing at " + player.position());
        if (HAUL) return haul(player);
        if (work == null) {
            var cell = new NavigationRoute.Cell(START.getX(), START.getZ());
            if (ticks == 20 && (NavigationTerrain.site(player).at(cell).usable()
                    || new NavigationTerrain(player, false).at(cell).usable()
                    || !new NavigationTerrain(player, false).onFoot().at(cell).level(START.getY())))
                throw new AssertionError("Only a walking route may use ice");
            if (!player.getInventory().isEmpty()) throw new AssertionError("Expected an empty pack");
            var tasks = StockProbe.tasks();
            tasks.claims().vision.observe(player);
            if (ticks % 100 != 0) return false;
            var kit = SupplyWork.firstKit(player, tasks);
            if (kit == null && ticks < 500) return false;
            if (kit == null) throw new AssertionError("No first-kit job at " + player.position()
                    + " tree=" + tasks.claims().vision.tree(player, 24, tasks.claims())
                    + " spruce=" + level.getBlockState(new BlockPos(574, 64, 669))
                    + " ready=" + Farm.ready(player) + " ground=" + player.onGround());
            work = kit.work();
        }
        var result = work.tick(player);
        int logs = player.getInventory().countItem(Items.SPRUCE_LOG);
        if (ticks % 100 == 0 || logs >= 3 || result != Skill.Outcome.RUNNING)
            Olympus.LOG.info("ICE_TIMBER tick={} pos={} logs={} job={}", ticks, player.position(), logs, work.detail());
        if (logs >= 3) {
            work.stop(player);
            return true;
        }
        if (ticks >= 1600 || result != Skill.Outcome.RUNNING)
            throw new AssertionError("Missing spruce starter kit at " + player.position() + " " + work.detail());
        return false;
    }
    private boolean haul(EntityPlayerMPFake player) {
        var inv = player.getInventory();
        if (work == null) {
            for (int i = 0; i < 35; i++) inv.setItem(i, new net.minecraft.world.item.ItemStack(Items.COBBLESTONE, 64));
            work = LoadedReturn.forSite(StockProbe.tasks(), player, YARD, 8);
            if (work == null) throw new AssertionError("Missing loaded return");
        }
        var result = work.tick(player);
        if (ticks % 100 == 0) Olympus.LOG.info("ICE_HAUL tick={} pos={} state={}", ticks, player.position(), work.detail());
        if (result == Skill.Outcome.SUCCESS && player.position().distanceTo(Vec3.atBottomCenterOf(YARD)) <= 8.5
                && inv.countItem(Items.COBBLESTONE) == 35 * 64) {
            work.stop(player);
            Olympus.LOG.info("ICE_HAUL tick={} pos={} stacks=35", ticks, player.position());
            return true;
        }
        if (ticks >= 1200 || result != Skill.Outcome.RUNNING)
            throw new AssertionError("Failed ice haul at " + player.position() + " " + work.detail());
        return false;
    }
}
