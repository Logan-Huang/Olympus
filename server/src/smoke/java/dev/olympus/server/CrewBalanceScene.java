package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One case of {@link CrewBalanceProbe} on ground of its own, with the same twenty-five residents. */
final class CrewBalanceScene {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    /** Only report. The unchanged code runs through to the end this way. */
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int W = 26, D = 13;
    /**
     * The cottage from the assignment without the two wall courses under its eaves. Rows run from north to south.
     * All open cells are in reach from the lawn, so this scene counts who comes and goes and not how well they climb.
     */
    private static final String[] LAYERS = {
            "LSSSSSL .SSSSS. .SPPPS. .SPPPS. .SPPPS. .SSSSS. .......",
            "PPPPPPP PLSPSLP PS...SP PS...SP PS...SP PLSSSLP P.....P",
            ".S...S. .SS.SS. .S...S. .S...S. .S...S. .SSSSS. .S...S.",
            "..SSS.. ..SSS.. ..SSS.. ..SSS.. ..SSS.. ..SSS.. ..SSS.."};
    private static final Agent CARRIER = agent(20), ORDERED = agent(24), MANUAL = agent(23);

    private static final class Watch {
        final String name;
        SchematicBuild build;
        Set<String> crew = Set.of();
        int joins, leaves, peak, crowded, finished = -1, stopped = -1, stoppedAt;
        long hands;
        Watch(String name) { this.name = name; }

        void look(int tick) {
            var now = new HashSet<>(build.snapshot().workers());
            if (!build.active()) now.clear();
            for (var a : now) if (!crew.contains(a)) joins++;
            for (var a : crew) if (!now.contains(a)) leaves++;
            crew = now;
            hands += now.size();
            peak = Math.max(peak, now.size());
            if (now.size() > 8) crowded++;
            if (finished < 0 && build.built()) finished = tick;
        }

        String line(int tick) {
            var s = build.stats();
            int wait = s.spent(SiteStats.Use.WAIT), all = 0;
            for (var use : SiteStats.Use.values()) all += s.spent(use);
            return String.format(Locale.ROOT, "%s=%d/%d finished=%d hands=%.1f peak=%d joins=%d leaves=%d useful=%d wait=%d share=%.0f%% paid=%d longestGap=%d per1000useful=%.1f",
                    name, build.verified(), build.total(), finished, hands / (double) Math.max(1, tick), peak, joins, leaves, all - wait, wait,
                    100.0 * (all - wait) / Math.max(1, all), s.paid(), s.longestGap(), 1000.0 * s.paid() / Math.max(1, all - wait));
        }
    }

    private final String CASE;
    private final int TICKS;
    private final boolean ONE_PACK;
    private final BlockPos HALL, COTTAGE;
    private final List<Agent> team = IntStream.range(0, Roster.SLOTS.size()).mapToObj(CrewBalanceScene::agent).toList();
    private final Watch hall = new Watch("hall"), cottage = new Watch("cottage");
    private final Map<BlockPos, BlockState> staged = new HashMap<>();
    private AgentManager manager;
    private Tasks tasks;
    private Skill order;
    private int joined, setup, ticks, outside, otherAtStop;
    private boolean raided;
    private int raidAt, hallAtRaid, cottageAtRaid, awayAtRaid;
    /** Ticks in which the small site was unfinished with nobody on its crew, or with its whole crew far from it, and how
     * many of them while at least one pair of hands at the hall had nothing to do. */
    private int empty, emptySpare, deserted, desertedSpare, hallWaits;

