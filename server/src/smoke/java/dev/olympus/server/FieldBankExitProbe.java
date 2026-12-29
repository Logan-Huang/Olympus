package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable comparison. A local wood scout and an empty spruce return face identical exposed dirt.
 * Both use Tasks so ordinary hole recovery can solve the return before any special bank action. */
public final class FieldBankExitProbe implements SiteLab {
    private static final String SCENE = System.getProperty("olympus.test.labCase", "");
    private final Lane back = new Lane("Atlas", 208), scout = new Lane("Hermes", 256);
    private final List<Lane> lanes = List.of(back, scout);
    private Tasks tasks;
    private SchematicBuild site;
    private MaterialTrip trip;
    private int stage;

    @Override public int limit() { return 1800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (stage == 0) {
            check(SCENE.isEmpty() || SCENE.equals("room"), "Use the default or -PlabCase=room");
            tasks = StockProbe.tasks();
            check(tasks.activeCount() == 0 && server.overworld().getSeed() == 20261217L, "Fresh SiteLab required");
            for (var lane : lanes) {
                command.accept("spawn " + lane.agent.alias());
                command.accept("mode " + lane.agent.alias() + " manual");
            }
            stage++;
            return false;
        }
        if (stage == 1 && !SiteStage.here(server, List.of(back.agent, scout.agent))) return false;
        for (var lane : lanes) {
            var p = SiteStage.player(server, lane.agent);
            check(p != null && p.isAlive() && Survival.allowed(lane.agent, p), "Lost " + lane.agent);
            if (stage <= 18 || stage <= 20 && lane.room()) lane.row(p.level(), stage - 15);
            if (stage == 19) {
                SiteStage.kit(p, Map.of());
                SiteStage.put(p, lane.home);
            }
            if (stage == 40) {
                check(p.onGround() && lane.home.equals(p.blockPosition()), "Unsettled departure");
                if (lane == back) {
                    var corner = lane.home.north(24).below(2);
                    var model = new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:air", "minecraft:spruce_log"),
                            new short[]{0, 1}, 1, 0, 0, 0, 1).withSections(null, 1);
                    var plan = SchematicPlan.analyze("Studio-Site-bank-exit.schem", model, List.of(), Map.of());
                    site = new SchematicBuild(plan, corner, List.of(lane.agent), tasks, null, List.of(), null);
                    tasks.claims().reserveYard(site, site.area());
                    check(MaterialTrip.timberSite(tasks.claims(), corner) == site, "Missing active spruce site");
                    trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 1, corner, corner.above(2), 0);
                    trip.recall(); // Only the empty BACK leg is under test. No injected stalls, trail or rescue.
                }
                SiteStage.put(p, lane.pit);
                p.setHealth(13);
                p.getFoodData().setFoodLevel(10);
                p.getFoodData().setSaturation(0);
            }
            if (stage == 52) lane.launch(p, lane == back ? trip : tasks.nearbyWood(1));
            if (stage > 52 && !lane.done) lane.observe(p, stage - 52);
        }
        stage++;
        if (!back.done || !scout.done) return false;
        tasks.claims().releaseYard(site);
        check(scout.rim > 0 && scout.soil, "Reference scout did not demonstrate the exposed soil step");
        check(back.rim > 0 && back.arrived, "Empty return lost at the bank despite scout exit, see FIELD_BANK_END");
        return true;
    }

    private final class Lane {
        final Agent agent;
        final BlockPos pit, home;
        final UUID id = UUID.randomUUID();
        Tasks.Completion end;
        Skill job;
        int cut, rim;
        boolean hole, soil, arrived, done;

        Lane(String name, int x) {
            agent = new Agent(name, name);
            pit = new BlockPos(x, 66, 192);
            home = pit.offset(-2, 4, -10);
        }

        boolean room() { return this == back && SCENE.equals("room"); }

        // Widen behind the same north face. The launch, single cut, rises and departure stay fixed.
        void row(ServerLevel level, int z) {
            for (int x = -5; x <= 5; x++) {
                boolean rim = Math.abs(x) == 5 || z == -14 || z == (room() ? 5 : 3);
                boolean floor = room() ? Math.abs(x) <= 2 && z >= 0 && z < 5 : x == 0 && z == 0;
                int height = rim ? 8 : z <= -6 ? 4 : z <= -4 ? 3 : z < 0 ? 2 : floor ? 0 : 5;
                for (int y = -1; y < height; y++) {
                    var block = x == 0 && z == -1 && y >= 0 ? Blocks.DIRT : Blocks.STONE_BRICKS;
                    level.setBlock(pit.offset(x, y, z), block.defaultBlockState(), 2);
                }
            }
        }

        void launch(EntityPlayerMPFake p, Skill work) {
            var claims = tasks.claims();
            var exit = SoilExit.find(p, claims, new NavigationTerrain(p, true).surfaceTrip(), null);
            check(pit.equals(p.blockPosition()) && p.onGround() && p.getHealth() == 13 && p.getFoodData().getFoodLevel() == 10
                    && Farm.ready(p) && !claims.nearSettlement(pit)
                    && p.getInventory().isEmpty() && (room() || exit != null) && HillClimb.haulBank(p, claims, 0, -1)
                    && Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0, "No permitted visible dirt step " + pit);
            if (room()) witnessRoom(p, claims);
            job = work;
            Olympus.LOG.info("FIELD_BANK_START agent={} pit={} home={} hp={} food={} soil={} pick=false",
                    agent.alias(), pit, home, p.getHealth(), p.getFoodData().getFoodLevel(), exit != null);
            tasks.start(agent, p, id, job, result -> end = result);
        }

        // A free adjacent step rules out SoilExit. Check the observed opening independently of that choice.
        void witnessRoom(EntityPlayerMPFake p, Claims claims) {
            var pocket = HoleExit.look(p);
            var sight = new HoleSight(p, claims, HoleExit.ordinary(claims), new HashMap<>(), Set.of(), Map.of());
            var head = pit.north().above();
            double distance = p.getEyePosition().distanceTo(Vec3.atCenterOf(head));
            int cost = sight.cut(head);
            Olympus.LOG.info("FIELD_BANK_ROOM cells={} room={} doubt={} head={} distance={} cost={}",
                    pocket.cells().size(), pocket.room(), pocket.doubt(), head, distance, cost);
            check(pocket.room() && pocket.cells().size() == 25, "Expected a visible 5x5 floor");
            check(distance <= p.blockInteractionRange() && cost != HolePlan.NEVER
                    && sight.kind(head.below()) == HolePlan.Kind.FIRM && sight.kind(head) == HolePlan.Kind.FIRM
                    && sight.kind(pit.above(2)) == HolePlan.Kind.OPEN && sight.kind(head.above()) == HolePlan.Kind.OPEN
                    && sight.kind(head.above(2)) == HolePlan.Kind.OPEN, "No safe cut and jump at " + head);
        }

        void observe(EntityPlayerMPFake p, int age) {
            var stats = p.getStats();
            var feet = p.blockPosition();
            var dirt = pit.north();
            int dug = stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT);
            int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.DIRT);
            check(p.getHealth() == 13 && !p.isInLiquid() && stats.getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0
                    && stats.getValue(Stats.BLOCK_MINED, Blocks.STONE_BRICKS) == 0 && dug <= 1 && picked <= dug
                    && stats.getValue(Stats.ITEM_USED, Items.DIRT) == 0 && p.getInventory().countItem(Items.DIRT) == picked
                    && p.getInventory().countItem(Items.SPRUCE_LOG) == 0 && p.level().getBlockState(dirt).is(Blocks.DIRT),
                    "Unsafe exit or unearned stock " + agent + " " + feet + " hp=" + p.getHealth() + " dug=" + dug + " picked=" + picked + " laid=" + stats.getValue(Stats.ITEM_USED, Items.DIRT)
                            + " step=" + p.level().getBlockState(dirt) + " job=" + tasks.report(agent));
            hole |= tasks.climbsOut(agent);
            if (dug == 1 && cut == 0) {
                check(p.level().getBlockState(dirt.above()).isAir(), "Wrong cut " + agent);
                cut = age;
            }
            if (p.onGround() && feet.getY() >= pit.getY() + 2 && feet.getZ() < dirt.getZ() && rim == 0) {
                check(cut > 0, "Unpaid ascent " + agent);
                rim = age;
            }
            if (end == null && age < 600 && !(job instanceof Gather && rim > 0)) {
                check(tasks.current(agent, id) && tasks.assigned(agent, job), "Lost original assignment " + agent);
                return;
            }
            if (job instanceof Gather) soil = scoutExited();
            arrived = job == trip && trip.homebound() && end != null && end.status().equals("succeeded")
                    && end.detail().equals("called back from the search for spruce_log")
                    && p.onGround() && home.distSqr(feet) <= 9;
            done = true;
            Olympus.LOG.info("FIELD_BANK_END agent={} age={} hole={} soil={} cut={} picked={} rim={} arrived={} at={} hp={} end={}",
                    agent.alias(), age, hole, soil, cut, picked, rim, arrived, feet, p.getHealth(), end);
        }

        // Scout remembers the start only after SoilExit succeeds. A generic rescue alone cannot qualify it.
        boolean scoutExited() {
            Scout owner = field(Gather.class, job, "scout");
            return pit.equals(field(Scout.class, owner, "previousShelf"));
        }
    }
}
