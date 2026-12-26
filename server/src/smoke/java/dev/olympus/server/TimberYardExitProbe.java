package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Two westward spruce searches from the same spot inside a graded house. */
public final class TimberYardExitProbe implements SiteLab {
    private static final int LIMIT = 2_400;
    private static final String LOG = "spruce_log";
    private final List<Lane> lanes = List.of(new Lane("Atlas", 192, 56.25f), new Lane("Hermes", 288, 101.25f));
    private int ticks;

    @Override public int limit() { return LIMIT + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var lane : lanes) command.accept("spawn " + lane.agent.alias());
            return false;
        }
        if (lanes.getFirst().trip == null) {
            if (!SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
            var plan = room();
            var map = StockProbe.tasks().claims().vision.forage;
            // The fourth and fifth west sweeps reproduce the two logged angles.
            for (int n = 0; n < 3; n++) map.departed(LOG, Direction.WEST.get2DDataValue());
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " false");
                lane.start(plan, SiteStage.player(server, lane.agent));
            }
            return false;
        }
        for (var lane : lanes) if (!lane.done) lane.tick(SiteStage.player(server, lane.agent));
        if (lanes.stream().anyMatch(l -> !l.done)) return false;
        // Keep both results even when the first scout turned back inside.
        for (var lane : lanes) check(lane.escaped, "Failed westward departure at yaw " + lane.yaw);
        return true;
    }

    /** Wrenstep drawing coordinates relative to (-65,94,-2). Keep the footprint, central post,
     * wall outline and unfilled south door. Simplify finishes and give the porch a dry step down. */
    static SchematicPlan room() {
        var cells = new short[37 * 29 * 26];
        int blocks = 0;
        int layer = 37 * 29;
        for (int z = 7; z <= 21; z++) for (int x = 10; x <= 26; x++) {
            int foot = (15 * 29 + z) * 37 + x;
            cells[foot - 2 * layer] = 1;
            blocks++;
            if (x == 10 || x == 26 || z == 7 || z == 21) continue;
            cells[foot - layer] = 2;
            blocks++;
            boolean wall = (x == 12 || x == 24) && z >= 9 && z <= 17
                    || (z == 9 || z == 17) && x >= 12 && x <= 24;
            boolean post = x == 19 && z == 12;
            if (!wall && !post) continue;
            boolean door = x == 18 && z == 17;
            cells[foot] = (short) (door ? 4 : 3);
            cells[foot + layer] = (short) (door ? 5 : post ? 3 : 2);
            cells[foot + 2 * layer] = (short) (post ? 3 : 2);
            blocks += 3;
        }
        var model = new SchematicFile.Model("schem", 37, 26, 29, List.of("minecraft:air", "minecraft:stone_bricks",
                "minecraft:oak_planks", "minecraft:spruce_log", "minecraft:spruce_door[half=lower,facing=north]",
                "minecraft:spruce_door[half=upper,facing=north]"), cells, blocks, 0, 0, 0, 1).withSections(null, 13);
        return SchematicPlan.analyze("Studio-Site-egress.schem", model, List.of(), Map.of());
    }

    private static final class Lane {
        final Agent agent;
        final BlockPos corner, start, door;
        final float yaw;
        SchematicBuild site;
        MaterialTrip trip;
        int age = -10, damage, crossedAt, readyWait;
        boolean crossed, escaped, done;

        Lane(String name, int x, float yaw) {
            agent = new Agent(name, name);
            corner = new BlockPos(x, SiteStage.FLOOR - 13, 128);
            start = corner.offset(23, 15, 11);
            door = corner.offset(18, 15, 17);
            this.yaw = yaw;
        }

        void start(SchematicPlan plan, EntityPlayerMPFake p) {
            var tasks = StockProbe.tasks();
            var claims = tasks.claims();
            site = new SchematicBuild(plan, corner, List.of(agent), tasks, null, List.of(), null);
            claims.reserveYard(site, site.area());
            for (var t : plan.targets) if (!t.item().equals("spruce_door"))
                p.level().setBlock(site.at(t), plan.state(t), 2);
            SiteStage.kit(p, Map.of());
            SiteStage.put(p, start);
            damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
            int west = Direction.WEST.get2DDataValue();
            check(site.atSiteFloor(start) && MaterialTrip.timberSite(claims, corner) == site, "Missing graded site");
            check(Direction.WEST.toYRot() + claims.vision.forage.expeditionOffset(LOG, west) == yaw, "Wrong sweep");
            trip = MaterialTrip.expedition(claims, p, LOG, 47, corner, corner.offset(37, 28, 29), 15 ^ (1 << west));
            check(trip.heading() == Direction.WEST, "Wrong direction");
        }

        void tick(EntityPlayerMPFake p) {
            check(p != null && p.isAlive() && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage,
                    "Unsafe departure " + agent);
            check(p.getInventory().countItem(Items.SPRUCE_LOG) == 0
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG) == 0, "Harvested the house");
            if (age < 0) {
                age++;
                return;
            }
            var feet = p.blockPosition();
            if (age == 0) {
                check(feet.equals(start) && p.onGround(), "Lost departure " + feet);
                var tread = Vec3.atBottomCenterOf(door).add(0, -.01, 0);
                // This short ray crosses a chunk boundary. A missing chunk can defer
                // setup, but a real miss or obstruction must fail the very first look.
                var hit = Sight.ray(p, tread);
                if (hit == null) {
                    check(++readyWait <= 100, "Doorway chunks unavailable from " + feet);
                    return;
                }
                check(Sight.hits(hit, door.below()), "Hidden doorway from " + feet);
            }
            age++;
            if (!crossed && feet.equals(door)) {
                crossed = true;
                crossedAt = age;
            }
            var result = Solo.tick(trip, p);
            int west = start.getX() - feet.getX();
            escaped = crossed && west >= 28 && p.onGround() && !p.isInLiquid()
                    && !trip.homebound() && result == Skill.Outcome.RUNNING;
            if (!escaped && age < LIMIT && !trip.homebound() && result == Skill.Outcome.RUNNING) return;
            Olympus.LOG.info("LAB_RESULT scene=timberYard agent={} yaw={} ticks={} crossed={} west={} farthest={} returning={} escaped={} feet={} crossedAt={} readyWait={} detail={}",
                    agent.alias(), yaw, age, crossed, west, trip.farthest(), trip.homebound(), escaped, feet, crossedAt, readyWait, trip.detail());
            trip.stop(p);
            StockProbe.tasks().claims().releaseYard(site);
            done = true;
        }
    }
}
