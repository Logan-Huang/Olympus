package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * Phase 262 with -PtreeWild=true. Generated terrain around the natural spawn. The setup takes the trunks from under wild
 * trees, the way they hang in a world where earlier crews left them. The crew then lives its ordinary first day, and
 * nobody is told about the crowns. The fixture only counts what still hangs. The trees are picked around the world spawn
 * and not around a player, so that two runs on one seed start with the same crowns.
 */
public final class FloatingCrownProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> CREW = List.of("Atlas", "Athena", "Hermes", "Hestia", "Apollo", "Iris", "Demeter", "Artemis");
    private static final int REACH = 48, CROWNS = 12, DAY = Integer.getInteger("olympus.test.treePatience", 12000);
    private final List<List<BlockPos>> crowns = new ArrayList<>();
    /** Per crown: the closest any worker came, and for how many worker ticks one stood below it with a clear view. */
    private double[] closest;
    private int[] inView;
    private int ticks;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        var players = CREW.stream().map(name -> server.getPlayerList().getPlayerByName("AI." + name)).toList();
        if (ticks == 0) {
            ticks = 1;
            server.tickRateManager().setTickRate(100);
            for (var name : CREW) if (server.getPlayerList().getPlayerByName("AI." + name) == null) command.accept("spawn " + name);
            return false;
        }
        if (ticks == 1) {
            if (players.stream().anyMatch(p -> p == null || !p.onGround())) return false;
            for (var p : players) for (var item : List.of(new ItemStack(Items.IRON_AXE), new ItemStack(Items.COOKED_BEEF, 32)))
                p.getInventory().add(item);
            hang(level, level.getRespawnData().pos());
            if (crowns.size() < 4) throw new AssertionError("Only " + crowns.size() + " wild trees near the spawn");
            for (var name : CREW) command.accept("mode " + name + " civilization");
        }
        ticks++;
        if (closest == null) {
            closest = new double[crowns.size()];
            inView = new int[crowns.size()];
            java.util.Arrays.fill(closest, 999);
        }
        for (int i = ticks % 5; i < crowns.size(); i += 5) for (var p : players) {
            var log = crowns.get(i).getFirst();
            if (!(p instanceof EntityPlayerMPFake fake) || !level.getBlockState(log).is(BlockTags.LOGS)) continue;
            double away = Math.sqrt(log.distSqr(p.blockPosition()));
            closest[i] = Math.min(closest[i], away);
            if (away <= 48 && log.getY() > p.getBlockY() && Sight.hits(Sight.throughLeaves(fake, net.minecraft.world.phys.Vec3.atCenterOf(log)), log))
                inView[i] += 5;
        }
        if (ticks % 1200 == 2) {
            var hanging = crowns.stream().map(crown -> crown.stream().filter(log -> level.getBlockState(log).is(BlockTags.LOGS)).toList())
                    .filter(crown -> !crown.isEmpty()).toList();
            LOG.info("CROWNS ticks={} hanging={} of {} logs={} at={}", ticks - 2, hanging.size(), crowns.size(),
                    hanging.stream().mapToInt(List::size).sum(), hanging.stream().map(crown -> crown.getFirst().toShortString()).toList());
        }
        if (players.stream().filter(p -> p instanceof EntityPlayerMPFake && p.isAlive()).count() < CREW.size() / 2)
            throw new AssertionError("Lost half of the crew");
        if (ticks <= DAY + 2) return false;
        for (int i = 0; i < crowns.size(); i++) LOG.info("CROWN_END at={} left={} closest={} inView={}", crowns.get(i).getFirst().toShortString(),
                crowns.get(i).stream().filter(log -> level.getBlockState(log).is(BlockTags.LOGS)).count(), Math.round(closest[i]), inView[i]);
        return true;
    }

    private void hang(ServerLevel level, BlockPos centre) {
        var visited = new HashSet<BlockPos>();
        for (var column : BlockPos.spiralAround(centre, REACH, net.minecraft.core.Direction.EAST, net.minecraft.core.Direction.SOUTH)) {
            if (crowns.size() == CROWNS) break;
            level.getChunk(column);
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, column.getX(), column.getZ());
            for (int y = top; y > top - 32; y--) {
                var cell = new BlockPos(column.getX(), y, column.getZ());
                if (!level.getBlockState(cell).is(BlockTags.OVERWORLD_NATURAL_LOGS) || visited.contains(cell)) continue;
                var tree = new ArrayList<BlockPos>();
                var next = new ArrayDeque<BlockPos>(List.of(cell));
                visited.add(cell);
                while (!next.isEmpty() && tree.size() < 80) {
                    var log = next.remove();
                    tree.add(log);
                    for (var beside : BlockPos.betweenClosed(log.offset(-1, -1, -1), log.offset(1, 1, 1)))
                        if (level.getBlockState(beside).is(BlockTags.OVERWORLD_NATURAL_LOGS) && visited.add(beside.immutable()))
                            next.add(beside.immutable());
                }
                int low = tree.stream().mapToInt(BlockPos::getY).min().orElseThrow();
                int high = tree.stream().mapToInt(BlockPos::getY).max().orElseThrow();
                // One tree with one foot, not a grove whose branches touch.
                if (tree.size() > 24 || high - low < 4 || tree.stream().filter(log -> log.getY() == low).count() != 1) continue;
                var crown = tree.stream().filter(log -> log.getY() >= high - 1).toList();
                for (var log : tree) if (log.getY() < high - 1) level.setBlock(log, Blocks.AIR.defaultBlockState(), 2);
                crowns.add(crown);
                LOG.info("CROWN_HUNG wood={} foot={} height={} logs={}", level.getBlockState(crown.getFirst()).getBlock().getDescriptionId(),
                        new BlockPos(crown.getFirst().getX(), low, crown.getFirst().getZ()).toShortString(), high - low, crown.size());
            }
        }
    }
}