    private static Agent agent(int i) { return new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i)); }

    /** @param hall corner of the hall. The lawn is one block below it: the floors lie on it, not in it. */
    CrewBalanceScene(String name, BlockPos hall, int ticks) {
        CASE = name;
        TICKS = ticks;
        ONE_PACK = name.equals("carrier") || name.equals("late");
        HALL = hall;
        COTTAGE = hall.offset(23, 0, 17);
    }

    /** Both orders end and everybody waits for the player again. */
    void close(MinecraftServer server, Consumer<String> command) {
        for (var agent : team) command.accept("mode " + agent.alias() + " manual");
        for (var site : List.of(hall, cottage)) if (site.build != null && site.build.active())
            manager.construction("stop", site.build.corner(), site.build.fingerprint());
        for (var agent : team) if (tasks != null && player(server, agent) != null) tasks.cancel(agent, player(server, agent));
        for (var husk : server.overworld().getEntities(EntityTypes.HUSK, h -> true)) husk.discard();
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        var list = server.getPlayerList();
        if (joined < team.size() && list.getPlayerCount() == team.size()) {
            // The same people as in the case before. They come over once all are on their feet.
            if (list.getPlayers().stream().anyMatch(p -> !p.isAlive() || !p.onGround())) return false;
            stage(level);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), place(5), 0, 0));
            for (; joined < team.size(); joined++) {
                var p = player(server, team.get(joined));
                p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(place(joined)));
                p.connection.resetPosition();
                p.getFoodData().setFoodLevel(20);
                p.setHealth(p.getMaxHealth());
            }
            return false;
        }
        if (joined < team.size()) {
            if (list.getPlayerCount() != joined) return false;
            if (joined == 0) {
                server.tickRateManager().setTickRate(200);
                level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RESPAWN_RADIUS, 0, server);
                stage(level);
            }
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), place(joined), 0, 0));
            // Nobody founds a house of their own before the two orders are in. That would be a third site.
            if (joined > 0) command.accept("mode " + team.get(joined - 1).alias() + " manual");
            command.accept("spawn " + team.get(joined++).alias());
            return false;
        }
        if (list.getPlayerCount() != team.size()) return false;
        if (setup == 0) {
            manager = SiteLabKit.manager();
            tasks = StockProbe.tasks();
            command.accept("mode " + team.getLast().alias() + " manual");
            for (var agent : team) kit(player(server, agent), agent);
            manager.preview("balance-hall.schem");
            setup = 1;
        }
        if (setup == 1 || setup == 2) {
            if (!manager.projectStatus().contains("preview ready")) return false;
            // Whoever carries the sandstone helps in the hall by the time the cottage is ordered.
            if (CASE.equals("late") && setup == 2 && !hall.build.snapshot().workers().contains(CARRIER.alias())) return false;
            // Two residents stay with the player: one gets an order, the other is not to do anything by itself.
            if (setup == 1) for (var agent : team) if (!agent.equals(MANUAL) && !agent.equals(ORDERED)) command.accept("mode " + agent.alias() + " civilization");
            var site = setup == 1 ? hall : cottage;
            var names = setup == 1 ? team.subList(3, 8) : team.subList(0, 3);
            var center = setup == 1 ? HALL.offset((W - 1) / 2, 0, (D - 1) / 2) : COTTAGE.offset(3, 0, 3);
            manager.hallCrew(String.join("+", names.stream().map(Agent::alias).toList()), center);
            site.build = manager.schematicBuild();
            check(site.build.corner().equals(setup == 1 ? HALL : COTTAGE), "Wrong place " + site.build.corner());
            if (setup++ == 1) manager.preview("balance-cottage.schem");
            else {
                command.accept("travel " + ORDERED.alias() + " " + (HALL.getX() - 400) + " " + HALL.getY() + " " + HALL.getZ());
                order = tasks.job(ORDERED);
                check(order != null, "The player's order was not taken");
            }
            return false;
        }
        ticks++;
        for (var site : List.of(hall, cottage)) site.look(ticks);
        owners();
        if (ticks % 20 == 0) shares(server);
        // Nobody may take the house apart for its blocks. Say who stood there if it happens.
        staged.entrySet().removeIf(b -> {
            if (level.getBlockState(b.getKey()).is(b.getValue().getBlock())) return false;
            LOG.info("LAB_LOST tick={} cell={} was={} now={} near={}", ticks, b.getKey().subtract(COTTAGE).toShortString(), b.getValue().getBlock(), level.getBlockState(b.getKey()),
                    list.getPlayers().stream().filter(p -> p.blockPosition().closerThan(b.getKey(), 7)).map(p -> p.getScoreboardName() + " " + holds(p) + " " + tasks.state(team.stream()
                            .filter(a -> a.id().equals(p.getUUID())).findFirst().orElseThrow())).toList());
            return true;
        });
        if (CASE.equals("stop")) stop(hall, HALL, cottage, 600);
        if (CASE.equals("stopsmall")) stop(cottage, COTTAGE, hall, 40);
        if (CASE.equals("raid")) raid(server, level);
        if (ticks == 150) {
            // What one look at both sites costs the server thread.
            long from = System.nanoTime();
            for (int i = 0; i < 50; i++) for (var site : List.of(hall, cottage)) site.build.need();
            LOG.info("LAB_COST both sites {} us, {} | {}", (System.nanoTime() - from) / 50_000, hall.build.need(), cottage.build.need());
        }
        if (ticks % 40 == 10 && ticks < 1000 && ONE_PACK && !cottage.crew.contains(CARRIER.alias())) {
            // Why does the one with the last sandstone not come?
            var p = player(server, CARRIER);
            LOG.info("LAB_CARRIER tick={} job={} ground={} food={} cottage={}", ticks, tasks.busy(CARRIER) ? tasks.state(CARRIER) : "none",
                    p.onGround(), p.getFoodData().getFoodLevel(), cottage.build.need());
        }
        if (ticks % 200 == 0) {
            LOG.info("LAB_STEP tick={} {} | {}", ticks, hall.line(ticks), cottage.line(ticks));
            LOG.info("LAB_OPEN cottage={} blocker={} sandstone={} {}", cottage.build.open(12), cottage.build.status(),
                    list.getPlayers().stream().filter(p -> holds(p) > 0).map(p -> p.getScoreboardName() + "=" + holds(p)).toList(), cottage.build.actions());
            if (ticks % 1000 == 0) LOG.info("LAB_HALL {} {}", hall.build.status(), hall.build.actions());
        }
        boolean over = switch (CASE) {
            case "stop" -> cottage.finished > 0 && ticks > hall.stopped + 1500;
            case "stopsmall" -> ticks > cottage.stopped + 1500;
            default -> cottage.finished > 0 && (hall.finished > 0 || ticks > cottage.finished + 1500);
        };
        if (!over && ticks < TICKS) return false;
        LOG.info("LAB_SMALL case={} empty={} whileHallIdled={} | deserted={} whileHallIdled={}", CASE, empty, emptySpare, deserted, desertedSpare);
        LOG.info("LAB_RESULT case={} ticks={} {} | {} | stopped={}/{} outside={} raid={}", CASE, ticks, hall.line(ticks), cottage.line(ticks),
                hall.stopped, cottage.stopped, outside, raided);
        for (var site : List.of(hall, cottage)) LOG.info("LAB_STATS {} {}", site.name, site.build.stats().line(site.build.corner()));
        if (REPORT) return true;
        check(cottage.finished > 0 || cottage.stopped > 0, "The small site was not finished: " + cottage.build.status() + " " + cottage.build.open(12));
        check(cottage.peak <= 8, "Crowded the small site with " + cottage.peak);
        if (CASE.startsWith("stop")) check(hall.stopped + cottage.stopped > 0, "Never stopped a site");
        if (cottage.stopped > 0) check(hall.build.verified() > otherAtStop + 100, "The hall did not go on");
        return true;
    }

    /** The first three stand by the cottage, everybody else in front of the hall. */
    private BlockPos place(int i) { return i < 3 ? COTTAGE.offset(2 * i, 0, 10) : HALL.offset(i - 1, 0, -5); }

    /** Did the small site stand empty while the large one had more hands than it could use? Once for every twenty ticks. */
    private void shares(MinecraftServer server) {
        int waits = hall.build.stats().spent(SiteStats.Use.WAIT);
        boolean spare = waits - hallWaits >= 20;
        hallWaits = waits;
        if (!cottage.build.active() || cottage.build.built() || cottage.finished > 0) return;
        if (cottage.crew.isEmpty()) {
            empty += 20;
            if (spare) emptySpare += 20;
        }
        if (team.stream().filter(a -> cottage.crew.contains(a.alias())).map(a -> player(server, a))
                .noneMatch(p -> p != null && p.blockPosition().closerThan(COTTAGE.offset(3, 0, 3), 20))) {
            deserted += 20;
            if (spare) desertedSpare += 20;
        }
    }

    /** What belongs to the player stays with the player. */
    private void owners() {
        if (tasks.job(ORDERED) != order) {
            // The walk may end by itself. Nobody may have taken it away for a building site.
            check(REPORT || !hall.crew.contains(ORDERED.alias()) && !cottage.crew.contains(ORDERED.alias()), "Took a resident with an order");
            if (hall.crew.contains(ORDERED.alias()) || cottage.crew.contains(ORDERED.alias())) outside++;
        }
        boolean drafted = hall.crew.contains(MANUAL.alias()) || cottage.crew.contains(MANUAL.alias());
        if (drafted) outside++;
        check(REPORT || !drafted, "Drafted a resident in manual mode");
    }

    /** An explicit stop lasts, and the other site goes on without it. */
    private void stop(Watch site, BlockPos corner, Watch other, int when) {
        if (site.stopped < 0) {
            if (ticks < when) return;
            site.stoppedAt = site.build.verified();
            otherAtStop = other.build.verified();
            manager.construction("stop", corner, site.build.fingerprint());
            site.stopped = ticks;
            return;
        }
        check(!site.build.active() && site.crew.isEmpty() && site.build.verified() == site.stoppedAt, "The stopped site went on");
        var row = manager.siteViews().stream().filter(s -> s.name().equals(site.build.title()) && s.x() == corner.getX()).findFirst().orElse(null);
        check(row != null && row.status().equals("stopped") && row.workers().isEmpty(), "Lost the stop " + manager.siteViews());
        check(other.build.active() || other.build.built(), "The stop took the other site along");
        if (ticks == site.stopped + 600) LOG.info("LAB_STOP {} stays at {} for 600 ticks, {} went from {} to {}", site.name, site.stoppedAt, other.name,
                otherAtStop, other.build.verified());
    }

    /** Two husks at each site and a blast hole beside each, once the work is well under way. */
    private void raid(MinecraftServer server, ServerLevel level) {
        if (!raided && ticks >= 400) {
            raided = true;
            raidAt = ticks;
            hallAtRaid = hall.build.verified();
            cottageAtRaid = cottage.build.verified();
            for (var at : List.of(HALL.offset(6, 0, -9), HALL.offset(18, 0, -9), COTTAGE.offset(-9, 0, 5), COTTAGE.offset(3, 0, 12)))
                EntityTypes.HUSK.spawn(level, at, EntitySpawnReason.COMMAND);
            for (var hole : List.of(HALL.offset(-4, -1, 5), COTTAGE.offset(10, -1, 3))) {
                Craters.lost(level, hole, level.getBlockState(hole), net.minecraft.world.phys.Vec3.atCenterOf(hole));
                level.setBlockAndUpdate(hole, Blocks.AIR.defaultBlockState());
            }
        }
        if (raided && ticks == raidAt + 600) LOG.info("LAB_RAID after=600 hall=+{} cottage=+{} craters={} hands={}/{}", hall.build.verified() - hallAtRaid,
                cottage.build.verified() - cottageAtRaid, Craters.view(level).size(), hall.crew.size(), cottage.crew.size());
    }

    // ---- The place before anybody plays ----

    private void stage(ServerLevel level) {
        var big = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < W; x++) for (int z = 0; z < D; z++) {
            big.put(new BlockPos(x, 0, z), "spruce_planks");
            boolean edge = x == 0 || z == 0 || x == W - 1 || z == D - 1, inner = z % 4 == 2 && x % 6 != 3 && x > 0 && x < W - 1;
            if ((edge || inner) && !(z == 0 && x == 12)) for (int y = 1; y <= 3; y++) big.put(new BlockPos(x, y, z), x % 5 == 0 ? "stone_bricks" : "spruce_planks");
        }
        var small = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < LAYERS.length; y++) {
            var rows = LAYERS[y].split(" ");
            for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) {
                String block = switch (rows[z].charAt(x)) {
                    case 'L' -> "spruce_log[axis=y]";
                    case 'S' -> "sandstone";
                    case 'P' -> "spruce_planks";
                    case 'C' -> "crafting_table";
                    default -> null;
                };
                if (block != null) small.put(new BlockPos(x, y, z), block);
            }
        }
        var folder = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints");
        try {
            SchematicProbe.write(folder.resolve("balance-hall.schem"), new SchematicProbe.Spec("balance-hall", W, 4, D, full(big)));
            SchematicProbe.write(folder.resolve("balance-cottage.schem"), new SchematicProbe.Spec("balance-cottage", 7, LAYERS.length, 7, full(small)));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        // The hall has its floor. The cottage lacks the strips at both ends of its roof.
        big.forEach((at, block) -> { if (at.getY() == 0) level.setBlock(HALL.offset(at), state(level, block), 2); });
        small.forEach((at, block) -> {
            if (at.getY() < LAYERS.length - 1 || at.getZ() > 1 && at.getZ() < 5) {
                staged.put(COTTAGE.offset(at), state(level, block));
                level.setBlock(COTTAGE.offset(at), state(level, block), 2);
            }
        });
    }

    private void kit(EntityPlayerMPFake p, Agent agent) {
        p.getInventory().clearContent();
        give(p, "bread", 24);
        give(p, "dirt", 32);
        give(p, "stone_pickaxe", 1);
        give(p, "stone_axe", 1);
        give(p, "stone_sword", 1);
        give(p, "spruce_planks", CASE.equals("short") ? 6 : 32);
        give(p, "stone_bricks", CASE.equals("short") ? 2 : 8);
        // The rest of the sandstone went home in the pack of somebody who helps at the other site now.
        if (ONE_PACK ? agent.equals(CARRIER) : team.indexOf(agent) < 3) give(p, "sandstone", ONE_PACK ? 12 : 4);
    }

    private static Map<BlockPos, String> full(Map<BlockPos, String> blocks) {
        var all = new HashMap<BlockPos, String>();
        blocks.forEach((at, block) -> all.put(at, "minecraft:" + block));
        return all;
    }

    private static BlockState state(ServerLevel level, String block) {
        try {
            return BlockStateParser.parseForBlock(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.BLOCK), "minecraft:" + block, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException wrong) {
            throw new AssertionError(wrong);
        }
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count));
    }

    private static int holds(net.minecraft.server.level.ServerPlayer p) {
        return p.getInventory().countItem(net.minecraft.world.item.Items.SANDSTONE);
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Crew balance: " + detail);
    }

    /** The running manager. Nothing in the shipped code hands it out. */
    private static final class SiteLabKit {
        static AgentManager manager() {
            try {
                var field = Olympus.class.getDeclaredField("manager");
                field.setAccessible(true);
                return (AgentManager) field.get(null);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
        }
    }
}
