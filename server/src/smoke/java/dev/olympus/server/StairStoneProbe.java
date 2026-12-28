package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Stones that the crew has laid in its mine stairs, over a restart of the server: {@code :server:smokeTwinRestart -PtwinScene=StairStoneProbe}. In the first
 * start each of the twenty-five lays one block in the middle of a stair of 24 treads, with real clicks, and the server goes down. After the second start each
 * is asked home to a house on the other side of the hill, so that whoever finds the stair shut has a whole one to cut. {@code held} is the time from standing
 * before the stone to standing higher than it. Before the notes kept such stones, a miner found a cobblestone over the tread at 191, 36, 122, nobody knew it, and the way
 * home took 1,000 ticks longer.
 * By turns it is a cobblestone or earth on the tread or a cobblestone over the head, laid to get up on it: they come out again. A cobblestone that was laid for
 * something else, and brick that somebody has put in the place of a stone while the crew was away, stay where they are.
 * For ten of them the memory of the stone is taken away after the second start, as it was before. {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class StairStoneProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean SAVE = "save".equals(System.getProperty("olympus.test.twinBoot")), REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int RISE = 24, MIDDLE = RISE / 2, TIME = 2_000, SETTLED = 40;

    private enum Kind {
        STEP, OVER, EARTH, OTHER, CHANGED;
        boolean opens() { return this == STEP || this == OVER || this == EARTH; }
        String item() { return this == EARTH ? "dirt" : "cobblestone"; }
    }

    private static final class Run {
        final Agent agent;
        final Kind kind;
        /** The memory of this stone is taken away after the second start, as it was before the notes kept it. */
        final boolean forgotten;
        final MinerCall.Calls calls = new MinerCall.Calls();
        final List<BlockPos> treads = new ArrayList<>();
        Skill going;
        boolean works;
        Tasks.Completion done;
        boolean laid;
        int there = -1, failed, before = -1, past = -1;
        float health = 20;
        String why = "";
        Run(Agent agent, Kind kind, boolean forgotten, BlockPos foot) {
            this.agent = agent;
            this.kind = kind;
            this.forgotten = forgotten;
            for (int i = 0; i <= RISE; i++) treads.add(foot.offset(0, i, i));
        }
        /** The tread from which the stone is the next thing in the way. */
        BlockPos stand() { return treads.get(kind == Kind.OVER ? MIDDLE - 2 : MIDDLE - 1); }
        /** From standing there to standing higher than the stone, by whatever way. */
        int held() { return before < 0 || past < 0 ? -1 : past - before; }
        BlockPos stone() { return kind == Kind.OVER ? treads.get(MIDDLE - 1).above(2) : treads.get(MIDDLE); }
    }

    private final List<Run> runs = new ArrayList<>();
    private Tasks tasks;
    private Initiative initiative;
    private int ticks, now;

    @Override public int limit() { return TIME + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            initiative = OrdinaryHouseProbe.field(OrdinaryHouseProbe.<AgentManager>field(null, "manager"), "initiative");
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (runs.isEmpty()) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                int i = runs.size();
                var run = new Run(new Agent(slot, slot), Kind.values()[i % Kind.values().length], i / Kind.values().length % 2 == 1, new BlockPos(200 + 96 * i, SiteStage.FLOOR, 40));
                if (SAVE) cut(server, run.treads);
                SiteStage.kit(SiteStage.player(server, run.agent), Map.of("cobblestone", 32, "dirt", 8, "stone_pickaxe", 1));
                runs.add(run);
            }
            return false;
        }
        now++;
        return SAVE ? lays(server) : climbs(server);
    }

    private boolean lays(MinecraftServer server) {
        if (now < 20) {
            for (var run : runs) SiteStage.put(SiteStage.player(server, run.agent), run.treads.get(MIDDLE + 1));
            return false;
        }
        if (now < SETTLED) return false;
        for (var run : runs) if (!run.laid) {
            var p = SiteStage.player(server, run.agent);
            if (run.going == null) {
                var place = new Place(tasks.claims(), run.kind.item(), run.stone());
                run.going = run.kind == Kind.OTHER ? place : place.toStepOn();
            }
            var result = run.going.tick(p);
            SiteStage.check(result != Skill.Outcome.FAILED, run.agent.alias() + " cannot lay it: " + run.going.detail());
            if (result == Skill.Outcome.RUNNING) continue;
            run.going.stop(p);
            run.laid = true;
        }
        if (now < 400 && runs.stream().anyMatch(run -> !run.laid)) return false;
        SiteStage.check(runs.stream().allMatch(run -> run.laid), "Not all of them were laid");
        Map<Agent, MineTrail> trails = OrdinaryHouseProbe.field(initiative, "trails");
        for (var run : runs) {
            var trail = new MineTrail();
            for (var tread : run.treads.reversed()) trail.record(SiteStage.player(server, run.agent), tread);
            trails.put(run.agent, trail);
            SiteStage.put(SiteStage.player(server, run.agent), run.treads.getFirst());
        }
        LOG.info("LAB_RESULT laid={} and the server goes down", runs.size());
        return true;
    }

    private boolean climbs(MinecraftServer server) {
        if (now < 20) {
            for (var run : runs) SiteStage.put(SiteStage.player(server, run.agent), run.treads.getFirst());
            return false;
        }
        if (now < SETTLED) return false;
        if (now == SETTLED) for (var run : runs) if (run.kind == Kind.CHANGED) server.overworld().setBlock(run.stone(), Blocks.STONE_BRICKS.defaultBlockState(), 2);
        for (var run : runs) advance(server, run);
        if (now < TIME && runs.stream().anyMatch(run -> run.there < 0)) return false;
        int wrong = 0;
        for (var run : runs) {
            boolean stands = !server.overworld().getBlockState(run.stone()).isAir(), home = run.there >= 0;
            if (!home || (run.kind.opens() && !run.forgotten ? stands : !stands)) wrong++;
            LOG.info("LAB_RESULT who={} kind={} forgotten={} home={} held={} stands={} failed={} hp={} at={} why={}", run.agent.alias(), run.kind, run.forgotten, run.there, run.held(), stands, run.failed, run.health,
                    SiteStage.player(server, run.agent).blockPosition().subtract(run.treads.getFirst()).toShortString(), run.why);
        }
        for (var kind : Kind.values()) for (boolean forgotten : new boolean[]{true, false}) {
            var same = runs.stream().filter(run -> run.kind == kind && run.forgotten == forgotten).toList();
            LOG.info("LAB_RESULT all kind={} forgotten={} home={}/{} stand={} home={} held={} failed={}", kind, forgotten, same.stream().filter(run -> run.there >= 0).count(), same.size(),
                    same.stream().filter(run -> !server.overworld().getBlockState(run.stone()).isAir()).count(), same.stream().map(run -> run.there).toList(),
                    same.stream().map(Run::held).toList(), same.stream().mapToInt(run -> run.failed).sum());
        }
        SiteStage.check(REPORT || wrong == 0, wrong + " of " + runs.size() + " wrong");
        return true;
    }

    private void advance(MinecraftServer server, Run run) {
        if (run.there >= 0) return;
        var p = SiteStage.player(server, run.agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias());
        run.health = Math.min(run.health, p.getHealth());
        if (run.before < 0 && p.onGround() && p.blockPosition().equals(run.stand())) run.before = now;
        if (run.before >= 0 && run.past < 0 && p.onGround() && p.getBlockY() > run.treads.get(MIDDLE).getY()) run.past = now;
        if (up(p, run)) {
            run.there = now;
            tasks.cancel(run.agent, p);
            return;
        }
        if (run.done != null) {
            if (run.done.status().equals("failed")) {
                run.failed++;
                if (run.why.isEmpty()) run.why = run.done.detail();
            }
            run.done = null;
            run.works = false;
        }
        if (run.works || !p.onGround() || now % 20 != 0 || !run.calls.ready(p.getBlockY(), now)) return;
        // The shipped way, as a job of the crew: the notes are read at the first question, and the trail leads up.
        var climb = initiative.comeUp(run.agent, p, tasks, run.treads.getFirst().offset(0, RISE, -60), run.calls.called(p.getBlockY()));
        if (run.forgotten) forget(server, run.stone());
        if (climb == null) {
            run.why = "no way up is known";
            return;
        }
        run.works = true;
        tasks.start(run.agent, p, UUID.randomUUID(), climb, done -> run.done = done);
    }

    private static boolean up(EntityPlayerMPFake p, Run run) { return p.onGround() && p.getBlockY() >= run.treads.getLast().getY(); }

    private static void forget(MinecraftServer server, BlockPos stone) {
        try {
            var known = TrailWalk.class.getDeclaredField("KNOWN");
            var steps = Footpaths.class.getDeclaredField("steps");
            known.setAccessible(true);
            steps.setAccessible(true);
            var paths = ((Map<?, ?>) known.get(null)).get(server);
            if (paths != null) ((Map<?, ?>) steps.get(paths)).remove(new Footpaths.Stand(stone.getX(), stone.getY(), stone.getZ()));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    /** A hill round the stair and far to the other side, where the house stands, and three blocks of air on every tread, as a miner cuts them. */
    private static void cut(MinecraftServer server, List<BlockPos> treads) {
        var level = server.overworld();
        var foot = treads.getFirst();
        for (int x = -4; x <= 4; x++) for (int z = -RISE - 12; z <= RISE + 3; z++) for (int y = -1; y < RISE; y++) {
            var pos = foot.offset(x, y, z);
            level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2 | 16);
        }
        for (var at : treads) for (int y = 0; y < 3; y++) level.setBlock(at.above(y), Blocks.AIR.defaultBlockState(), 2 | 16);
    }
}
