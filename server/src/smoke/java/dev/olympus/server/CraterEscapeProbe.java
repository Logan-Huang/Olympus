package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A nested blast repair yields to a free stroll longer than its normal retry. */
public final class CraterEscapeProbe implements SiteLab {
    private static final BlockPos ORIGIN = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final BlockPos START = ORIGIN.offset(-11, 0, 1);
    private static final BlockPos BLAST = ORIGIN.offset(-28, -1, 1);
    private static final String STAIRS = "cobbled_deepslate_stairs";
    private static final int PACK = 5;
    private final Agent hand = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private HoleWatch holes;
    private SchematicBuild site;
    private SchematicArchive archive;
    private Skill worker;
    private Tasks.Completion end;
    private Craters.Crater blast;
    private CraterFill first, second;
    private HoleExit stroll;
    private Vec3 previous;
    private long game;
    private int staged, started, claimed, released, retry, out, resumed, reclaimed, pausedTurn;
    private boolean approaching, walking, overlapped, returned;

    @Override public int limit() { return 2200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            holes = field(Tasks.class, tasks, "holes");
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            return false;
        }
        var p = SiteStage.player(server, hand);
        int now = server.getTickCount();
        if (site == null) {
            if (p != null && p.onGround()) stage(server, p, now);
            return false;
        }
        if (worker == null) {
            if (now - staged >= 30) start(p, command, now);
            return false;
        }
        int age = now - started;
        check(p != null && p.isAlive() && Survival.allowed(hand, p) && p.getHealth() == p.getMaxHealth()
                && !p.isInLiquid() && p.position().distanceToSqr(previous) < 1, "Lost safe footing at " + age);
        previous = p.position();
        try {
            return observe(p, age);
        } catch (AssertionError error) {
            trace("failure", p, age);
            throw error;
        }
    }

    private void stage(MinecraftServer server, EntityPlayerMPFake p, int now) {
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty()
                && Craters.view(level).isEmpty() && p.getInventory().isEmpty(), "Expected fresh SiteLab");
        server.tickRateManager().setTickRate(100);
        SiteStage.put(p, START);
        SiteStage.kit(p, Map.of(STAIRS, PACK, "dirt", 3));
        // A short slow patch on the outward leg, beyond the eight-block self-rescue margin. So wide that nobody walks round it.
        for (int x : new int[]{-12, -13}) for (int z = -20; z <= 22; z++)
            level.setBlock(ORIGIN.offset(x, -1, z), Blocks.SOUL_SAND.defaultBlockState(), 18);
        // Nine of a kind, and five in the pack. Whoever has the last pieces that a house needs is not sent off to a crater, see LastPaneProbe.
        var cells = new short[9];
        java.util.Arrays.fill(cells, (short) 1);
        var model = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air",
                "minecraft:" + STAIRS + "[facing=east,half=bottom]"), cells, 1, 0, 0, 0, 1);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-Crater-Escape.schem", model, recipes, Map.of());
        archive = new SchematicArchive(Path.of("crater-escape.json"));
        site = new SchematicBuild(plan, ORIGIN, List.of(new Agent("Hermes", "Hermes")), tasks, archive, recipes, null);
        tasks.claims().reserveYard(site, site.area());
        staged = now;
    }

    private void start(EntityPlayerMPFake p, Consumer<String> command, int now) {
        var level = p.level();
        level.getChunkAt(BLAST);
        check(p.blockPosition().equals(START) && p.onGround() && site.needsApproach(START, 0)
                && site.due().equals(Map.of(STAIRS, 9)) && level.getBlockState(BLAST).is(Blocks.GRASS_BLOCK)
                && !tasks.claims().inYard(BLAST) && Protection.permits(p, BLAST), "Invalid approach or blast");
        // Same isolated lost-cell setup as NurseryPriorityProbe. No lease, goal or recovery is seeded.
        Craters.lost(level, BLAST, level.getBlockState(BLAST), Vec3.atCenterOf(BLAST));
        level.setBlockAndUpdate(BLAST, Blocks.AIR.defaultBlockState());
        check(Craters.available(level) && Craters.view(level).size() == 1 && !Craters.plot(level, BLAST),
                "No competing outside repair");
        blast = Craters.view(level).getFirst();
        check(blast.worker == null && blast.kind == CraterPlan.Kind.BLAST && blast.center.equals(BLAST),
                "Unexpected initial blast owner");
        // Test-only initial conditions. VI makes the genuine outward Walk slow enough for
        // HoleWatch to notice. Vanilla's weaker V tail allows ordinary individual steps.
        // Both expire naturally. No more fixture inputs or world changes after dispatch.
        p.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 620, 4));
        // It ends when the watch notices, after 327 ticks here. Nobody walks out of the sand under VI.
        p.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 326, 5));
        command.accept("mode Atlas civilization");
        worker = site.volunteer(hand, p);
        check(worker != null && site.volunteers(hand), "No volunteer");
        previous = p.position();
        started = now;
        game = level.getGameTime();
        tasks.start(hand, p, id, worker, result -> end = result);
        trace("start", p, 0);
    }

    private boolean observe(EntityPlayerMPFake p, int age) {
        var level = p.level();
        // The manager offers at START_SERVER_TICK. This sample is after the world's tick.
        long offeredAt = game;
        game = level.getGameTime();
        check(game == offeredAt + 1, "Skipped a lease observation");
        check(age < 1800 && end == null && tasks.current(hand, id) && tasks.assigned(hand, worker)
                && site.volunteers(hand) && site.active(), "Lost builder or timed out");
        check(Craters.remembered(level, blast) && blast.cells.containsKey(BLAST) && level.getBlockState(BLAST).isAir()
                && p.getInventory().countItem(Items.DIRT) == 3 && p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS) == PACK
                && site.verified() == 0, "Blast or pack changed before re-admission");
        Skill child = read("child");
        Skill approach = read("siteApproach");
        Skill repair = read("repair");
        int turn = read("lastTurn");
        boolean leaving = holes.leaving(hand.id());
        boolean leased = hand.id().equals(blast.worker);
        check(leased == (repair instanceof CraterFill) && (leased || blast.worker == null)
                && (!leased || field(CraterFill.class, repair, "crater") == blast), "Lease and nested job disagree");
        if (released == 0) {
            approaching |= approach != null && child == approach;
            if (first == null && leased) {
                check(approaching && child == null && !leaving && blast.lease > level.getGameTime(),
                        "Expected a nested claim after the yard walk");
                first = (CraterFill) repair;
                claimed = age;
                trace("claimed", p, age);
            }
            if (!leaving) {
                check(first == repair, "First repair ended before rescue");
                walking |= first != null && field(CraterFill.class, first, "child") instanceof Walk;
                if (age % 100 == 0) trace("walk", p, age);
                return false;
            }
            Map<UUID, ?> bodies = field(HoleWatch.class, null, "BODIES");
            var body = bodies.get(hand.id());
            Skill exit = field(body.getClass(), body, "exit");
            check(walking && !holes.climbs(hand.id()) && exit instanceof HoleExit
                    && (boolean) field(HoleExit.class, exit, "stroll") && !leased && blast.lease == 0
                    && blast.failures == 0 && blast.retryAt - offeredAt == 100,
                    "Expected free escape and ordinary interrupted repair retry");
            stroll = (HoleExit) exit;
            released = age;
            pausedTurn = turn;
            trace("released", p, age);
        }
        if (retry == 0 && offeredAt >= blast.retryAt) {
            check(age - released == 100 && leaving && turn == pausedTurn && p.onGround() && Farm.ready(p)
                    && (leased || Craters.available(level) && SchematicBuild.betweenJobs(worker, p)),
                    "No eligible retry window during free escape");
            retry = age;
            trace("retry", p, age);
        }
        if (second == null && leased) {
            check(retry > 0 && repair != first && blast.lease > level.getGameTime(), "Invalid new lease");
            second = (CraterFill) repair;
            reclaimed = age;
            overlapped = leaving;
            trace("reclaimed", p, age);
        }
        if (leaving) {
            check(out == 0 && turn == pausedTurn && !holes.climbs(hand.id()), "Worker ran or another exit started");
            return false;
        }
        if (out == 0) {
            out = age;
            trace("out", p, age);
            check(retry > released && out > retry && turn == pausedTurn && stroll.exit() != null
                    && stroll.exit().equals(HoleSight.feet(p)) && stroll.start().getX() - stroll.exit().getX() >= 3
                    && stroll.cuts() == 0 && stroll.placed() == 0, "Expected sustained unassisted free exit");
        }
        if (resumed == 0 && turn != pausedTurn) {
            resumed = age;
            returned = child != null && child == approach && site.needsApproach(p.blockPosition(), 0);
            trace("firstTurn", p, age);
            // Keep the red run alive through the first actual worker turn to expose what took it.
            check(second == null && returned, "Blast reclaimed before first post-escape yard decision"
                    + " leavingAtClaim=" + overlapped + " reclaimed=" + reclaimed + " out=" + out + " resumed=" + resumed);
        }
        if (second == null || (int) field(CraterFill.class, second, "ticks") == 0) return false;
        check(reclaimed > resumed && returned && second == repair && leased && child == null
                && !site.needsApproach(p.blockPosition(), 0) && field(CraterFill.class, second, "child") instanceof Walk,
                "Ordinary repair did not resume after physical yard return");
        trace("pass", p, age);
        tasks.cancel(hand, p);
        tasks.claims().releaseYard(site);
        archive.close();
        return true;
    }

    private <T> T read(String name) { return field(worker.getClass(), worker, name); }

    private void trace(String phase, EntityPlayerMPFake p, int age) {
        Skill repair = read("repair");
        var slow = p.getEffect(MobEffects.SLOWNESS);
        Olympus.LOG.info("LAB_CRATER_ESCAPE phase={} age={} task={} feet={} slow={} leaving={} lastTurn={} "
                        + "claim={} release={} retry={} out={} resumed={} second={} owner={} lease={} retryAt={} game={} "
                        + "repairTicks={} approach={} job={} action={} end={}",
                phase, age, id, p.position(), slow == null ? 0 : slow.getAmplifier() + 1, holes.leaving(hand.id()),
                read("lastTurn"), claimed, released, retry, out, resumed, reclaimed, blast.worker, blast.lease,
                blast.retryAt, p.level().getGameTime(), repair == null ? -1 : (int) field(CraterFill.class, repair, "ticks"),
                read("siteApproach") != null, read("job") != null, worker.detail(), end);
    }
}
