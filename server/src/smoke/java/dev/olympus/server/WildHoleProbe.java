package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Phase 277. The small pits and pockets of a generated world, as they are. The fixture reads the true terrain around the
 * spawn, puts one worker into each place that leaves the feet fewer than twelve columns, and orders a walk of about twenty
 * blocks. Some places are named, from earlier runs in which somebody stood there for good, and may name the goal as well:
 * {@code x,y,z>x,y,z}.
 */
public final class WildHoleProbe {
    private static final int SETTLE = 40, CREW = 15, RADIUS = 6, SMALL = 12, LIMIT = Integer.getInteger("olympus.test.wildTicks", 4800);
    private static final int MOST = Integer.getInteger("olympus.test.wildHoles", 60);
    private static final String PLACES = System.getProperty("olympus.test.wildPlaces", "");
    private static final boolean TRACE = Boolean.getBoolean("olympus.test.holeTrace");
    private static final List<String> NAMES = List.of("Atlas", "Athena", "Apollo", "Hephaestus", "Hades", "Demeter", "Artemis",
            "Ares", "Hermes", "Poseidon", "Iris", "Daedalus", "Persephone", "Orion", "Hestia");
    private static final List<String> PACKS = List.of("empty", "dirt", "pick");

    /** How far a named place may be moved. */
    private static final int NEAR = 14;
    /** @param goal where the walk should lead, or null for open ground near by */
    private record Place(BlockPos feet, String kind, BlockPos goal) {}

    private static final class Run {
        final Place place;
        final String pack;
        final Agent agent;
        final EntityPlayerMPFake p;
        BlockPos goal;
        int out = -1, done = -1, failures, again = -1, broken, placed;
        float lowest = 20;
        boolean running, over;
        String detail = "";

        Run(Place place, String pack, Agent agent, EntityPlayerMPFake p) {
            this.place = place;
            this.pack = pack;
            this.agent = agent;
            this.p = p;
        }
    }

    private final List<Place> open = new ArrayList<>(), sunken = new ArrayList<>(), named = new ArrayList<>();
    private List<Place> places;
    private final List<Run> results = new ArrayList<>();
    private List<Run> runs = List.of();
    private Tasks tasks;
    private Roster roster;
    private int scanned, next, clock;
    private BlockPos spawn;

