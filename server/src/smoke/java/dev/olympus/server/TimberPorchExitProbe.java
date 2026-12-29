package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Three actual mangrove bearings from the porch outside the south door.
 * Compare with -PlabCase=solid (replace only the stairs) or filled (repair only the hole). */
public final class TimberPorchExitProbe implements SiteLab {
    private static final String CASE = System.getProperty("olympus.test.labCase", "stairs");
    private static final String LOG = "mangrove_log";
    private static final int LIMIT = 2_400;
    private final List<Lane> lanes = List.of(new Lane("Atlas", 192, Direction.NORTH, 146.25f),
            new Lane("Hermes", 288, Direction.EAST, 236.25f), new Lane("Ares", 384, Direction.SOUTH, -33.75f));
    private int ticks;

    @Override public int limit() { return LIMIT + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var lane : lanes) command.accept("spawn " + lane.agent.alias());
            return false;
        }
        if (lanes.getFirst().trip == null) {
            if (!SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
            var plan = porch();
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " false");
                lane.start(plan, SiteStage.player(server, lane.agent));
            }
            return false;
        }
        for (var lane : lanes) if (!lane.done) lane.tick(SiteStage.player(server, lane.agent));
        if (lanes.stream().anyMatch(l -> !l.done)) return false;
        for (var lane : lanes) check(lane.escaped, "Trapped on the porch heading " + lane.heading);
        return true;
    }

    /** Keep the original room. Restore the drawing's three-wide porch, side posts,
     * planter edges and stairs at local Z 21. Simplify the gardens and lower path. */
    static SchematicPlan porch() {
        check(List.of("stairs", "solid", "filled").contains(CASE), "Unknown porch case " + CASE);
        var base = TimberYardExitProbe.room().model;
        var palette = new ArrayList<>(base.palette());
        check(palette.size() == 6 && palette.get(3).equals("minecraft:spruce_log"), "Unexpected room palette");
        palette.addAll(List.of("minecraft:spruce_planks", "minecraft:spruce_fence[north=true,south=true]",
                "minecraft:cobblestone_stairs[facing=north,half=bottom,shape=straight]", "minecraft:dirt_path",
                "minecraft:spruce_trapdoor[facing=south,open=true]", "minecraft:cobblestone"));
        var cells = base.cells().clone();
        for (int z = 18; z <= 21; z++) for (int x = 11; x <= 25; x++) {
            int floor = base.index(x, 14, z);
            boolean lane = x >= 17 && x <= 19;
            boolean edge = x == 16 || x == 20;
            if (lane) {
                cells[floor] = (short)(z == 21 ? 8 : 6);
                if (z == 21) cells[base.index(x, 13, 22)] = 9;
            } else if (edge && z <= 20) {
                cells[floor] = 11;
                if (z == 19) cells[base.index(x, 15, z)] = 7;
                else for (int y = 15; y <= 17; y++) cells[base.index(x, y, z)] = 3;
            } else {
                cells[floor] = (short)(z == 18 ? 11 : z == 19 && x >= 13 && x <= 23 ? 10 : 0);
            }
        }
        int blocks = 0;
        for (short cell : cells) if (cell > 0) blocks++;
        var model = new SchematicFile.Model("schem", 37, 26, 29, palette, cells, blocks, 0, 0, 0, 1)
                .withSections(null, 13);
        return SchematicPlan.analyze("Studio-Site-porch.schem", model, List.of(), Map.of());
    }

    static void stage(ServerLevel level, SchematicBuild site, SchematicPlan plan, String variant) {
        for (var t : plan.targets) {
            // The door is still requested. Bot6 stood in the eastern fence cell and
            // two blocks below the center plank. These omissions model those reports.
            if ("spruce_door".equals(t.item()) || t.x() == 20 && t.z() == 19 && t.y() == 15
                    || !variant.equals("filled") && t.x() == 18 && t.z() == 18 && t.y() <= 14) continue;
            var state = plan.state(t);
            if (variant.equals("solid") && state.is(Blocks.COBBLESTONE_STAIRS)) state = Blocks.COBBLESTONE.defaultBlockState();
            level.setBlock(site.at(t), state, 2);
        }
    }

    private static final class Lane {
        final Agent agent;
        final Direction heading;
        final float yaw;
        final BlockPos corner, start;
        SchematicBuild site;
        MaterialTrip trip;
        int age = -10, damage, treadAt, pathAt, holeAt;
        boolean escaped, done;

        Lane(String name, int x, Direction heading, float yaw) {
            agent = new Agent(name, name);
            this.heading = heading;
            this.yaw = yaw;
            corner = new BlockPos(x, SiteStage.FLOOR - 13, 128);
            start = corner.offset(17, 15, heading == Direction.NORTH ? 19 : 18);
        }

        void start(SchematicPlan plan, EntityPlayerMPFake p) {
            var tasks = StockProbe.tasks();
            var claims = tasks.claims();
            site = new SchematicBuild(plan, corner, List.of(agent), tasks, null, List.of(), null);
            claims.reserveYard(site, site.area());
            stage(p.level(), site, plan, CASE);
            SiteStage.kit(p, Map.of());
            SiteStage.put(p, start);
            damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
            check(site.atSiteFloor(start) && MaterialTrip.timberSite(claims, corner) == site, "Missing graded site");
            int direction = heading.get2DDataValue();
            for (int i = 0; i < 3; i++) claims.vision.forage.departed(LOG, direction);
            trip = MaterialTrip.expedition(claims, p, LOG, 1, corner, corner.offset(37, 28, 29), 15 ^ (1 << direction));
            float actual = TwinSitesProbe.field(MaterialTrip.class, trip, "yaw");
            check(trip.heading() == heading && actual == yaw, "Wrong porch bearing " + actual);
        }

        void tick(EntityPlayerMPFake p) {
            check(p != null && p.isAlive() && !p.isInLiquid() && p.getInventory().isEmpty()
                    && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG) == 0
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_PLANKS) == 0, "Unsafe porch exit " + agent);
            if (++age <= 0) return;
            var feet = p.blockPosition();
            if (age == 1) {
                check(p.onGround() && feet.equals(start), "Lost porch start " + feet);
                var step = corner.offset(17, 14, 21);
                var top = Vec3.atBottomCenterOf(step).add(0, .99, -.25);
                check(Sight.hits(Sight.ray(p, top), step), "Hidden front step " + step);
                var cell = new NavigationRoute.Cell(step.getX(), step.getZ());
                var view = new NavigationTerrain(p, true).onFoot().surfaceTrip();
                Olympus.LOG.info("LAB_START scene=timberPorch case={} agent={} yaw={} feet={} step={} floor={}",
                        CASE, agent.alias(), yaw, feet, step, view.at(cell));
            }
            var at = feet.subtract(corner);
            if (p.onGround()) {
                if (at.getX() == 18 && at.getZ() == 18 && at.getY() == 13 && holeAt == 0) holeAt = age;
                if (at.getX() >= 17 && at.getX() <= 19) {
                    if (at.getZ() == 21 && treadAt == 0) treadAt = age;
                    if (at.getZ() >= 22 && at.getY() < 15 && pathAt == 0) pathAt = age;
                }
            }
            var result = Solo.tick(trip, p);
            double forward = p.position().subtract(Vec3.atBottomCenterOf(start)).dot(Vec3.directionFromRotation(0, yaw));
            escaped = forward >= 24 && p.onGround() && !trip.homebound() && result == Skill.Outcome.RUNNING;
            if (!escaped && age < LIMIT && !trip.homebound() && result == Skill.Outcome.RUNNING) return;
            Olympus.LOG.info("LAB_RESULT scene=timberPorch case={} agent={} yaw={} ticks={} holeAt={} treadAt={} pathAt={} forward={} farthest={} returning={} escaped={} feet={} detail={}",
                    CASE, agent.alias(), yaw, age, holeAt, treadAt, pathAt, (int)forward, trip.farthest(),
                    trip.homebound(), escaped, feet, trip.detail());
            trip.stop(p);
            StockProbe.tasks().claims().releaseYard(site);
            done = true;
        }
    }
}
