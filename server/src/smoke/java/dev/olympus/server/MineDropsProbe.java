package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;

import java.util.Map;
import java.util.function.Consumer;

/**
 * A miner dies at the end of a winding tunnel through solid rock. The straight way to the drops ends at a wall.
 * Test-only setup: the rock, the tunnel, the pack, the recorded steps and the death. The way back is on foot.
 */
final class MineDropsProbe {
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    private static final int[][] BENDS = {{20, 0}, {14, 0}, {14, 6}, {8, 6}, {8, -4}, {0, -4}, {0, 0}};
    private EntityPlayerMPFake original;
    private BlockPos site;
    private int ticks, inside;

    boolean tick(EntityPlayerMPFake p, Consumer<String> command) {
        if (++ticks > 1500) throw new AssertionError("Mine recovery timeout at " + p.position().subtract(site.getX(), site.getY(), site.getZ())
                + " " + StockProbe.tasks().report(ATLAS));
        var level = p.level();
        if (original == null) {
            if (!p.onGround()) return false;
            original = p;
            site = p.blockPosition();
            var rock = Blocks.STONE.defaultBlockState();
            for (int x = -2; x <= 20; x++) for (int z = -7; z <= 9; z++) for (int y = 0; y <= 2; y++)
                level.setBlockAndUpdate(site.offset(x, y, z), rock);
            var trail = new MineTrail();
            var at = site.offset(BENDS[0][0], 0, BENDS[0][1]);
            open(p, trail, at);
            for (int i = 1; i < BENDS.length; i++) {
                var bend = site.offset(BENDS[i][0], 0, BENDS[i][1]);
                while (!at.equals(bend)) {
                    at = at.offset(Integer.signum(bend.getX() - at.getX()), 0, Integer.signum(bend.getZ() - at.getZ()));
                    open(p, trail, at);
                }
            }
            var server = level.getServer();
            server.tickRateManager().setTickRate(80);
            command.accept("mode Atlas civilization");
            trails().put(ATLAS, trail);
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), site.east(26), 0, 0));
            var pick = new ItemStack(Items.IRON_PICKAXE);
            pick.setDamageValue(77);
            p.getInventory().setItem(0, pick);
            p.getInventory().setItem(1, new ItemStack(Items.RAW_IRON, 9));
            if (!p.hurtServer(level, p.damageSources().genericKill(), 1000)) throw new AssertionError("Death rejected");
            return false;
        }
        if (p == original) return false;
        if (p.getBlockX() < site.getX() + 20) inside++;
        if (p.getInventory().countItem(Items.RAW_IRON) != 9 || p.getInventory().countItem(Items.IRON_PICKAXE) != 1) return false;
        if (p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.IRON_PICKAXE) != 1 || inside < 100
                || p.getInventory().getNonEquipmentItems().stream().noneMatch(s -> s.is(Items.IRON_PICKAXE) && s.getDamageValue() == 77))
            throw new AssertionError("Expected the original pick after a walk through the tunnel, inside=" + inside);
        for (int x = 1; x < 8; x++) if (!level.getBlockState(site.offset(x, 0, 0)).is(Blocks.STONE))
            throw new AssertionError("Cut through the rock at " + x);
        Olympus.LOG.info("MINE_DROPS ticks={} inside={} pickDamage=77 iron=9", ticks, inside);
        return true;
    }

    private static void open(EntityPlayerMPFake p, MineTrail trail, BlockPos at) {
        p.level().setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        p.level().setBlockAndUpdate(at.above(), Blocks.AIR.defaultBlockState());
        trail.record(at);
    }

    @SuppressWarnings("unchecked")
    private static Map<Agent, MineTrail> trails() {
        try {
            var manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var initiative = AgentManager.class.getDeclaredField("initiative");
            initiative.setAccessible(true);
            var trails = Initiative.class.getDeclaredField("trails");
            trails.setAccessible(true);
            return (Map<Agent, MineTrail>) trails.get(initiative.get(manager.get(null)));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
