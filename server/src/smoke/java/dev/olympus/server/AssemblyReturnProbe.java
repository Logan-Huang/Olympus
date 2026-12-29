package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Interrupt the explicit approach after real progress, then run one ordinary personal choice. */
public final class AssemblyReturnProbe implements SiteLab {
    private static final Agent HAND = new Agent("bot17", "bot17");
    private static final BlockPos YARD = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final BlockPos REMOTE = YARD.east(560);
    private final boolean yard = switch (System.getProperty("olympus.test.labCase", "yard")) {
        case "yard" -> true;
        case "noYard" -> false;
        default -> throw new IllegalArgumentException("Use yard or noYard");
    };
    private final UUID approach = UUID.randomUUID(), personal = UUID.randomUUID();
    private Tasks tasks;
    private Initiative initiative;
    private SchematicBuild site;
    private Walk walk;
    private Tasks.Completion end;
    private BlockPos decision;
    private int staged, stopped, selected;

    @Override public int limit() { return 1800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn bot17");
            command.accept("mode bot17 manual");
            return false;
        }
        var p = SiteStage.player(server, HAND);
        int now = server.getTickCount();
        if (staged == 0) {
            if (p == null || !p.onGround()) return false;
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty() && tasks.storage().entries().isEmpty(), "Expected fresh SiteLab");
            server.tickRateManager().setTickRate(100);
            SiteStage.put(p, REMOTE);
            staged = now;
            return false;
        }
        check(p != null && Survival.allowed(HAND, p) && p.isAlive() && p.getHealth() == p.getMaxHealth()
                && !p.isInLiquid() && p.getInventory().isEmpty(), "Lost healthy empty volunteer");
        if (walk == null) {
            if (now - staged < 35 || !p.onGround()) return false;
            start(p, now);
            return false;
        }
        var feet = p.blockPosition();
        if (stopped == 0) {
            check(tasks.current(HAND, approach) && tasks.assigned(HAND, walk), "Lost approach " + end);
            if (!p.onGround() || distance(feet, YARD) > 484) return false;
            // A test-only release, not a simulated navigation failure. Stop and let residual motion settle.
            tasks.cancel(HAND, p);
            check(end != null && end.id().equals(approach) && end.status().equals("cancelled"), "Wrong release");
            stopped = now;
            return false;
        }
        if (decision == null) {
            if (now - stopped < 12 || !p.onGround() || !Farm.ready(p)) return false;
            return choose(p, now);
        }
        check(tasks.current(HAND, personal) && tasks.assigned(HAND, walk) && now - selected < 240,
                "Could not verify regroup movement " + feet + " " + walk.detail() + " " + end);
        double lost = distance(feet, YARD) - distance(decision, YARD);
        if (lost < 8 || distance(decision, REMOTE) - distance(feet, REMOTE) < 8) return false;
        Olympus.LOG.info("ASSEMBLY_REVERSE yard={} id={} from={} at={} lost={} ticks={}",
                yard, personal, decision, feet, lost, now - selected);
        tasks.cancel(HAND, p);
        check(!yard, "Cached assembly reversed real yard progress under a new task at " + feet);
        return true;
    }

    private void start(EntityPlayerMPFake p, int now) {
        AgentManager manager = field(Olympus.class, null, "manager");
        initiative = field(AgentManager.class, manager, "initiative");
        manager.mode(HAND, "civilization");
        manager.combat(HAND, false);
        // Exclude unrelated new shifts. Reflexes, observation and the real Tasks lifecycle continue.
        try {
            var enabled = AgentManager.class.getDeclaredField("planningEnabled");
            var resumes = AgentManager.class.getDeclaredField("planningResumes");
            enabled.setAccessible(true);
            resumes.setAccessible(true);
            resumes.setInt(manager, now + limit());
            enabled.setBoolean(manager, false);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
        check(p.blockPosition().equals(REMOTE) && !p.level().getServer().isUnderSpawnProtection(p.level(), REMOTE, p)
                && initiative.home(HAND) == null && tasks.settlement.completed().isEmpty()
                && REMOTE.equals(initiative.surveyCenter(HAND, p, tasks)), "No prior remote assembly");
        if (yard) {
            var model = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air", "minecraft:spruce_log"),
                    new short[]{1,1,1,1,1,1,1,1,1}, 9, 0, 0, 0, 1);
            var plan = SchematicPlan.analyze("assembly.schem", model, List.of(), Map.of());
            site = new SchematicBuild(plan, YARD.offset(-1, 0, -1), List.of(new Agent("Atlas", "Atlas")),
                    tasks, null, List.of(), null);
            tasks.claims().reserveYard(site, site.area());
        }
        // Same explicit destination and empty surface approach as dispatch, even in the unclaimed control.
        walk = new Walk(YARD, 8).timberReturn(REMOTE, tasks.claims());
        tasks.start(HAND, p, approach, walk, result -> end = result);
    }

    private boolean choose(EntityPlayerMPFake p, int now) {
        decision = p.blockPosition();
        var claims = tasks.claims();
        Map<Agent, BlockPos> assembly = field(Initiative.class, initiative, "assembly");
        Collection<?> reports = field(Salvage.class, claims.salvage, "reports");
        Map<?, ?> drops = field(TimberDrops.class, claims.timberDrops, "pending");
        check(REMOTE.equals(assembly.get(HAND)) && distance(decision, REMOTE) > 56 && distance(decision, REMOTE) <= 128
                && distance(decision, YARD) <= 484 && !tasks.busy(HAND) && initiative.due(HAND, now)
                && initiative.canShare(HAND) && initiative.home(HAND) == null && tasks.settlement.completed().isEmpty()
                && reports.isEmpty() && drops.isEmpty(), "Ambiguous regroup setup at " + decision);
        check(yard ? site.active() && claims.sites().contains(site) && YARD.equals(claims.meetingPoint())
                : claims.meetingPoint() == null && claims.sites().isEmpty(), "Wrong yard state");
        var skill = tasks.personalChoice(HAND, false, () ->
                initiative.choose(HAND, p, tasks, tasks.settlement, false, false));
        var goal = initiative.goal(HAND, "");
        check(skill != null && goal != null, "No personal choice");
        Vec3 target = skill instanceof Walk ? field(Walk.class, skill, "goal") : null;
        var destination = target == null ? null : BlockPos.containing(target);
        Olympus.LOG.info("ASSEMBLY_CHOICE yard={} explicit={} from={} at={} remaining={} meeting={} objective={} progress={} skill={} destination={}",
                yard, approach, REMOTE, decision, distance(decision, YARD), claims.meetingPoint(),
                goal.objective(), goal.progress(), skill.detail(), destination);
        if (!REMOTE.equals(destination)) {
            check(yard && (YARD.equals(destination) || goal.objective().equals("Stock the settlement")),
                    "Expected an ordinary shift or a yard walk, got " + goal);
            skill.stop(p);
            claims.release(skill);
            return true;
        }
        check(goal.objective().equals("Regroup at the settlement")
                && goal.progress().equals("Meeting point " + REMOTE.toShortString()), "Different return " + goal);
        end = null;
        selected = now;
        walk = (Walk) skill;
        tasks.start(HAND, p, personal, walk, result -> end = result);
        return false;
    }

    private static double distance(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }
}
