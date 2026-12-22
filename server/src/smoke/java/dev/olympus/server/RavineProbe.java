package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Test-only open ravine. A scout shares the route before a counted iron order starts near home. */
public final class RavineProbe {
    private final Agent worker = new Agent("Hestia", "Hestia");
    private final boolean natural = "natural".equals(System.getProperty("olympus.test.ironRoute"));
    private int ticks;
    private BlockPos entrance;
    private BlockPos town;
    private int low = 320;
    private int raw;
    private Tasks.Completion end;
    private Procure order;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var scout = server.getPlayerList().getPlayerByName("AI.Hades");
        if (scout == null || ticks == 0 && !scout.onGround()) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            command.accept("spawn Hestia");
            command.accept("mode Hestia manual");
            server.tickRateManager().setTickRate(180);
            if (natural) {
                entrance = landing(level, new BlockPos(-21, 98, -13));
                town = landing(level, new BlockPos(-1, 104, -33));
            } else {
                entrance = new BlockPos(52, 74, 4);
                town = entrance.west(24);
                for (int x = -28; x <= 12; x++) for (int z = -5; z <= 5; z++) {
                    int depth = Math.clamp(x, 0, 7);
                    level.setBlockAndUpdate(entrance.offset(x, -depth - 1, z),
                            (x <= 0 ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState());
                }
                for (int y = 0; y < 2; y++) for (int x = 8; x <= 10; x++)
                    level.setBlockAndUpdate(entrance.offset(x, y - 7, 0), Blocks.IRON_ORE.defaultBlockState());
            }
            var plan = Blueprint.cottage("hearth", 7, 7, "oak", 0);
            tasks.settlement.record(new ProjectJournal.Entry(1, "Hearth house", "built",
                    town.getX() - 3, town.getY(), town.getZ() + 3, 7, 7,
                    List.of("Atlas", "Hermes", "Athena"), plan.blocks(),
                    java.util.stream.IntStream.range(0, plan.blocks().size()).boxed().toList()));
            scout.snapTo(Vec3.atBottomCenterOf(entrance));
            scout.connection.resetPosition();
        }
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(worker.id());
        if (p == null) return false;
        if (order == null) {
            if (ticks < 45) return false;
            var seen = tasks.landmarks.nearestCave(scout);
            if (seen == null && ticks < 300) return false;
            if (seen == null) throw new AssertionError("Missed open ravine from " + entrance);
            scout.snapTo(Vec3.atBottomCenterOf(town.west(2)));
            scout.connection.resetPosition();
            p.snapTo(Vec3.atBottomCenterOf(town));
            p.connection.resetPosition();
            if (!tasks.claims().nearSettlement(town)) throw new AssertionError("Expected settlement buffer");
            var pack = p.getInventory();
            pack.setItem(0, new ItemStack(Items.STONE_PICKAXE));
            pack.setItem(1, new ItemStack(Items.FURNACE));
            pack.setItem(2, new ItemStack(Items.COAL, 2));
            pack.setItem(3, new ItemStack(Items.OAK_PLANKS, 20));
            pack.setItem(4, new ItemStack(Items.CRAFTING_TABLE));
            order = new Procure(tasks, worker, "iron_ingot", 5, new MineTrail(), null);
            tasks.start(worker, p, UUID.randomUUID(), order, result -> end = result);
            Olympus.LOG.info("RAVINE town={} witness={} shared={}", town, entrance, seen);
            return false;
        }
        low = Math.min(low, p.getBlockY());
        raw = Math.max(raw, p.getInventory().countItem(Items.RAW_IRON));
        if (ticks % 300 == 0)
            Olympus.LOG.info("RAVINE ticks={} at={} raw={} job={}", ticks, p.blockPosition(), raw, order.detail());
        if (end == null && ticks < (natural ? 29000 : 3200)) return false;
        if (end == null || !end.status().equals("succeeded") || raw < 5 || low > entrance.getY() - 6
                || p.getInventory().countItem(Items.IRON_INGOT) != 5 || p.getBlockY() < entrance.getY() - 1)
            throw new AssertionError("Iron order " + end + " at " + p.blockPosition() + " lowest " + low
                    + " raw " + raw + " " + order.detail());
        if (!natural && p.getInventory().countItem(Items.COBBLESTONE) != 0)
            throw new AssertionError("Started a new shaft");
        Olympus.LOG.info("RAVINE delivered to pack raw={} ingots=5 low={} returned={} ticks={}", raw, low, p.blockPosition(), ticks);
        return true;
    }

    private static BlockPos landing(ServerLevel level, BlockPos start) {
        level.getChunkAt(start);
        return BlockPos.betweenClosedStream(start.offset(-3, -6, -3), start.offset(3, 6, 3))
                .map(BlockPos::immutable).filter(at -> level.getBlockState(at.below()).isSolidRender()
                        && level.getBlockState(at).isAir() && level.getBlockState(at.above()).isAir())
                .min(java.util.Comparator.comparingDouble(start::distSqr)).orElseThrow();
    }
}
