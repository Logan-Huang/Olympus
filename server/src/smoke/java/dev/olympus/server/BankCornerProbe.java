package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * In the water one or two blocks beside a bank that is too high to climb, with the low place round the corner. In three of six houses of the 26th somebody
 * stayed in such a place for 400 to 1,100 ticks. Two banks as they were there, ten of each: {@code house} is the shore beside the yard, where somebody at work
 * was pushed over the edge, and {@code corner} a steep hill that somebody without a job swims to because the crew knows the shore behind it. And five in a
 * {@code basin} of nine by nine with banks too high all round, where only a step cut into the bank helps.
 * {@code -PlabReport=true} prints the numbers without judging them, {@code -PlabTrace=true} says where the first two of each are every other tick.
 */
public final class BankCornerProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport"), TRACE = Boolean.getBoolean("olympus.test.labTrace");
    private static final int EACH = 10, APART = 160, WIDE = 20, DEEP = 6, LOADING = 200, TIME = 2_400, LONG = 200, CUT = 500;
    /** Water, or how many blocks the ground stands over the water's floor of the shore: 1 is flush with the water, 2 and more are too high. o is a 2 with water under it. */
    private static final String[] HOUSE = {
            "~~~~~~~~~12222", "~~~~~~~~~12222", "~~~~~~~~~22222", "~~~~~~~~~22222", "~~~~~~~~~22222", "~~~~~~~~o22222", "~~~~~~~o111222",
            "~~~~~~~1111122", "~~~~~~~1111111", "~~~~~~~1111111", "~~~~~~11111111", "~~~~11~~~~~111", "~~~~~~~~~~~~11", "~~~~~~~~~~~111"};
    private static final String[] CORNER = {
            "~~~~~~~~~~~~~~~~~", "~~~~~~~~~~~~~~~~~", "~~~~~~~~~~~~~~~~~", "~~~~~~~~~~~~~~~~~", "~~~~~~~~~~~~~~~~~", "~~~~~~~~~~~~~~~~~",
            "~~~~~~~~~~~~~~~~~", "~~~~~~~~~~~~~~~~~", "~~~~~~~~~~~~~~~~~", "~~~~~~~~~~~~~~~~~",
            "333333~~~~~~~~~~~", "333333333221~~~~~", "33333333333321~~~", "33333333333333~~~", "33333333333333333", "33333333333333333", "33333333333333333"};

    private static final String[] BASIN = {
            "222222222222222", "222222222222222", "222222222222222", "222~~~~~~~~~222", "222~~~~~~~~~222", "222~~~~~~~~~222", "222~~~~~~~~~222", "222~~~~~~~~~222",
            "222~~~~~~~~~222", "222~~~~~~~~~222", "222~~~~~~~~~222", "222~~~~~~~~~222", "222222222222222", "222222222222222", "222222222222222"};
    private static final List<String> KINDS = List.of("house", "corner", "basin");

    private static final class Run {
        final Agent agent;
        final String kind;
        final boolean house;
        final BlockPos corner;
        final int number;
        int out = -1;
        float least = 20;
        Run(Agent agent, int i) {
            this.agent = agent;
            kind = KINDS.get(i / EACH);
            house = kind.equals("house");
            number = i % EACH;
            corner = new BlockPos(300 + APART * number, SiteStage.FLOOR, 300 * (1 + i / EACH));
        }
        String[] shape() { return house ? HOUSE : kind.equals("corner") ? CORNER : BASIN; }
        /** Where the body falls in: the cells right under the edge, one after the other, and off the foot of the hill. */
        BlockPos start() { return house ? corner.offset(6 + number % 2, -1, 5) : corner.offset(5 + number % 4, -1, 6 + number % 3); }
        BlockPos known() { return house ? corner.offset(7, 1, 6) : corner.offset(8, 0, shape().length + 3); }
    }

    private final List<Run> runs = new ArrayList<>();
    private Tasks tasks;
    private int ticks, age;

    @Override public int limit() { return TIME + LOADING + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            tasks = StockProbe.tasks();
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (runs.isEmpty()) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                var run = new Run(new Agent(slot, slot), runs.size());
                bank(server.overworld(), run);
                SiteStage.kit(SiteStage.player(server, run.agent), Map.of("stone_pickaxe", 1));
                runs.add(run);
            }
            return false;
        }
        if (++age <= LOADING) {
            for (var run : runs) {
                var p = SiteStage.player(server, run.agent);
                SiteStage.put(p, age == LOADING ? run.start() : run.known());
                if (age == LOADING && run.house) tasks.start(run.agent, p, UUID.randomUUID(), new Post(), done -> {});
            }
            return false;
        }
        int now = age - LOADING;
        for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            if (p == null) continue;
            run.least = Math.min(run.least, p.getHealth());
            if (run.out < 0 && p.onGround() && !p.isInWater() && now > 5) run.out = now;
            var at = p.position().subtract(run.corner.getX(), run.corner.getY(), run.corner.getZ());
            if (TRACE && run.number < 4 && run.out < 0 && now % 2 == 0 && now < 500)
                LOG.info("BANK_TRACE {} t={} at={} wet={} under={} wall={}", name(run), now, String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", at.x, at.y, at.z), p.isInWater(),
                        p.isUnderWater(), p.horizontalCollision);
        }
        if (now < TIME && runs.stream().anyMatch(r -> r.out < 0)) return false;
        int late = 0;
        for (var kind : KINDS) {
            var of = runs.stream().filter(r -> r.kind.equals(kind)).toList();
            int most = kind.equals("basin") ? CUT : LONG, over = (int) of.stream().filter(r -> r.out < 0 || r.out > most).count();
            late += over;
            LOG.info("LAB_RESULT kind={} late={}/{} ticks={} mean={} health={}", kind, over, of.size(), of.stream().map(r -> r.out).toList(),
                    of.stream().mapToInt(r -> r.out < 0 ? TIME : r.out).sum() / of.size(), of.stream().map(r -> (int) r.least).toList());
        }
        SiteStage.check(REPORT || late == 0, late + " of " + runs.size() + " longer than " + LONG + " ticks in the water, or " + CUT + " in the basin");
        SiteStage.check(runs.stream().allMatch(r -> r.least > 0), "somebody drowned");
        return true;
    }

    private static String name(Run run) { return run.kind + run.number; }

    /** Work at a place, as a builder does it: it may go on from wherever the body comes ashore. */
    private static final class Post implements Skill {
        @Override public Outcome tick(EntityPlayerMPFake p) { return Outcome.RUNNING; }
        @Override public String detail() { return "at work beside the water"; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
        @Override public boolean canResumeAway() { return true; }
        @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopAll(); }
    }

    /** The drawn piece, open water round it and a wall of rock round that. The last column goes on to the east and the last row to the south. */
    private static void bank(ServerLevel level, Run run) {
        var shape = run.shape();
        int x1 = shape[0].length(), z1 = shape.length;
        for (int x = -WIDE - 1; x <= x1 + WIDE; x++) for (int z = -WIDE - 1; z <= z1; z++) {
            boolean rim = x < -WIDE || z < -WIDE || x == x1 + WIDE || z == z1 && run.house;
            if (z == z1 && !run.house) continue;
            char c = rim ? '3' : z < 0 ? run.house && x >= x1 - 5 ? '2' : '~' : x < 0 ? shape[z].charAt(0) : x >= x1 ? shape[z].charAt(x1 - 1) : shape[z].charAt(x);
            int high = c == '~' ? 0 : c == 'o' ? 2 : c - '0';
            for (int y = -DEEP; y < 4; y++) {
                boolean solid = c == 'o' ? y == 0 : y < high - 1;
                set(level, run.corner.offset(x, y, z), solid ? Blocks.STONE : y < 0 ? Blocks.WATER : Blocks.AIR);
            }
        }
    }

    private static void set(ServerLevel level, BlockPos at, Block block) {
        level.getChunk(at.getX() >> 4, at.getZ() >> 4);
        level.setBlock(at, block.defaultBlockState(), 2 | 16);
    }
}
