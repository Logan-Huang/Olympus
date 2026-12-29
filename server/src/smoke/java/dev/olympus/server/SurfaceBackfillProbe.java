package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Compare the same swim without and with a distant vacant crew slot.
 * The pool tests a possible cause of bot13's repeated SURFACE interruptions. Its terrain is synthetic. */
public final class SurfaceBackfillProbe implements SiteLab {
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 1_200);
    private final SwimTrial control = new SwimTrial("Atlas", 200);
    private final SwimTrial worker = new SwimTrial("Persephone", 248);
    private final List<Agent> crew = List.of(control.agent, worker.agent);
    private Tasks tasks;
    private Reflexes reflexes;
    private List<ConstructionJob> commissions;
    private SchematicArchive archive;
    private SchematicBuild site;
    private int ticks;

    @Override public int limit() { return 2 * BUDGET + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            for (var a : crew) command.accept("spawn " + a.alias());
            return false;
        }
        if (tasks == null) {
            if (!SiteStage.here(server, crew)) return false;
            AgentManager manager = TwinSitesProbe.field(Olympus.class, null, "manager");
            tasks = StockProbe.tasks();
            reflexes = TwinSitesProbe.field(AgentManager.class, manager, "reflexes");
            commissions = TwinSitesProbe.field(AgentManager.class, manager, "commissions");
            for (var trial : List.of(control, worker)) {
                command.accept("mode " + trial.agent.alias() + " manual");
                command.accept("combat " + trial.agent.alias() + " false");
                trial.stage(SiteStage.player(server, trial.agent));
            }
            return false;
        }
        if (!control.done) {
            control.run(server, 0);
            return false;
        }
        // Match the control's first airborne release to a normal 20-tick vacancy check.
        // No change to the server clock, reflex, travel task or player inputs.
        int phase = control.crest == 0 ? 0 : Math.floorMod(1 - control.crest, 20);
        if (!worker.run(server, phase)) return false;
        check(site != null, "No observed SURFACE in water to offer a vacancy");
        site.pause();
        commissions.remove(site);
        archive.close();
        check(control.landed() && worker.landed(), "Failed shoreline recovery, see SURFACE_TRIAL");
        check(worker.assigned >= worker.release && !worker.early && worker.paused == 0 && worker.departed(),
                "Expected a dry backfill and forward steps after landing, see SURFACE_TRIAL");
        return true;
    }

    // An interrupted approach leaves the original builder eligible even in manual mode.
    // No other resident is independent. Only the real manager can transfer the vacancy.
    private void offer(MinecraftServer server) {
        var plan = SiteStage.plan(server, SchematicProbe.hut());
        archive = new SchematicArchive(Path.of("surface-backfill.json"));
        var corner = worker.start.north(411).above(2).offset(-2, 0, -2);
        site = new SchematicBuild(plan, corner, List.of(worker.agent), tasks, archive,
                SchematicRecipes.capture(server), null);
        site.commissioned = true;
        tasks.claims().reserveYard(site, site.area());
        site.finished(new Tasks.Completion(UUID.randomUUID(), worker.agent, "cancelled", "fixture vacancy"));
        check(worker.agent.equals(site.vacancy(server.getTickCount())) && !site.working(worker.agent)
                && !tasks.busy(worker.agent), "No open crew slot");
        commissions.add(site);
        Olympus.LOG.info("SURFACE_VACANCY tick={} rally={}", worker.age, site.rally());
    }

    private final class SwimTrial {
        final Agent agent;
        final BlockPos pool, start, bank;
        int age, wet, seen, surface, takeovers, crest, landing, release, assigned, paused, dry;
        boolean previousDry, previousSurface, early, walking, done;
        Vec3 feet, walkFrom;
        double north;

        SwimTrial(String name, int x) {
            agent = new Agent(name, name);
            pool = new BlockPos(x, SiteStage.FLOOR, 216);
            start = pool.south(4).below(2);
            bank = pool.north(6);
        }

        // SwimProbe's ledge with a single flush opening ten blocks from the swimmer.
        // The high rim keeps the initial southward search in sight of the north bank.
        void stage(EntityPlayerMPFake p) {
            var level = p.level();
            level.getChunkAt(pool);
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) {
                var at = pool.offset(x, 0, z);
                boolean rim = Math.abs(x) == 6 || Math.abs(z) == 6;
                for (int y = -3; y < 0; y++)
                    level.setBlock(at.above(y), (rim ? Blocks.STONE : Blocks.WATER).defaultBlockState(), 2);
                if (rim && !at.equals(bank)) for (int y = 0; y <= 1; y++)
                    level.setBlock(at.above(y), Blocks.STONE.defaultBlockState(), 2);
            }
            SiteStage.put(p, pool.south(10));
            SiteStage.kit(p, Map.of("iron_ingot", 4, "raw_iron", 5, "crafting_table", 1, "cobblestone", 423));
        }

        // Only the idle control must stay put. A long walk can start sprint-jumping immediately.
        boolean landed() { return seen > 0 && wet >= 20 && surface >= 20 && release > 0 && (this != control || dry >= 4); }

        boolean departed() { return walking && previousDry && north >= 4; }

        boolean run(MinecraftServer server, int phase) {
            var p = SiteStage.player(server, agent);
            if (age == 0) {
                if (!p.onGround() || server.getTickCount() % 20 != phase
                        || !NavigationTerrain.loaded(p.level(), start, bank)) return false;
                check(!tasks.busy(agent), "Unexpected work before swim");
                SiteStage.put(p, start);
                age = 1;
                return false;
            }
            var bag = p.getInventory();
            check(p.isAlive() && p.getHealth() == p.getMaxHealth() && p.hurtTime == 0
                    && bag.countItem(Items.IRON_INGOT) == 4 && bag.countItem(Items.RAW_IRON) == 5
                    && bag.countItem(Items.CRAFTING_TABLE) == 1 && bag.countItem(Items.COBBLESTONE) == 423,
                    "Damage or cargo change at " + p.position());
            String state = reflexes.state(agent);
            boolean surfacing = state.equals("survival SURFACE");
            if (surfacing) {
                surface++;
                if (!previousSurface) takeovers++;
            }
            if (p.isInWater()) {
                wet++;
                int top = WaterCrossing.waterTop(p);
                if (surfacing && !p.isUnderWater() && top == bank.getY() - 1
                        && bank.equals(WaterCrossing.bank(p, bank.getX(), bank.getZ(), top))) seen++;
                if (this == worker && site == null && surfacing) offer(server);
            }
            // Manager runs at START. The prior END sample is the stance at the decision,
            // before this tick's physics can land the worker or carry them into water again.
            if (surface > 0 && state.isEmpty()) {
                if (!previousDry && crest == 0) crest = age;
                if (previousDry && landing > 0 && release == 0) release = age;
            }
            walking = false;
            if (this == worker && site != null && site.working(agent)) {
                var job = tasks.job(agent);
                check(site.vacancies.isEmpty() && job instanceof Walk, "Unexpected assignment " + job);
                if (assigned == 0) {
                    assigned = age;
                    early = !previousDry || release == 0;
                }
                walking = tasks.assigned(agent, job);
                if (!walking) paused++;
                else if (release > 0) {
                    // Only count actual displacement under the site Walk after the grounded release.
                    if (walkFrom == null) walkFrom = p.position();
                    north = walkFrom.z - p.getZ();
                }
            }
            previousDry = p.onGround() && !p.isInLiquid();
            previousSurface = surfacing;
            dry = previousDry && state.isEmpty() ? dry + 1 : 0;
            if (previousDry && landing == 0 && wet > 0) {
                // The leading edge of the swimmer can stand on the notch before the center crosses it.
                feet = p.position();
                check(p.getBlockX() == bank.getX() && feet.y == bank.getY()
                        && p.getBoundingBox().minZ < bank.getZ() + 1, "Unexpected landing " + feet);
                landing = age;
            }
            done = age >= BUDGET || landed() && (this == control || departed());
            if (done) Olympus.LOG.info("SURFACE_TRIAL agent={} ticks={} wet={} visible={} surface={} takeovers={} crest={} "
                            + "landing={} feet={} release={} assigned={} early={} paused={} walking={} dry={} north={} at={}",
                    agent.alias(), age, wet, seen, surface, takeovers, crest, landing, feet, release, assigned, early,
                    paused, walking, dry, north, p.position());
            age++;
            return done;
        }
    }
}
