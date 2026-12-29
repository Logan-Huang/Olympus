package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/**
 * What kept whole houses waiting for their last blocks.
 * <ul>
 * <li>{@code pane}: the last three panes are with somebody who is shut in, and nobody counts on that pack any more. One mate comes over with sand and
 * coal, another one stands beside the furnace of the site. That one stays until the spare panes are out of it, and all three are in the wall after
 * {@link #TIME} ticks. In a house of world 6 one furnace after the other was set down and cleared away again for 3,000 ticks, because all panes were in a pack.</li>
 * <li>{@code leaf}: somebody wanted to cut a leaf to see what is behind it, and it is under the floor where nobody gets. The house counts as built all the same.
 * In world 6 one with 1,240 of 1,240 blocks stayed unfinished.</li>
 * <li>{@code step}: a step of the crew's own is shut in beside the house, and nobody gets at it. In world 1 a house stayed unfinished for three of them.</li>
 * <li>{@code bench}: the same with a workbench. In world 2 one stood on a mine stair seven blocks down.</li>
 * <li>{@code crater}: whoever has the last piece in the pack is not free for a crater, and a mate without any is. In world 6 both last panes went 80 blocks
 * away to fill one, for 1,000 ticks.</li>
 * <li>{@code far}: eight panes are missing, and the one who brings the sand for them is held up on the way home. Somebody else goes for sand from another place, and all of
 * them are in the wall after {@link #LONG} ticks. In world 3 twenty-four waited 13,500 ticks for a pack on a beach 110 blocks away.</li>
 * </ul>
 * The shut room and the packs are set up before anybody works.
 */
