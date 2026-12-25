package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Two unfinished houses whose work yards overlap, drifted snow all round, and crews that have to smelt and craft what is
 * still missing. Everything after the first tick of the crews is the shipped builder. {@code -PlabCase} picks one of
 * gap (the default): everybody starts between the two houses, where every cell is in a yard,
 * shared: the larger house has a furnace and a table of its own and nobody can make another,
 * far: more yards cover the ground right outside both sites, and the next free ground is a dozen blocks away,
 * closed: more yards cover all ground in sight, so there is no legal place at all, and there is other work to do.
 * drift: four workers just off the site in two layers of snow, a dug hole on one or both sides ({@code -PlabHoles}) and
 * the yard behind them, install the furnace in their pack, one for each heading. The ground of bot24 in the hostile twin sites.
 * table: on dry ground two workers stand off the middle of their cell with only corners free for a table, and a third is
 * interrupted with its table standing on the site of a crew that has three boards to go.
 * {@code -PlabSnow} is none, one or mixed (the default). {@code -PlabTicks} is the budget of one case and
 * {@code -PlabReport=true} prints the numbers without judging them.
 * A list such as {@code drift:2,gap:one,gap:one} plays up to six cases one after another, each on ground of its own and with
 * four residents of its own. What stands after the colon replaces {@code -PlabHoles} or {@code -PlabSnow}.
 */