    public static int limit() { return 120_000; }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (spawn == null) {
            spawn = level.getRespawnData().pos();
            var probe = HoleProbe.table();
            tasks = probe.tasks();
            roster = probe.roster();
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.holeRate", 100));
            for (var alias : NAMES.subList(1, CREW)) command.accept("spawn " + alias);
            for (var text : PLACES.split(";")) if (!text.isBlank()) {
                var ends = text.split(">");
                boolean dug = ends[0].trim().startsWith("!");
                var asked = at(dug ? ends[0].trim().substring(1) : ends[0]);
                var feet = dug ? dig(level, asked) : hollow(level, asked);
                if (feet != null) named.add(new Place(feet, "named", ends.length > 1 ? at(ends[1]) : null));
                else LoggerFactory.getLogger("olympus-test").info("WILD_SKIPPED asked={} no floor within {} blocks in a fresh world", asked.toShortString(), NEAR);
            }
            return false;
        }
        int width = 2 * RADIUS + 1;
        if (scanned < width * width) {
            scan(level, spawn.getX() / 16 - RADIUS + scanned % width, spawn.getZ() / 16 - RADIUS + scanned / width);
            scanned++;
            return false;
        }
        if (NAMES.stream().anyMatch(a -> server.getPlayerList().getPlayerByName("AI." + a) == null)) return false;
        if (places == null) {
            places = new ArrayList<>(named);
            pick(open, MOST / 2);
            pick(sunken, MOST - Math.min(open.size(), MOST / 2));
            LoggerFactory.getLogger("olympus-test").info("WILD_HOLES surface={} caves={} taken={}", open.size(), sunken.size(), places.size());
        }
        if (runs.isEmpty()) {
            if (next >= places.size()) return finish();
            begin(server, level, command);
            return false;
        }
        clock++;
        if (clock < SETTLE) return false;
        if (clock == SETTLE) {
            for (var run : runs) order(level, run);
            return false;
        }
        for (var run : runs) if (!run.over) watch(level, run, clock - SETTLE);
        if (runs.stream().anyMatch(r -> !r.over)) return false;
        for (var run : runs) LoggerFactory.getLogger("olympus-test").info(String.format(java.util.Locale.ROOT,
                "WILD_HOLE at=%s kind=%s pack=%s out=%d done=%d failures=%d broken=%d placed=%d damage=%.1f end=%s goal=%s detail=\"%s\"",
                run.place.feet.toShortString(), run.place.kind, run.pack, run.out, run.done, run.failures, run.broken, run.placed, 20 - run.lowest,
                run.p.blockPosition().toShortString(), run.goal.toShortString(), run.detail));
        results.addAll(runs);
        runs = List.of();
        return false;
    }

    private static BlockPos at(String text) {
        int[] at = Arrays.stream(text.split(",")).mapToInt(s -> Integer.parseInt(s.trim())).toArray();
        return new BlockPos(at[0], at[1], at[2]);
    }

    /** Test setup: the pocket somebody had cut there, two cells long and two high, in the rock as the world made it. */
    private static BlockPos dig(ServerLevel level, BlockPos asked) {
        level.getChunk(asked);
        var rock = level.getBlockState(asked).getBlock();
        for (int dz = 0; dz <= 1; dz++) for (int dy = 0; dy <= 1; dy++)
            level.setBlock(asked.offset(0, dy, dz), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_ALL);
        LoggerFactory.getLogger("olympus-test").info("WILD_DUG at={} rock={} surface={}", asked.toShortString(), rock.getName().getString(),
                level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, asked.getX(), asked.getZ()));
        return asked;
    }

    /**
     * Some were dug by whoever was stuck there and are solid rock in a fresh world. Then the nearest hollow counts, or, with
     * none near by, the nearest floor. Null when there is neither: nobody can be put there.
     */
    private static BlockPos hollow(ServerLevel level, BlockPos asked) {
        level.getChunk(asked);
        if (PatchWatch.stands(level, asked)) return asked;
        BlockPos floor = null, best = null;
        for (var near : BlockPos.withinManhattan(asked, NEAR)) {
            if (!PatchWatch.stands(level, near) || !level.getFluidState(near).isEmpty()) continue;
            if (floor == null) floor = near.immutable();
            if (PatchWatch.reach(level, near, SMALL) < SMALL && !brink(level, near)) {
                best = near.immutable();
                break;
            }
        }
        var chosen = best != null ? best : floor;
        if (chosen == null) return null;
        LoggerFactory.getLogger("olympus-test").info("WILD_MOVED asked={} to={} hollow={}", asked.toShortString(), chosen.toShortString(), best != null);
        return chosen;
    }

    /** Evenly over everything found. */
    private void pick(List<Place> from, int most) {
        int count = Math.min(most, from.size());
        for (int i = 0; i < count; i++) places.add(from.get(i * from.size() / count));
    }

    private void scan(ServerLevel level, int cx, int cz) {
        level.getChunk(cx, cz);
        var seen = new HashSet<BlockPos>();
        for (int x = cx * 16; x < cx * 16 + 16; x++) for (int z = cz * 16; z < cz * 16 + 16; z++) {
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            for (int y = top; y > top - 45 && y > -50; y--) {
                var feet = new BlockPos(x, y, z);
                if (seen.contains(feet) || !PatchWatch.stands(level, feet) || !level.getFluidState(feet).isEmpty()) continue;
                // Edges of the scanned chunk need their neighbours. Those load here, as in any other test that reads ahead.
                int reach = PatchWatch.reach(level, feet, SMALL);
                if (reach >= SMALL || brink(level, feet)) continue;
                boolean near = false;
                for (var known : y == top ? open : sunken) near |= known.feet.closerThan(feet, 6);
                if (near) continue;
                seen.add(feet);
                (y == top ? open : sunken).add(new Place(feet, y == top ? "surface" : "cave", null));
            }
        }
    }

    /** A post, a crown or a ledge with a deep drop beside it is no hole. */
    private static boolean brink(ServerLevel level, BlockPos feet) {
        int walls = 0;
        for (var side : Direction.Plane.HORIZONTAL) for (int far = 1; far <= 3; far++)
            if (!level.getBlockState(feet.relative(side, far).above()).getCollisionShape(level, feet.relative(side, far).above()).isEmpty()) {
                walls++;
                break;
            }
        return walls < 3;
    }

    private void begin(MinecraftServer server, ServerLevel level, Consumer<String> command) {
        clock = 0;
        HoleWatch.clear();
        for (var entity : level.getEntities((Entity) null, new AABB(-400, -64, -400, 400, 320, 400), e -> e instanceof Enemy)) entity.discard();
        var fresh = new ArrayList<Run>();
        for (int i = 0; i < CREW; i++) {
            var agent = roster.find(NAMES.get(i)).orElseThrow();
            var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
            command.accept("mode " + agent.alias() + " manual");
            p.getInventory().clearContent();
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            p.getFoodData().setSaturation(5);
            p.setDeltaMovement(Vec3.ZERO);
            // The ground stays as a worker leaves it, so every place is used once and the packs take turns.
            if (next >= places.size()) continue;
            int index = next++;
            var place = places.get(index);
            String pack = PACKS.get(index % PACKS.size());
            if (pack.equals("dirt")) p.getInventory().add(new ItemStack(Items.DIRT, 16));
            if (pack.equals("pick")) p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
            level.getChunk(place.feet);
            p.snapTo(Vec3.atBottomCenterOf(place.feet), 0, 0);
            p.connection.resetPosition();
            var run = new Run(place, pack, agent, p);
            run.goal = place.goal != null ? place.goal : goal(level, place.feet);
            run.broken = -HoleProbe.mined(p);
            run.placed = -HoleProbe.used(p);
            fresh.add(run);
        }
        runs = fresh;
    }

    /** Open ground about twenty blocks away. */
    private static BlockPos goal(ServerLevel level, BlockPos from) {
        BlockPos best = from.offset(20, 0, 0);
        int least = Integer.MAX_VALUE;
        for (int i = 0; i < 16; i++) {
            double turn = Math.PI * i / 8;
            int x = from.getX() + (int) Math.round(20 * Math.cos(turn)), z = from.getZ() + (int) Math.round(20 * Math.sin(turn));
            level.getChunk(new BlockPos(x, 0, z));
            var feet = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
            int rise = Math.abs(feet.getY() - from.getY());
            if (rise >= least || !PatchWatch.stands(level, feet) || PatchWatch.reach(level, feet, 60) < 60) continue;
            least = rise;
            best = feet;
        }
        return best;
    }

    private void order(ServerLevel level, Run run) {
        run.running = true;
        try {
            tasks.start(run.agent, run.p, UUID.randomUUID(), new Walk(run.goal, 1.5), result -> {
                run.running = false;
                if (result.status().equals("succeeded")) run.done = Math.max(1, clock - SETTLE);
                else {
                    run.failures++;
                    run.detail = result.detail();
                    run.again = 40;
                }
            });
        } catch (IllegalStateException refused) {
            run.running = false;
            run.failures++;
            run.detail = refused.getMessage();
            run.again = 40;
        }
    }

    private void watch(ServerLevel level, Run run, int tick) {
        var p = run.p;
        run.lowest = Math.min(run.lowest, p.isAlive() ? p.getHealth() : 0);
        if (run.out < 0 && tick % 5 == 0 && p.onGround() && PatchWatch.reach(level, p.blockPosition(), 60) >= 60) run.out = tick;
        if (run.again >= 0 && run.again-- == 0 && !run.running && run.done < 0) order(level, run);
        if (TRACE && tick % 20 == 0) LoggerFactory.getLogger("olympus-test").info("WILD_TRACE {} t={} at={} job={}", run.place.feet.toShortString(), tick,
                String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", p.getX(), p.getY(), p.getZ()), tasks.report(run.agent));
        if (TRACE && (tick == 300 || tick % 1200 == 0)) chart(level, p.blockPosition());
        // Getting out is the question here. A long way home from a cave is another one, unless that very way is asked for.
        if (p.isAlive() && tick < LIMIT && (run.out < 0 || run.done < 0 && (run.place.goal != null || tick < run.out + 600))) return;
        run.over = true;
        run.broken += HoleProbe.mined(p);
        run.placed += HoleProbe.used(p);
        tasks.cancel(run.agent, p);
    }

    /** What is really there, for whoever reads the log: one line per row, north on top, a square per height. */
    private static void chart(ServerLevel level, BlockPos feet) {
        for (int dy = 3; dy >= -4; dy--) for (int dz = -7; dz <= 7; dz++) {
            var row = new StringBuilder();
            for (int dx = -7; dx <= 7; dx++) {
                var pos = feet.offset(dx, dy, dz);
                var state = level.getBlockState(pos);
                row.append(dx == 0 && dz == 0 ? '@' : !state.getFluidState().isEmpty() ? '~' : state.getCollisionShape(level, pos).isEmpty() ? '.'
                        : state.is(net.minecraft.tags.BlockTags.LEAVES) ? 'L' : state.is(net.minecraft.tags.BlockTags.LOGS) ? 'T' : '#');
            }
            LoggerFactory.getLogger("olympus-test").info("WILD_CHART {} dy={} {}", feet.toShortString(), dy, row);
        }
    }

    private boolean finish() {
        for (var kind : List.of("named", "surface", "cave", "")) {
            var group = results.stream().filter(r -> r.place.kind.startsWith(kind)).toList();
            var times = group.stream().filter(r -> r.out >= 0).mapToInt(r -> r.out).sorted().toArray();
            if (!group.isEmpty()) LoggerFactory.getLogger("olympus-test").info(String.format(java.util.Locale.ROOT,
                    "WILD_HOLES kind=%s places=%d out=%d done=%d medianOut=%d worstOut=%d broken=%d placed=%d damage=%.1f", kind.isEmpty() ? "all" : kind, group.size(),
                    times.length, group.stream().filter(r -> r.done >= 0).count(), times.length == 0 ? -1 : times[times.length / 2],
                    times.length == 0 ? -1 : times[times.length - 1], group.stream().mapToInt(r -> r.broken).sum(),
                    group.stream().mapToInt(r -> r.placed).sum(), group.stream().mapToDouble(r -> 20 - r.lowest).sum()));
        }
        return true;
    }
}