public final class LastPaneProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-smoke");
    private static final List<Agent> CREW = List.of(new Agent("Atlas", "Atlas"), new Agent("Iris", "Iris"), new Agent("Hermes", "Hermes"));
    private static final BlockPos SITE = new BlockPos(112, SiteStage.FLOOR, 96), ROOM = SITE.north(12), OVEN = SITE.north(5), STEP = SITE.offset(8, 1, 1);
    private static final int TIME = 1_500, PANES = 3, FAR = 34, WINDOWS = 8, BED = 45, LONG = 3_500;
    private final String scene = System.getProperty("olympus.test.labCase", "pane");
    private Tasks tasks;
    private SchematicBuild build;
    private SchematicPlan plan;
    private int settle, start, idle;
    private Agent held;
    private net.minecraft.world.phys.Vec3 spot;
    private boolean asked;

    @Override public int limit() { return 5_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            for (var agent : CREW) command.accept("spawn " + agent.alias());
            return false;
        }
        if (!SiteStage.here(server, CREW)) return false;
        int now = server.getTickCount();
        if (settle == 0) {
            for (var agent : CREW) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            packs(server);
        }
        if (++settle < 24) return false;
        if (build == null) {
            begin(server, now);
            return false;
        }
        return switch (scene) {
            case "pane" -> pane(server, now);
            case "leaf" -> leaf(server, now);
            case "step", "bench" -> step(server, now);
            case "crater" -> crater(server, now);
            case "far" -> far(server, now);
            default -> throw new AssertionError("No case " + scene);
        };
    }

    private void packs(MinecraftServer server) {
        if (scene.equals("far")) {
            for (int i = 0; i < CREW.size(); i++) {
                var p = SiteStage.player(server, CREW.get(i));
                SiteStage.put(p, SITE.north(4).east(2 * i));
                SiteStage.kit(p, Map.of("bread", 12, "stone_pickaxe", 1, "stone_axe", 1, "stone_shovel", 1, "stone_sword", 1, "dirt", 32, "coal", 4));
            }
            for (int side : new int[] {-1, 1}) for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) {
                var at = SITE.offset(side * BED + x, -1, -8 + z);
                server.overworld().setBlockAndUpdate(at, Blocks.SAND.defaultBlockState());
                tasks.claims().vision.forage.remember("sand", at.getX(), at.getY(), at.getZ(), server.getTickCount());
            }
            return;
        }
        var owner = SiteStage.player(server, CREW.getFirst());
        var sand = SiteStage.player(server, CREW.get(1));
        var oven = SiteStage.player(server, CREW.get(2));
        SiteStage.put(owner, scene.equals("pane") ? ROOM : SITE.north(4));
        SiteStage.put(sand, scene.equals("pane") ? SITE.north(6).east(FAR) : SITE.north(6).east(6));
        SiteStage.put(oven, SITE.north(3).west(2));
        SiteStage.kit(owner, scene.equals("leaf") || (scene.equals("step") || scene.equals("bench")) ? Map.of("bread", 8, "oak_planks", 1) : Map.of("bread", 8, "glass", PANES));
        SiteStage.kit(sand, scene.equals("pane") ? Map.of("bread", 8, "sand", 10, "coal", 4) : Map.of("bread", 8));
        SiteStage.kit(oven, scene.equals("pane") ? Map.of("stone_pickaxe", 1) : Map.of("bread", 8, "stone_pickaxe", 1));
        // Nobody sets out for sand like that.
        if (scene.equals("pane")) oven.getFoodData().setFoodLevel(6);
        if (scene.equals("pane"))
            for (var at : BlockPos.betweenClosed(ROOM.offset(-1, -1, -1), ROOM.offset(1, 2, 1)))
                if (!at.equals(ROOM) && !at.equals(ROOM.above())) server.overworld().setBlockAndUpdate(at, Blocks.BEDROCK.defaultBlockState());
    }

    private void begin(MinecraftServer server, int now) {
        var blocks = new HashMap<BlockPos, String>();
        if (scene.equals("leaf") || (scene.equals("step") || scene.equals("bench"))) {
            // A floor on a ring of boards, with one board beside it still to lay. The leaf hangs in the hollow.
            var standing = new HashMap<BlockPos, String>();
            for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
                if (x != 1 || z != 1) standing.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
                standing.put(new BlockPos(x, 1, z), "minecraft:oak_planks");
            }
            blocks.putAll(standing);
            blocks.put(new BlockPos(4, 0, 1), "minecraft:oak_planks");
            SiteStage.stand(server.overworld(), SITE, standing);
            if ((scene.equals("step") || scene.equals("bench"))) {
                for (var at : BlockPos.betweenClosed(STEP.offset(-1, -1, -1), STEP.offset(2, 1, 1))) server.overworld().setBlockAndUpdate(at, Blocks.BEDROCK.defaultBlockState());
                server.overworld().setBlockAndUpdate(STEP.east(), Blocks.AIR.defaultBlockState());
                server.overworld().setBlockAndUpdate(STEP, prop().defaultBlockState());
            }
            if (scene.equals("leaf")) server.overworld().setBlock(SITE.offset(1, -1, 1), Blocks.OAK_LOG.defaultBlockState(), 2);
            if (scene.equals("leaf")) server.overworld().setBlock(SITE.offset(1, 0, 1), SiteStage.state("minecraft:oak_leaves[distance=1]"), 2 | 16);
        } else for (int x = 0; x < (scene.equals("far") ? WINDOWS : PANES); x++) blocks.put(new BlockPos(x, 0, 0), "minecraft:glass");
        plan = SiteStage.plan(server, new SchematicProbe.Spec("LastPane", scene.equals("far") ? WINDOWS : 5, 2, 3, blocks));
        build = new SchematicBuild(plan, SITE, CREW, tasks, new SchematicArchive(Path.of("last-pane.json")), SchematicRecipes.capture(server), null);
        var claims = tasks.claims();
        claims.reserveYard(build, build.area());
        start = now;
        if (scene.equals("pane") || scene.equals("far")) {
            var oven = SiteStage.player(server, CREW.get(2));
            check(claims.loads.install(SiteKiln.cell(SITE), oven.getUUID(), 1, now), "No site permit");
            server.overworld().setBlockAndUpdate(OVEN, Blocks.FURNACE.defaultBlockState());
            claims.kilns.placed(oven, OVEN);
            claims.loads.closed(claims.loads.at(SiteKiln.cell(OVEN)), null, 0, 0, 0, SiteKiln.cell(OVEN.north()), now);
            FieldKilns.leave(server.overworld(), OVEN, true);
        }
        for (var agent : CREW) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
        if (scene.equals("pane")) {
            SparePieces spares = TwinSitesProbe.field(SchematicBuild.class, build, "spares");
            spares.lose(CrewGift.pair(SiteStage.player(server, CREW.getFirst()), "glass"));
        }
    }

    private long laid(MinecraftServer server) {
        return plan.targets.stream().filter(t -> !server.overworld().getBlockState(SITE.offset(t.x(), t.y(), t.z())).isAir()).count();
    }

    private Skill worker(Agent agent) {
        for (var member : TwinSitesProbe.<List<?>>field(SchematicBuild.class, build, "members"))
            if (agent.equals(TwinSitesProbe.field(member.getClass(), member, "agent"))) return (Skill) member;
        return null;
    }

    private String state(MinecraftServer server) {
        var said = new StringBuilder("laid=" + laid(server) + "/" + plan.targets.size() + " " + build.status());
        for (var agent : CREW) said.append(" | ").append(agent.alias()).append(' ').append(SchematicSupply.held(SiteStage.player(server, agent))).append(' ').append(tasks.report(agent));
        return said.toString();
    }

    private boolean done(MinecraftServer server, int now) {
        LOG.info("LAB_RESULT scene=last-pane case={} ticks={} {}", scene, now - start, state(server));
        return true;
    }

    private boolean pane(MinecraftServer server, int now) {
        check(now - start < TIME, "No spare panes after " + TIME + " ticks: " + state(server));
        boolean stands = server.overworld().getBlockState(OVEN).is(Blocks.FURNACE), glazed = laid(server) > 0
                || CREW.stream().skip(1).anyMatch(agent -> SchematicSupply.held(SiteStage.player(server, agent)).getOrDefault("glass", 0) > 0);
        check(stands || glazed, "The furnace was cleared away before anybody had a pane after " + (now - start) + " ticks: " + state(server));
        return laid(server) == PANES && done(server, now);
    }

    /** As soon as the site knows its cells the first builder on the ground takes the leaf on, the way it does for a log that nobody sees. */
    private boolean leaf(MinecraftServer server, int now) {
        if (!asked && now - start > 40) {
            for (var agent : CREW) {
                var worker = worker(agent);
                if (worker == null || TwinSitesProbe.field(worker.getClass(), worker, "body") == null) continue;
                try {
                    var part = worker.getClass().getDeclaredMethod("part", BlockPos.class);
                    part.setAccessible(true);
                    asked |= (Boolean) part.invoke(worker, SITE.offset(1, 0, 1));
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
                if (asked) break;
            }
            check(asked, "Nobody took the leaf on: " + state(server));
        }
        check(server.overworld().getBlockState(SITE.offset(1, 0, 1)).is(Blocks.OAK_LEAVES) || build.built(), "Somebody got at the leaf: " + state(server));
        return built(server, now);
    }

    private net.minecraft.world.level.block.Block prop() { return scene.equals("bench") ? Blocks.CRAFTING_TABLE : Blocks.DIRT; }

    /** The step goes on the list of the crew as if somebody had put it up. */
    private boolean step(MinecraftServer server, int now) {
        if (!asked && now - start > 40) asked = TwinSitesProbe.<java.util.Set<BlockPos>>field(SchematicBuild.class, build, "outstanding").add(STEP);
        if (asked && scene.equals("bench")) TwinSitesProbe.<java.util.Set<BlockPos>>field(SchematicBuild.class, build, "benches").add(STEP);
        check(server.overworld().getBlockState(STEP).is(prop()), "Somebody got at the step: " + state(server));
        return built(server, now);
    }

    private boolean built(MinecraftServer server, int now) {
        check(now - start < 2 * TIME, "Not finished after " + 2 * TIME + " ticks: " + state(server));
        if (build.active()) return false;
        check(build.built(), "Every block stands and the house does not count as built: " + state(server));
        return done(server, now);
    }

    /** The first one who turns home with sand comes no farther. Its job goes on, as in front of something that it does not get past. */
    private boolean far(MinecraftServer server, int now) {
        for (var agent : CREW) {
            var p = SiteStage.player(server, agent);
            if (held == null && tasks.report(agent).contains("bringing sand back") && Math.sqrt(p.blockPosition().distSqr(SITE)) > FAR) {
                held = agent;
                spot = p.position();
                LOG.info("LAB_HELD {} at={} tick={} {}", agent.alias(), p.blockPosition().toShortString(), now - start, SchematicSupply.held(p));
            }
        }
        if (held != null) {
            var p = SiteStage.player(server, held);
            if (p.position().distanceToSqr(spot) > 1) p.snapTo(spot.x, spot.y, spot.z);
        }
        if ((now - start) % 200 == 0) LOG.info("LAB_PROGRESS tick={} {}", now - start, state(server));
        check(now - start < LONG, "Not laid after " + LONG + " ticks: " + state(server));
        if (laid(server) < WINDOWS) return false;
        check(held != null, "Nobody was held up: " + state(server));
        return done(server, now);
    }

    /** One look at each of the two in every tick until the last pane stands. */
    private boolean crater(MinecraftServer server, int now) {
        EntityPlayerMPFake owner = SiteStage.player(server, CREW.getFirst()), mate = SiteStage.player(server, CREW.get(1));
        long open = PANES - laid(server);
        if (open > 0 && SchematicSupply.held(owner).getOrDefault("glass", 0) > 0)
            check(!SchematicBuild.betweenJobs(worker(CREW.getFirst()), owner), "Free for a crater with the last pieces: " + state(server));
        if (open > 0 && SchematicBuild.betweenJobs(worker(CREW.get(1)), mate)) idle++;
        check(now - start < TIME, "Not laid after " + TIME + " ticks: " + state(server));
        if (open > 0) return false;
        check(idle > 0, "The mate without pieces was never free: " + state(server));
        return done(server, now);
    }
}
