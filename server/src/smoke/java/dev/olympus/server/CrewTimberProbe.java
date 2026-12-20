package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.function.Consumer;

/** Disposable phase 62. A neighbor takes one of the drops. Continue the same supply
 * order past an inaccessible crown to a distant grove on the team's real chart. */
public final class CrewTimberProbe {
    private final BlockPos start = new BlockPos(0, -60, 0);
    private final BlockPos close = start.south(4);
    private final BlockPos far = start.east(83);
    // This high face is still in the horizon sweep from the first stump.
    private final BlockPos high = close.west(9).above(5);
    private int ticks, ready;
    private boolean crossed, took, investigated;
    private ProjectJournal journal;
    private LiveSurface map;
    private Gather order;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Atlas");
        var level = p.level();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            check(p.getInventory().isEmpty(), "Unexpected starting stock");
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), far.south(12), 0, 0));
            command.accept("spawn Hermes");
            journal = new ProjectJournal(Path.of("crew", "project.json"));
            map = new LiveSurface(Path.of("."));
            order = new Gather(new Claims(journal, map.groves), 8, null).forCrew();
        }
        check(ticks < 2600 && p.getHealth() == 20, "Stalled at " + p.position() + " " + order.detail());
        var peer = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hermes");
        if (peer == null) return false;
        if (ready == 0) {
            ready = ticks;
            p.getInventory().setItem(0, new ItemStack(Items.IRON_AXE));
            for (var root : java.util.List.of(close, far, far.east(7))) {
                for (int i = 0; i < 4; i++) level.setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                    level.setBlockAndUpdate(root.offset(x, 4, z), Blocks.OAK_LEAVES.defaultBlockState()
                            .setValue(BlockStateProperties.DISTANCE, 1));
            }
            for (int i = 1; i <= 5; ++i) level.setBlockAndUpdate(high.below(i), Blocks.STONE.defaultBlockState());
            for (int i = 0; i < 3; ++i) level.setBlockAndUpdate(high.above(i), Blocks.BIRCH_LOG.defaultBlockState());
            for (int i = 0; i < 3; ++i) for (int z : new int[]{-1, 1})
                level.setBlockAndUpdate(high.offset(0, i, z), Blocks.BIRCH_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
            for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z)
                level.setBlockAndUpdate(high.offset(x, 3, z), Blocks.BIRCH_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
        }
        map.sample(level, new EntityPlayerMPFake[]{p, peer}, server.getTickCount(), 2);
        if (ticks < ready + 180) return false;
        if (ticks == ready + 180) {
            check(p.blockPosition().distSqr(far) > 80 * 80 && peer.blockPosition().distSqr(far) < 16 * 16,
                    "Distant tree must be on the other worker's chart");
        }
        var result = order.tick(p);
        if (!crossed && level.getBlockState(close).isAir()) {
            crossed = true;
            // The second worker crosses beside the stump, outside the next log.
            var loose = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(close), e -> e.getItem().is(Items.OAK_LOG)).getFirst();
            peer.snapTo(Vec3.atBottomCenterOf(close).add(Math.copySign(0.82, loose.getDeltaMovement().x), 0, 0));
            peer.connection.resetPosition();
        }
        investigated |= took && p.getX() < -0.8 && order.detail().endsWith("APPROACH");
        if (!took && peer.getInventory().countItem(Items.OAK_LOG) == 1) {
            took = true;
            peer.snapTo(Vec3.atBottomCenterOf(start.north(5)));
            peer.connection.resetPosition();
        }
        if (ticks % 120 == 0) Olympus.LOG.info("CREW_TIMBER pos={} paid={} tick={} detail={}",
                p.blockPosition().toShortString(), order.collected(), ticks, order.detail());
        if (result == Skill.Outcome.RUNNING) return false;
        order.stop(p);
        map.snapshot(server.getTickCount(), true);
        journal.close();
        check(result == Skill.Outcome.SUCCESS && took && investigated,
                "Expected pickup interruption and one inaccessible approach " + took + "/" + investigated + " " + order.detail());
        int logs = p.getInventory().countItem(Items.OAK_LOG);
        check(logs == 11 && order.collected() == logs && peer.getInventory().countItem(Items.OAK_LOG) == 1,
                "Wrong owner or abandoned timber " + logs);
        var axe = p.getInventory().getItem(0);
        check(axe.is(Items.IRON_AXE) && axe.getDamageValue() == 12, "Expected one axe use for each log cut");
        for (int i = 0; i < 3; ++i)
            check(level.getBlockState(high.above(i)).is(Blocks.BIRCH_LOG), "Cut the inaccessible trunk");
        for (var root : java.util.List.of(close, far, far.east(7)))
            for (int i = 0; i < 4; ++i) check(level.getBlockState(root.above(i)).isAir(), "Unfinished crown");
        Olympus.LOG.info("CREW_TIMBER owner=11 peer=1 skippedHigh=true range=83 ticks={}", ticks);
        return true;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
