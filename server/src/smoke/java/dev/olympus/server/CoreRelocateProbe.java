package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;

/** Disposable characterization of an automatic core replacement, separate from volunteer admission. */
public final class CoreRelocateProbe implements SiteLab {
    private static final BlockPos CENTER = new BlockPos(96, -51, 96);
    private static final Agent PRIOR = new Agent("Atlas", "Atlas");
    private static final Agent NEAR = new Agent("bot20", "bot20"), FAR = new Agent("bot24", "bot24");
    // Six online gives the two candidates a personal decision in the same round. Ares stays manual.
    private static final List<Agent> TEAM = List.of(PRIOR, new Agent("Hermes", "Hermes"), new Agent("Athena", "Athena"),
            new Agent("Ares", "Ares"), NEAR, FAR);
    private final String scene = System.getProperty("olympus.test.labCase", "idle");
    private final List<Agent> scouts = scene.equals("busy") ? List.of(NEAR, FAR) : List.of(NEAR);
    private final Map<Agent, Skill> routes = new HashMap<>();
    private AgentManager manager;
    private Tasks tasks;
    private Initiative initiative;
    private SchematicBuild site;
    private int joined, attempts, failed, started, opened;
    private Skill order;

    @Override public int limit() { return 1400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        int now = server.getTickCount();
        var level = server.overworld();
        if (server.getPlayerList().getPlayerCount() != joined) return false;
        if (joined < TEAM.size()) {
            if (joined == 0) {
                check(List.of("idle", "busy", "after").contains(scene), "Unknown case " + scene);
                level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
                server.tickRateManager().setTickRate(120);
            } else command.accept("mode " + TEAM.get(joined - 1).alias() + " manual");
            BlockPos feet = switch (joined) {
                case 4 -> CENTER.east(42);
                case 5 -> CENTER.west(108);
                default -> CENTER.offset(3 * joined, 0, 12);
            };
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), feet, 0, 0));
            command.accept("spawn " + TEAM.get(joined++).alias());
            return false;
        }
        if (manager == null) {
            command.accept("mode " + FAR.alias() + " manual");
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), CENTER.north(64), 0, 0));
            manager = (AgentManager) read(Olympus.class, null, "manager");
            initiative = (Initiative) read(AgentManager.class, manager, "initiative");
            tasks = StockProbe.tasks();
            manager.profile("maximum");
            var floor = new HashMap<BlockPos, String>();
            for (int x = 0; x < 6; x++) for (int z = 0; z < 6; z++)
                floor.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
            try {
                SchematicProbe.write(FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints/core-route.schem"),
                        new SchematicProbe.Spec("core-route", 6, 1, 6, floor));
            } catch (IOException ex) { throw new AssertionError(ex); }
            manager.preview("core-route.schem");
            return false;
        }
        if (site != null) return verify(now);
        if (attempts == 0) {
            if (now < 210 || now % 20 != 2 || !manager.projectStatus().contains("preview ready")) return false;
            for (var scout : scouts) manager.mode(scout, "civilization");
        }
        // Civilization retries on a new route after four real job failures. Leave both the choice
        // and registration of Relocate to the manager. No synthetic completions or ownership writes.
        if (attempts < 4) {
            if (failed != attempts * scouts.size()) return false;
            for (var scout : scouts) {
                var p = player(server, scout);
                check(!tasks.busy(scout) && p.onGround() && p.getInventory().isEmpty(), "Invalid empty pack setup");
                tasks.start(scout, p, UUID.randomUUID(), tasks.craft("planks", 1), result -> {
                    check(result.status().equals("failed") && result.detail().startsWith("Insufficient ingredients"),
                            "Unexpected setup result " + result);
                    initiative.outcome(result, server.getTickCount());
                    failed++;
                });
            }
            attempts++;
            return false;
        }
        if (started == 0) {
            if (failed != 4 * scouts.size() || scouts.stream().anyMatch(a -> !tasks.busy(a))) return false;
            for (var scout : scouts) {
                Skill route = tasks.job(scout);
                check(route instanceof Relocate && autonomous(scout), "Expected autonomous route " + tasks.report(scout));
                routes.put(scout, route);
            }
            started = now;
            // Backfill runs before personal choices on each balanced decision tick.
            manager.profile("balanced");
            return false;
        }
        if (scene.equals("after")) {
            if (tasks.assigned(NEAR, routes.get(NEAR))) return false;
            check(!tasks.busy(NEAR) && tasks.report(NEAR).startsWith("succeeded scouting a different route"),
                    "Expected a natural finish " + tasks.report(NEAR));
        } else {
            for (var scout : scouts) check(tasks.assigned(scout, routes.get(scout)) && autonomous(scout), "Lost route early");
        }
        if (!scene.equals("busy")) manager.mode(FAR, "civilization");
        check(tasks.busy(FAR) == scene.equals("busy"), "Wrong alternate state");
        for (var candidate : List.of(NEAR, FAR)) {
            var p = player(server, candidate);
            check(initiative.independent(candidate) && !initiative.onExpedition(candidate)
                    && Farm.ready(p) && p.onGround() && p.getFoodData().getFoodLevel() >= 5,
                    "Unavailable candidate " + candidate.alias());
        }
        var near = player(server, NEAR).blockPosition();
        var far = player(server, FAR).blockPosition();
        check(near.distSqr(CENTER) < far.distSqr(CENTER), "Candidate distances reversed");
        // Lose a named builder to a real owner walk before its first site tick. The normal
        // cancellation callback leaves the vacancy ready for the next maintenance round.
        manager.hallCrew("Atlas+Hermes+Athena", CENTER);
        site = manager.schematicBuild();
        // For a house that a player waits for, a free resident joins as a helper at once, and whoever helps fills no vacancy. This one is for nobody.
        write(ConstructionJob.class, site, "awaited", false);
        order = new Walk(CENTER.south(90), 2);
        tasks.start(PRIOR, player(server, PRIOR), UUID.randomUUID(), order, ignored -> {});
        check(PRIOR.equals(site.vacancy(now)), "Missing ready vacancy");
        opened = now;
        Olympus.LOG.info("CORE_RELOCATE case={} opened={} started={} near={} far={} nearBusy={} farBusy={}",
                scene, opened, started, near, far, tasks.busy(NEAR), tasks.busy(FAR));
        return false;
    }

    private boolean verify(int now) {
        check(tasks.assigned(PRIOR, order), "Backfill took the owner walk");
        if (site.vacancies.containsKey(PRIOR)) {
            check(now - opened <= 21, "No replacement in the first round");
            return false;
        }
        var picked = scene.equals("idle") ? FAR : NEAR;
        var live = read(AgentManager.class, manager, "live");
        var history = (Collection<?>) read(LiveSnapshot.class, live, "history");
        boolean cancelled = history.stream().anyMatch(e -> e instanceof LiveSnapshot.Event event
                && NEAR.alias().equals(event.agent()) && event.status().equals("cancelled")
                && event.detail().equals("scouting a different route"));
        Olympus.LOG.info("CORE_RELOCATE case={} tick={} nearCore={} farCore={} nearCancelled={} nearJob={} farJob={}",
                scene, now, site.working(NEAR), site.working(FAR), cancelled, tasks.report(NEAR), tasks.report(FAR));
        check(site.working(NEAR) != site.working(FAR) && site.working(picked) && tasks.busy(picked)
                && !site.volunteers(picked) && !autonomous(picked), "Wrong core replacement");
        check(cancelled == scene.equals("busy"), "Unexpected route cancellation");
        for (var scout : scouts) if (!scout.equals(picked))
            check(tasks.assigned(scout, routes.get(scout)) && autonomous(scout), "Interrupted other route");
        return true;
    }

    private boolean autonomous(Agent agent) {
        var owners = (Map<?, ?>) read(AgentManager.class, manager, "autonomous");
        return tasks.current(agent, (UUID) owners.get(agent));
    }

    private static Object read(Class<?> type, Object receiver, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(receiver);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private static void write(Class<?> type, Object receiver, String name, Object value) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(receiver, value);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