public final class WorkshopProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 4000);
    private final List<Round> rounds = new ArrayList<>();
    private int round;

    public WorkshopProbe() {
        for (var spec : System.getProperty("olympus.test.labCase", "gap").split(",")) rounds.add(new Round(rounds.size(), spec.split(":")));
        check(rounds.size() <= 6, "Residents for six cases only");
    }

    @Override public int limit() { return rounds.size() * (BUDGET + 800); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var now = rounds.get(round);
        if (!now.tick(server, command)) return false;
        // An unfinished crew would go on working beside the next case.
        for (var agent : now.CREW) if (now.tasks.job(agent) != null) now.tasks.cancel(agent, Round.player(server, agent));
        return ++round == rounds.size();
    }

    private static final class Round {
        private final boolean SHARED, CLOSED, FAR, DRIFT, TABLE;
        private final String CASE, SNOW;
        private final int HOLES;
        private final BlockPos LODGE, COTTAGE;
        /** The furnace of the lodge, and its table beside it. */
        private static final BlockPos OVEN = new BlockPos(17, 0, 9);
        private static final List<Direction> HEADINGS = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
        /** Three for the lodge, one for the cottage. */
        private final List<Agent> CREW;
        private final List<BlockPos> STARTS;

        private Round(int number, String[] spec) {
            CASE = spec[0];
            check(List.of("gap", "shared", "far", "closed", "drift", "table").contains(CASE), "No such case: " + CASE);
            SHARED = CASE.equals("shared");
            CLOSED = CASE.equals("closed");
            FAR = CASE.equals("far");
            DRIFT = CASE.equals("drift");
            TABLE = CASE.equals("table");
            SNOW = !DRIFT && spec.length > 1 ? spec[1] : System.getProperty("olympus.test.labSnow", "mixed");
            HOLES = DRIFT && spec.length > 1 ? Integer.parseInt(spec[1]) : Integer.getInteger("olympus.test.labHoles", 2);
            LODGE = new BlockPos(200 + 260 * number, -51, 0);
            COTTAGE = LODGE.offset(23, 0, 17);
            CREW = Roster.SLOTS.subList(4 * number, 4 * number + 4).stream().map(slot -> new Agent(slot, slot)).toList();
            STARTS = List.of(LODGE.offset(20, 0, 15), LODGE.offset(22, 0, 15), LODGE.offset(24, 0, 15), LODGE.offset(26, 0, 15));
        }

        private record House(SchematicBuild build, List<Agent> crew, Map<String, Integer> bill) {}
        private final List<House> houses = new ArrayList<>();
        private final Map<UUID, Integer> again = new java.util.HashMap<>();
        private Tasks tasks;
        private int ticks, age, built = -1, failures, boards = -1;
        private final int[] tries = new int[4];
        private final boolean[] busy = new boolean[4];
        private final String[] kiln = new String[4];
        private BlockPos left;

        private boolean tick(MinecraftServer server, Consumer<String> command) {
            var level = server.overworld();
            // Joining takes as long as the machine needs.
            if (ticks > 0 && ticks < 60 && CREW.stream().anyMatch(a -> player(server, a) == null || !player(server, a).onGround())) return false;
            if (++ticks == 1) {
                LOG.info("LAB_CASE {} snow={} holes={} at={}", CASE, SNOW, HOLES, LODGE.toShortString());
                for (var agent : CREW) if (server.getPlayerList().getPlayer(agent.id()) == null) command.accept("spawn " + agent.alias());
                server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 80));
                tasks = StockProbe.tasks();
                return false;
            }
            if (ticks == 40) for (var agent : CREW) command.accept("mode " + agent.alias() + " manual");
            if (ticks < 60) return false;
            if (ticks == 60) {
                for (int i = 0; i < CREW.size(); i++) put(player(server, CREW.get(i)), LODGE.offset(4 + 4 * i, 0, -10));
                return false;
            }
            if (ticks == 90) {
                stage(level);
                for (int i = 0; i < CREW.size(); i++) kit(player(server, CREW.get(i)), i);
                for (int i = 0; i < CREW.size(); i++) put(player(server, CREW.get(i)), STARTS.get(i));
                if (DRIFT) for (int i = 0; i < CREW.size(); i++) {
                    patch(level, LODGE.offset(3 + 6 * i, 0, -5));
                    put(player(server, CREW.get(i)), LODGE.offset(3 + 6 * i, 0, -5), -0.2);
                }
                if (TABLE) {
                    for (int i = 0; i < 2; i++) corner(level, LODGE.offset(4 + 12 * i, 0, -16), i == 1);
                    for (int i = 0; i < 2; i++) put(player(server, CREW.get(i)), LODGE.offset(4 + 12 * i, 0, -16), 0.3, -0.3);
                    put(player(server, CREW.get(2)), COTTAGE.offset(13, 0, 3));
                }
            }
            if (ticks < 110) return false;
            if (houses.isEmpty()) {
                var recipes = SchematicRecipes.capture(server);
                open("lodge", lodge(), LODGE, CREW.subList(0, 3), recipes);
                open("cottage", cottage(), COTTAGE, CREW.subList(3, 4), recipes);
                if (CLOSED) {
                    // Beside and round both houses. A yard may not lie on the ground plan of another one.
                    for (var part : List.of(block(-60, -60, 100, -5), block(-60, 22, 18, 90),
                            block(18, 28, 100, 90), block(-60, -5, -5, 22), block(34, -5, 100, 28)))
                        tasks.claims().reserveYard(new YardHole(null, LODGE), part);
                }
                if (FAR) for (var part : List.of(block(0, 20, 18, 22), block(30, -4, 34, 8),
                        block(19, 30, 33, 31), block(36, 14, 37, 24)))
                    tasks.claims().reserveYard(new YardHole(null, LODGE), part);
                if (DRIFT) for (int i = 0; i < CREW.size(); i++) install(server, i);
                else if (TABLE) for (int i = 0; i < 3; i++) craft(server, i);
                else for (var house : houses) for (var agent : house.crew) start(server, house, agent);
                return false;
            }
            age++;
            if (DRIFT) {
                for (int i = 0; i < CREW.size(); i++) if (!busy[i] && kiln[i] == null && tries[i] < 40) install(server, i);
                if (age < 1000 && java.util.stream.IntStream.range(0, 4).anyMatch(i -> kiln[i] == null && tries[i] < 40)) return false;
                long placed = java.util.Arrays.stream(kiln).filter(java.util.Objects::nonNull).count();
                LOG.info("LAB_RESULT case=drift holes={} placed={}/4 tries={} kilns={}", HOLES, placed, java.util.Arrays.toString(tries), java.util.Arrays.toString(kiln));
                if (!REPORT) check(placed == 4, "A worker found no place for its furnace");
                return true;
            }
            if (TABLE) return table(server, level);
            for (var house : houses) for (var agent : house.crew) {
                var p = player(server, agent);
                check(p != null && p.isAlive(), "Lost " + agent.alias());
                p.getFoodData().setFoodLevel(20);
                if (again.getOrDefault(agent.id(), -1) == age) {
                    house.build.transfer(agent, agent);
                    start(server, house, agent);
                }
            }
            if (age % 200 == 0) for (var house : houses) LOG.info("LAB_PROGRESS age={} {} stats=\"{}\" crew={}", age, house.build.status(),
                    house.build.stats().line(house.build.origin), house.crew.stream().map(a -> a.alias() + " "
                            + player(server, a).blockPosition().subtract(LODGE).toShortString() + " " + tasks.state(a)).toList());
            if (boards < 0 && lodge().entrySet().stream().allMatch(b -> !b.getValue().equals("spruce_planks")
                    || level.getBlockState(LODGE.offset(b.getKey())).is(Blocks.SPRUCE_PLANKS))) boards = age;
            boolean done = houses.stream().allMatch(h -> h.build.built());
            if (done && built < 0) built = age;
            if (!done && age < BUDGET) return false;
            finish(server, level);
            return true;
        }

        private AABB block(int x0, int z0, int x1, int z1) {
            return new AABB(LODGE.getX() + x0, -55, z0, LODGE.getX() + x1, -40, z1);
        }

        /** One step toward a furnace, as the supply of a building crew asks for it again and again. */
        private void install(MinecraftServer server, int i) {
            var p = player(server, CREW.get(i));
            busy[i] = true;
            tries[i]++;
            tasks.start(CREW.get(i), p, UUID.randomUUID(), Workshop.furnace(tasks, p, HEADINGS.get(i), null), result -> {
                busy[i] = false;
                if (tries[i] <= 6 || tries[i] % 10 == 0) LOG.info("LAB_DRIFT agent={} heading={} try={} {} \"{}\" at={}", CREW.get(i).alias(), HEADINGS.get(i), tries[i],
                        result.status(), result.detail(), p.blockPosition().subtract(LODGE).toShortString());
                if (p.getInventory().countItem(net.minecraft.world.item.Items.FURNACE) == 0) kiln[i] = p.blockPosition().subtract(LODGE).toShortString();
            });
        }

        /** One ladder at a table of one's own. */
        private void craft(MinecraftServer server, int i) {
            var p = player(server, CREW.get(i));
            busy[i] = true;
            tries[i]++;
            tasks.start(CREW.get(i), p, UUID.randomUUID(), Workshop.craft(tasks, p, Direction.NORTH, "ladder", 1), result -> {
                busy[i] = false;
                if (tries[i] <= 4 || tries[i] % 10 == 0) LOG.info("LAB_TABLE agent={} try={} {} \"{}\" at={}", CREW.get(i).alias(), tries[i],
                        result.status(), result.detail(), p.position().subtract(Vec3.atLowerCornerOf(LODGE)));
                if (result.status().equals("succeeded")) kiln[i] = "tick " + age;
            });
        }

        private boolean table(MinecraftServer server, ServerLevel level) {
            for (int i = 0; i < 2; i++) if (!busy[i] && kiln[i] == null && tries[i] < 40) craft(server, i);
            var cottage = houses.get(1);
            if (left == null) {
                for (var side : Direction.values()) {
                    var pos = COTTAGE.offset(13, 0, 3).relative(side);
                    if (level.getBlockState(pos).is(Blocks.CRAFTING_TABLE)) left = pos;
                }
                if (left == null) {
                    check(age < 200, "The third worker set up no table");
                    return false;
                }
                tasks.cancel(CREW.get(2), player(server, CREW.get(2)));
                start(server, cottage, cottage.crew.getFirst());
            }
            if (cottage.build.built() && built < 0) built = age;
            boolean tried = java.util.stream.IntStream.range(0, 2).allMatch(i -> kiln[i] != null || tries[i] >= 40);
            if (age < BUDGET && !(built >= 0 && tried)) return false;
            boolean stands = level.getBlockState(left).is(Blocks.CRAFTING_TABLE);
            LOG.info("LAB_RESULT case=table crafted={} tries={} built={} left={} stands={}", java.util.Arrays.toString(java.util.Arrays.copyOf(kiln, 2)),
                    java.util.Arrays.toString(java.util.Arrays.copyOf(tries, 2)), built, left.subtract(COTTAGE).toShortString(), stands);
            if (!REPORT) check(kiln[0] != null && kiln[1] != null && built >= 0 && !stands, "A table was refused or left standing");
            return true;
        }

        private void finish(MinecraftServer server, ServerLevel level) {
            int kilns = 0, tables = 0, inYard = 0;
            for (var pos : BlockPos.betweenClosed(LODGE.offset(-40, -4, -40), LODGE.offset(70, 6, 60))) {
                var state = level.getBlockState(pos);
                boolean kiln = state.is(Blocks.FURNACE), table = state.is(Blocks.CRAFTING_TABLE);
                if (!kiln && !table) continue;
                if (kiln) kilns++; else tables++;
                boolean planned = SHARED && (pos.equals(LODGE.offset(OVEN)) || pos.equals(LODGE.offset(OVEN).east()));
                if (!planned && tasks.claims().inYard(pos)) inYard++;
                LOG.info("LAB_STATION {} at={} planned={} yard={}", kiln ? "furnace" : "table", pos.subtract(LODGE).toShortString(), planned,
                        tasks.claims().inYard(pos));
            }
            for (var house : houses) LOG.info("LAB_HOUSE {} open={} {}", house.build.status(), house.build.open(12), house.build.stats().line(house.build.origin));
            LOG.info(String.format(Locale.ROOT, "LAB_RESULT case=%s snow=%s built=%s age=%d lodge=%d/%d cottage=%d/%d failures=%d stations=%d/%d yard=%d boards=%d",
                    CASE, SNOW, built >= 0, built < 0 ? age : built, houses.get(0).build.verified(), houses.get(0).build.total(),
                    houses.get(1).build.verified(), houses.get(1).build.total(), failures, kilns, tables, inYard, boards));
            if (REPORT) return;
            if (CLOSED) check(boards >= 0 && kilns + tables == 0, "Expected all other work done and no station: boards=" + boards);
            else check(built >= 0, "Not finished in " + BUDGET + " ticks: " + houses.stream().map(h -> h.build.open(12)).toList());
        }

        private void open(String name, Map<BlockPos, String> blocks, BlockPos origin, List<Agent> crew, List<SchematicMaterials.Recipe> recipes) {
            var plan = plan(name, blocks, recipes);
            var build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("workshop-" + name + LODGE.getX() + ".json")), recipes, null);
            tasks.claims().reserveYard(build, build.area());
            houses.add(new House(build, crew, plan.bill));
        }

        private void start(MinecraftServer server, House house, Agent agent) {
            tasks.start(agent, player(server, agent), UUID.randomUUID(), house.build.member(agent), result -> {
                house.build.finished(result);
                if (result.status().equals("succeeded") || house.build.built() || !house.build.active()) return;
                failures++;
                again.put(agent.id(), age + 60);
            });
        }

        /** Raw inputs only. One worker of the lodge has the fuel for all, and nobody starts with a station. */
        private void kit(EntityPlayerMPFake p, int i) {
            p.getInventory().clearContent();
            if (DRIFT) {
                for (var id : List.of("furnace", "iron_sword")) give(p, id, 1);
                give(p, "sand", 20);
                give(p, "stick", 8);
                give(p, "snowball", 14);
            } else if (TABLE) {
                if (i < 3) give(p, "crafting_table", 1);
                give(p, "stick", 8);
            } else give(p, "stone_pickaxe", 1);
            give(p, "dirt", 16);
            give(p, "coal", 6);
            if (SHARED) {
                // Enough to smelt, too little stone for a furnace of one's own beside it.
                give(p, "cobblestone", i < 2 ? 4 : 0);
                give(p, "sand", 4);
            } else {
                give(p, "cobblestone", 16);
                give(p, "sand", 6);
                give(p, "oak_planks", 8);
            }
            give(p, "spruce_planks", CLOSED ? 32 : 8);
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
        }

        /** Both houses stand but for the listed cells, on ground under one layer of snow, two in every fifth cell. */
        private void stage(ServerLevel level) {
            if (!SNOW.equals("none") && !TABLE) for (int x = -30; x <= 60; x++) for (int z = -30; z <= 55; z++)
                level.setBlock(LODGE.offset(x, 0, z), Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS,
                        SNOW.equals("mixed") && Math.floorMod(x * 7 + z * 3, 5) == 0 ? 2 : 1), 2);
            for (var house : List.of(Map.entry(LODGE, lodge()), Map.entry(COTTAGE, cottage()))) for (var b : house.getValue().entrySet())
                if (missing(house.getKey(), b.getKey(), b.getValue())) {
                    if (b.getKey().getY() == 0) level.setBlock(house.getKey().offset(b.getKey()), Blocks.AIR.defaultBlockState(), 2);
                } else level.setBlock(house.getKey().offset(b.getKey()),
                        BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(b.getValue())).defaultBlockState(), 2);
        }

        /** Two layers under the worker and north of it, one on the corners, the crew's own dirt holes at its sides. */
        private void patch(ServerLevel level, BlockPos at) {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) level.setBlock(at.offset(x, 0, z), z == 1 || x != 0 && z == 0
                    ? Blocks.AIR.defaultBlockState() : Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, x == 0 ? 2 : 1), 2);
            level.setBlock(at.offset(-1, -1, 0), Blocks.AIR.defaultBlockState(), 2);
            if (HOLES > 1) level.setBlock(at.offset(1, -1, 0), Blocks.AIR.defaultBlockState(), 2);
        }

        /** Pits at the four sides. The corners are level ground, all of them free or only the north eastern one. */
        private void corner(ServerLevel level, BlockPos at, boolean one) {
            for (var side : Direction.Plane.HORIZONTAL) {
                level.setBlock(at.relative(side).below(), Blocks.AIR.defaultBlockState(), 2);
                if (one) for (int y = 0; y < 3; y++) {
                    level.setBlock(at.relative(side, 2).above(y), Blocks.SPRUCE_PLANKS.defaultBlockState(), 2);
                    if (side != Direction.NORTH) level.setBlock(at.relative(side).relative(side.getClockWise()).above(y), Blocks.SPRUCE_PLANKS.defaultBlockState(), 2);
                }
            }
        }

        /** What the crews still have to do: all glass and stone bricks, and some boards on top of the wall, or at hand where nothing else can be done. */
        private boolean missing(BlockPos origin, BlockPos at, String id) {
            if (TABLE) return origin.equals(COTTAGE) && at.getZ() == 0 && at.getY() == 3 && at.getX() < 3;
            return id.equals("glass") || id.equals("stone_bricks") || origin.equals(LODGE) && at.getZ() == 13
                    && (CLOSED ? at.getY() == 1 && at.getX() % 2 == 1 : at.getY() == 3 && at.getX() < 17);
        }

        /** Only one wall of each house and the opposite corner, so that a crew knows its site after one look. The yard is that of a whole house. */
        private Map<BlockPos, String> lodge() {
            var b = new LinkedHashMap<BlockPos, String>();
            b.put(new BlockPos(0, 0, 0), "spruce_planks");
            for (int x = 14; x < 26; x++) for (int y = 0; y <= 3; y++) b.put(new BlockPos(x, y, 13), "spruce_planks");
            for (int x : new int[]{15, 17, 19, 21, 23}) b.put(new BlockPos(x, 2, 13), "glass");
            for (int x : new int[]{16, 18, 20, 22}) b.put(new BlockPos(x, 1, 13), "stone_bricks");
            if (SHARED) {
                b.put(OVEN, "furnace");
                b.put(OVEN.east(), "crafting_table");
            }
            return b;
        }

        private Map<BlockPos, String> cottage() {
            var b = new LinkedHashMap<BlockPos, String>();
            for (int x = 0; x < 7; x++) for (int y = 0; y <= 3; y++) b.put(new BlockPos(x, y, 0), "spruce_planks");
            for (int x : new int[]{1, 5}) b.put(new BlockPos(x, 2, 0), "glass");
            b.put(new BlockPos(6, 0, 6), "spruce_planks");
            return b;
        }

        private static SchematicPlan plan(String name, Map<BlockPos, String> blocks, List<SchematicMaterials.Recipe> recipes) {
            int w = 1 + blocks.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow();
            int h = 1 + blocks.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow();
            int l = 1 + blocks.keySet().stream().mapToInt(BlockPos::getZ).max().orElseThrow();
            var palette = new ArrayList<>(List.of("minecraft:air"));
            var cells = new short[w * h * l];
            blocks.forEach((at, id) -> {
                String state = "minecraft:" + id;
                if (!palette.contains(state)) palette.add(state);
                cells[(at.getY() * l + at.getZ()) * w + at.getX()] = (short) palette.indexOf(state);
            });
            var model = new SchematicFile.Model("schem", w, h, l, List.copyOf(palette), cells, blocks.size(),
                    0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
            return SchematicPlan.analyze("workshop-" + name, model, recipes, Map.of());
        }

        private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
            return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
        }

        private static void put(EntityPlayerMPFake p, BlockPos feet) { put(p, feet, 0); }

        private static void put(EntityPlayerMPFake p, BlockPos feet, double north) { put(p, feet, 0, north); }

        private static void put(EntityPlayerMPFake p, BlockPos feet, double east, double north) {
            p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
            p.snapTo(Vec3.atBottomCenterOf(feet).add(east, 0.2, north));
            p.setDeltaMovement(Vec3.ZERO);
            p.connection.resetPosition();
        }

        private static void give(EntityPlayerMPFake p, String id, int count) {
            var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
            if (count > 0) check(p.getInventory().add(new ItemStack(item, count)), "Cannot carry " + id);
        }

    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
