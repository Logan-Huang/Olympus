package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * What a crew spends on scaffolds and temporary faces for the last blocks of a building, and what it leaves behind.
 * {@code -PlabCase=window,corner,cottage,lodge -PlabRuns=3 -PlabCrew=2}. Several small sites stand side by side, each with
 * its own crew. Only the start is staged: standing walls and full packs. One LAB_RESULT line for each run.
 * {@code drift} is the tail case of {@link TwinSitesProbe}: snow on ground and roof, empty packs but for the sandstone, and the
 * number of the run is the seed of the snow. In {@code edge} one worker starts outside the yard, resting on the edge of a drift.
 * {@code stands} and {@code tall} are finished houses whose order goes on after a restart: a flat roof whose middle shows only from
 * inside, and one two floors up that shows from nowhere below. The packs hold no block of the house, so whoever takes an unseen
 * part of it for a missing one goes off for it.
 * {@code kit} is the mixed house of the resume test with its floor and first course laid: three builders have exactly the blocks
 * that it still needs, each some of every kind, and no tree stands anywhere. The run is the seed of who has what. LAB_KIT names
 * what was made on the way and how far anybody went, and both should be nothing. {@code half} is the same house with the first half
 * of its double slab laid before the restart, so that only one piece of it is still due.
 * {@code bare} is the cottage from nothing, and in {@code trunk} a tree has grown exactly where its first post belongs. No crew goes
 * round a house there before it begins, as it does in {@code stands}.
 * {@code mass} has {@code -PlabFloors=9} solid layers of boards on four courses of brick that stand already. Whoever lays the edge of such a layer first
 * shuts in what is behind it. With {@code -PlabTrace=true} it draws every layer each 400 ticks.
 * {@code -PlabReport=true} only fails when a house is not finished in time, to measure code that leaves something behind.
 */
public final class ScaffoldProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int GROUND = -51;
    private static final String CASES = System.getProperty("olympus.test.labCase", "window,corner,cottage");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport"), TRACE = Boolean.getBoolean("olympus.test.labTrace");
    private static final int RUNS = Integer.getInteger("olympus.test.labRuns", 1), FLOORS = Integer.getInteger("olympus.test.labFloors", 9), HANDS = Integer.getInteger("olympus.test.labHands", 12);

    /** @param standing whether a planned block stands already when the crew arrives */
    private record Scene(Map<BlockPos, String> plan, Predicate<BlockPos> standing, int crew, int budget, int spare) {}

    private final ArrayDeque<Site> waiting = new ArrayDeque<>();
    private final List<Site> running = new ArrayList<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final List<String> failures = new ArrayList<>(), unasked = new ArrayList<>(), lines = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private Tasks tasks;
    private MinecraftServer server;
    private int ticks, plots;
    private boolean ready;

    @Override public int limit() { return 2000 + RUNS * 20_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        this.server = server;
        if (++ticks == 1) {
            for (int i = 0; i < HANDS; i++) {
                var name = Roster.SLOTS.get(i);
                if (server.getPlayerList().getPlayer(new Agent(name, name).id()) == null) command.accept("spawn " + name);
                free.add(new Agent(name, name));
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("scaffold-probe.json"));
            var plans = new HashMap<String, SchematicPlan>();
            for (int i = 1; i <= RUNS; i++) for (var name : CASES.split(",")) {
                var scene = scene(name);
                waiting.add(new Site(name, i, scene, plans.computeIfAbsent(name, key -> analyze(key, scene.plan))));
            }
            return false;
        }
        if (!ready) {
            // Joining takes a while. Nobody starts before everybody is there.
            if (free.stream().anyMatch(agent -> player(agent) == null)) return false;
            ready = true;
            for (var agent : free) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
        }
        while (!waiting.isEmpty() && waiting.peek().scene.crew <= free.size()) {
            var site = waiting.remove();
            for (int i = 0; i < site.scene.crew; i++) site.crew.add(free.remove());
            site.origin = new BlockPos(100 + 64 * plots++, GROUND, 0);
            running.add(site);
        }
        for (var it = running.iterator(); it.hasNext(); ) {
            var site = it.next();
            if (!site.tick(server.overworld())) continue;
            free.addAll(site.crew);
            it.remove();
        }
        if (!running.isEmpty() || !waiting.isEmpty()) return false;
        lines.stream().sorted().forEach(LOG::info);
        LOG.info("LAB_DONE runs={} failures={}", lines.size(), failures);
        check(lines.stream().noneMatch(line -> line.contains("built=false")), "A house was not finished in time: " + failures);
        check(unasked.isEmpty(), "A crew went round a new plot first, or did not look at a house that stood: " + unasked);
        check(REPORT || failures.isEmpty(), "Scaffold scene: " + failures);
        return true;
    }

    /** One climb: the column, how high it got, and what its worker placed from the first temporary block until it was gone. */
    private static final class Climb {
        final int x, z;
        int raised, placed, before;
        Climb(BlockPos foot, int items) { x = foot.getX(); z = foot.getZ(); before = items; }
        boolean over(BlockPos pos) { return pos.getX() == x && pos.getZ() == z; }
    }

    private final class Site {
        final String name;
        final int run;
        final Scene scene;
        final SchematicPlan plan;
        final List<Agent> crew = new ArrayList<>();
        final Set<BlockPos> scaffold = new HashSet<>(), once = new HashSet<>(), built = new HashSet<>();
        final Map<BlockPos, Integer> temporary = new HashMap<>();
        final Map<Agent, BlockPos> under = new HashMap<>();
        final Map<Agent, Integer> hurt = new HashMap<>();
        final Map<Agent, Climb> climbs = new HashMap<>();
        final Map<String, Integer> made = new java.util.TreeMap<>();
        int farthest;
        final Map<BlockPos, Integer> columns = new HashMap<>();
        int climbed, idle, fromAbove, emptyBlocks;
        BlockPos origin;
        SchematicBuild build;
        int age = -50, again, pulled, mined, oldest, standingTicks;
        /** Pillar blocks that dropped off the crew's list while they still stood, and for how many ticks in all. */
        final Set<BlockPos> strays = new HashSet<>();
        int unlisted, strayTicks;

        Site(String name, int run, Scene scene, SchematicPlan plan) {
            this.name = name;
            this.run = run;
            this.scene = scene;
            this.plan = plan;
        }

        /** True when this site is over. */
        boolean tick(ServerLevel level) {
            if (++age == -49) stage(level);
            if ((snowy() || name.equals("white")) && age == -30) snow(level);
            if (age == -20) equip();
            if (age == 0) begin();
            if (age <= 0) return false;
            watch(level);
            if (!build.built() && age < scene.budget) return false;
            finish(level, build.built());
            return true;
        }

        private void stage(ServerLevel level) {
            var random = new java.util.Random(run * 13L + 1);
            for (int i = 0; i < crew.size(); i++) put(player(crew.get(i)), !name.equals("drift") ? origin.offset(2 * i, 0, -5)
                    : origin.subtract(TwinPlans.COTTAGE_AT).offset(-7 + i * 3 + random.nextInt(2), 0, 19 + random.nextInt(2)));
            for (var e : scene.plan.entrySet()) if (scene.standing.test(e.getKey()))
                level.setBlock(origin.offset(e.getKey()), state(e.getValue()), 2);
            if (name.equals("half")) for (var e : scene.plan.entrySet()) if (begun(e.getValue()))
                level.setBlock(origin.offset(e.getKey()), state(e.getValue().replace("type=double", "type=bottom")), 2);
        }

        private boolean snowy() { return name.equals("drift") || name.equals("edge"); }

        /** The same drifts as {@link TwinStage#snow} lays round its cottage. */
        private void snow(ServerLevel level) {
            var random = new java.util.Random(run * 17L + 3);
            var corner = origin.subtract(TwinPlans.COTTAGE_AT);
            for (int x = -10; x <= 40; x++) for (int z = -10; z <= 34; z++) {
                double chance = random.nextDouble();
                if (chance > 0.6) continue;
                var at = corner.offset(x, 14, z);
                while (at.getY() > GROUND - 1 && level.getBlockState(at).isAir()) at = at.below();
                level.setBlock(at.above(), drift(chance < 0.2 ? 2 : 1), 2);
            }
            if (!name.equals("edge")) return;
            // The body reaches a hand over the drift beside its own cell: on odd runs one block outside the ground the crew
            // plans over, on even runs in front of the house.
            var spot = run % 2 == 1 ? origin.offset(-7, 0, 1) : origin.offset(4, 0, -2);
            level.setBlock(spot, drift(1), 2);
            level.setBlock(spot.east(), drift(2), 2);
            level.setBlock(spot.south(), drift(2), 2);
            var p = player(crew.getFirst());
            p.snapTo(Vec3.atBottomCenterOf(spot).add(0.3, 0.125, 0.3));
            p.setDeltaMovement(Vec3.ZERO);
            p.connection.resetPosition();
        }

        private static BlockState drift(int layers) {
            return net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, layers);
        }

        /** Everybody carries a fair share of the missing blocks and a little more, tools and earth. */
        private void equip() {
            var bill = new LinkedHashMap<String, Integer>();
            for (var e : scene.plan.entrySet()) if (!scene.standing.test(e.getKey()))
                bill.merge(e.getValue().replaceAll("^minecraft:|\\[.*", ""), 1, Integer::sum);
            if (name.equals("kit") || name.equals("half")) {
                exact();
                return;
            }
            for (var agent : crew) {
                var p = player(agent);
                p.getInventory().clearContent();
                if (snowy()) {
                    for (var id : List.of("iron_sword", "iron_pickaxe", "stone_axe", "stone_shovel")) give(p, id, 1);
                    give(p, "sandstone", 12 / crew.size());
                    give(p, "bread", 24);
                } else for (var id : List.of("diamond_pickaxe", "diamond_axe", "diamond_shovel")) give(p, id, 1);
                if (!snowy()) {
                    bill.forEach((id, n) -> give(p, id, Math.min(192, Math.ceilDiv(n * 3, 2 * crew.size()) + 2)));
                    give(p, "dirt", scene.spare);
                    give(p, "bread", 16);
                }
                p.setHealth(p.getMaxHealth());
                p.getFoodData().setFoodLevel(20);
                hurt.put(agent, p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN));
            }
        }

        private static boolean begun(String block) { return block.contains("_slab[type=double"); }

        /** The open part of the bill to the piece, shared out by chance, and earth to climb on. */
        private void exact() {
            var random = new java.util.Random(run * 31L + 7);
            for (var agent : crew) {
                var p = player(agent);
                p.getInventory().clearContent();
                give(p, "bread", 24);
                give(p, "dirt", scene.spare);
                p.setHealth(p.getMaxHealth());
                p.getFoodData().setFoodLevel(20);
                hurt.put(agent, p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN));
            }
            for (var target : plan.targets) if (!scene.standing.test(new BlockPos(target.x(), target.y(), target.z())))
                for (int i = name.equals("half") && begun(scene.plan.get(new BlockPos(target.x(), target.y(), target.z()))) ? 1 : 0; i < target.units(); i++) give(player(crew.get(random.nextInt(crew.size()))), target.item(), 1);
            crafted(-1);
        }

        private void crafted(int sign) {
            for (var id : List.of("oak_planks", "spruce_planks", "crafting_table", "stick", "oak_slab", "spruce_slab", "ladder", "oak_trapdoor", "oak_door", "chest", "oak_fence"))
                for (var agent : crew) made.merge(id, sign * player(agent).getStats().getValue(Stats.ITEM_CRAFTED,
                        BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id))), Integer::sum);
        }

        private void begin() {
            build = new SchematicBuild(plan, origin, crew, tasks, archive, recipes, null);
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, player(agent), UUID.randomUUID(), build.member(agent), build::finished);
        }

        private void watch(ServerLevel level) {
            for (var agent : crew) climb(agent, player(agent));
            for (var pos : build.pillars()) if (scaffold.add(pos.immutable()) && !once.add(pos.immutable())) {
                again++;
                if (TRACE) LOG.info("LAB_AGAIN case={}#{} at={} age={}", name, run, offset(pos), age);
            }
            // A block that stands but is on no list stays for ever when the server stops now.
            for (var pos : scaffold) if (!build.laid(pos) && !level.getBlockState(pos).isAir()
                    && !scene.plan.containsKey(pos.subtract(origin)) && strays.add(pos)) unlisted++;
            strays.removeIf(pos -> build.laid(pos) || level.getBlockState(pos).isAir());
            strayTicks += strays.size();
            scaffold.retainAll(build.pillars());
            for (var agent : crew) {
                var p = player(agent);
                check(p != null && p.isAlive(), "Lost " + agent);
                farthest = Math.max(farthest, (int) Math.sqrt(p.blockPosition().distSqr(origin)));
                var before = under.get(agent);
                if (before != null && level.getBlockState(before).isAir() && p.getBlockX() == before.getX() && p.getBlockZ() == before.getZ()
                        && !tasks.state(agent).contains("taking down the pillar at " + before.toShortString())) {
                    pulled++;
                    LOG.info("LAB_PULLED case={}#{} agent={} at={} state=\"{}\"", name, run, agent.alias(), offset(before), tasks.state(agent));
                }
                // Over the edge of a block the cell underneath can be air already.
                boolean carried = p.onGround() && !level.getBlockState(p.blockPosition().below()).isAir();
                under.put(agent, carried ? p.blockPosition().below() : null);
            }
            if (age % 10 != 0) return;
            if (TRACE && age % 400 == 0 && name.equals("mass")) draw(level);
            for (var e : scene.plan.entrySet()) {
                var pos = origin.offset(e.getKey());
                if (level.getBlockState(pos).getBlock() == state(e.getValue()).getBlock()) built.add(pos);
                else if (built.remove(pos)) {
                    mined++;
                    LOG.info("LAB_MINED case={}#{} at={} now={}", name, run, offset(pos), level.getBlockState(pos));
                }
            }
            var now = strangers(level);
            temporary.keySet().retainAll(now);
            for (var pos : now) oldest = Math.max(oldest, temporary.merge(pos, 10, Integer::sum));
            standingTicks += 10 * now.size();
            if (TRACE && age % 200 == 0) LOG.info("LAB_STEP case={}#{} age={} {} temporary={} open={} crew={}", name, run, age, build.status(),
                    now.stream().map(p -> offset(p) + "=" + level.getBlockState(p).getBlock().getDescriptionId().replaceAll(".*\\.", "")).toList(),
                    build.open(8), build.actions() + " packs=" + crew.stream().map(a -> a.alias() + pack(player(a))).toList());
        }

        /** Each layer that has begun and is not done, a row for each z. Capitals are builders, by their first letter. */
        private void draw(ServerLevel level) {
            for (int y = 4; y < plan.height(); y++) {
                var rows = new StringBuilder();
                int stands = 0;
                for (int z = -2; z < plan.length() + 2; z++) {
                    rows.append(z == -2 ? "" : "/");
                    for (int x = -2; x < plan.width() + 2; x++) {
                        var pos = origin.offset(x, y, z);
                        boolean solid = !level.getBlockState(pos).isAir(), inside = scene.plan.containsKey(new BlockPos(x, y, z));
                        if (solid && inside) stands++;
                        char mark = !solid ? inside ? '.' : ' ' : inside ? '#' : '+';
                        for (var agent : crew) if (player(agent).blockPosition().equals(pos)) mark = agent.alias().charAt(0);
                        rows.append(mark);
                    }
                }
                if (stands > 0 && stands < plan.width() * plan.length()) LOG.info("LAB_MAP case={}#{} age={} y={} stands={} {}", name, run, age, y, stands, rows);
            }
        }

        /** Reads only the pack of the worker and the list of temporary blocks, so it counts alike whatever the crew's rules are. */
        private void climb(Agent agent, EntityPlayerMPFake p) {
            int items = 0;
            for (int i = 0; i < 36; i++) {
                var stack = p.getInventory().getItem(i);
                if (stack.getItem() instanceof net.minecraft.world.item.BlockItem && !stack.is(net.minecraft.world.item.Items.DIRT)
                        && !stack.is(net.minecraft.world.item.Items.COBBLESTONE)) items += stack.getCount();
            }
            var under = p.blockPosition().below();
            var now = climbs.get(agent);
            if (now != null) {
                if (items < now.before) now.placed += now.before - items;
                now.before = items;
                int height = (int) build.pillars().stream().filter(now::over).count();
                now.raised = Math.max(now.raised, height);
                if (height > 0 || now.over(p.blockPosition()) && !p.onGround()) return;
                close(agent, now);
            }
            if (p.onGround() && build.pillars().contains(under)
                    && climbs.values().stream().noneMatch(other -> other.over(under))) climbs.put(agent, new Climb(under, items));
        }

        private void close(Agent agent, Climb climb) {
            climbs.remove(agent);
            climbed++;
            fromAbove += climb.placed;
            if (climb.placed == 0) {
                idle++;
                emptyBlocks += climb.raised;
            }
            columns.merge(new BlockPos(climb.x, 0, climb.z), 1, Integer::sum);
            if (TRACE) LOG.info("LAB_CLIMB case={}#{} agent={} at={},{} raised={} placed={} age={}", name, run, agent.alias(),
                    climb.x - origin.getX(), climb.z - origin.getZ(), climb.raised, climb.placed, age);
        }

        private static String id(net.minecraft.world.item.Item item) { return BuiltInRegistries.ITEM.getKey(item).getPath(); }

        private static Map<String, Integer> pack(EntityPlayerMPFake p) {
            var out = new java.util.TreeMap<String, Integer>();
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                var stack = p.getInventory().getItem(i);
                if (!stack.isEmpty()) out.merge(id(stack.getItem()), stack.getCount(), Integer::sum);
            }
            return out;
        }

        /** Blocks above the ground in and around the house that its plan does not ask for in that cell. */
        private Set<BlockPos> strangers(ServerLevel level) {
            var out = new HashSet<BlockPos>();
            for (var at : BlockPos.betweenClosed(-6, 0, -6, plan.width() + 5, plan.height() + 3, plan.length() + 5)) {
                var state = level.getBlockState(origin.offset(at));
                if (state.isAir() || state.is(net.minecraft.world.level.block.Blocks.SNOW)) continue;
                var want = scene.plan.get(at);
                if (want == null || state(want).getBlock() != state.getBlock()) out.add(origin.offset(at));
            }
            return out;
        }

        private void finish(ServerLevel level, boolean built) {
            var stats = build.stats();
            var left = strangers(level);
            float damage = 0;
            for (var agent : crew) damage += (player(agent).getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) - hurt.get(agent)) / 10f;
            int missing = (int) scene.plan.entrySet().stream()
                    .filter(e -> level.getBlockState(origin.offset(e.getKey())).getBlock() != state(e.getValue()).getBlock()).count();
            for (var agent : List.copyOf(climbs.keySet())) close(agent, climbs.get(agent));
            LOG.info("LAB_CLIMBS case={} run={} climbs={} empty={} emptyBlocks={} placedFromPillars={} perClimb={} columns={} repeated={} most={}", name, run,
                    climbed, idle, emptyBlocks, fromAbove, String.format(Locale.ROOT, "%.2f", fromAbove / (double) Math.max(1, climbed)), columns.size(),
                    climbed - columns.size(), columns.values().stream().mapToInt(i -> i).max().orElse(0));
            String line = String.format(Locale.ROOT, "LAB_RESULT case=%s run=%d crew=%d built=%s ticks=%d placed=%d/%d missing=%d scaffold=%d/%d "
                            + "again=%d faces=%d left=%d oldest=%d standing=%.1f longestGap=%d deferred=%d pulled=%d mined=%d hurt=%.1f",
                    name, run, crew.size(), built, age, build.verified(), build.total(), missing, stats.scaffoldUp(), stats.scaffoldDown(), again,
                    stats.faces(), left.size(), oldest, standingTicks / (double) age, stats.longestGap(), stats.deferrals(), pulled, mined, damage);
            lines.add(line);
            LOG.info("LAB_STATS case={} run={} {}", name, run, stats.line(origin));
            if (name.equals("kit") || name.equals("half")) {
                crafted(1);
                made.values().removeIf(count -> count == 0);
                lines.add("LAB_KIT case=" + name + " run=" + run + " made=" + made + " farthest=" + farthest);
            }
            lines.add("LAB_LISTS case=" + name + " run=" + run + " unlisted=" + unlisted + " ticks=" + strayTicks);
            if (!built) LOG.info("LAB_OPEN case={} run={} {} temporary={} crew={} packs={}", name, run, build.open(24),
                    left.stream().map(p -> offset(p) + "=" + id(level.getBlockState(p).getBlock().asItem())).toList(), build.actions(),
                    crew.stream().map(a -> a.alias() + pack(player(a))).toList());
            if (!built || missing > 0 || !left.isEmpty() || pulled > 0 || mined > 0) failures.add(name + "#" + run);
            if (build.surveyed() != plan.targets.stream().anyMatch(t -> scene.standing.test(new BlockPos(t.x(), t.y(), t.z())) && !t.item().endsWith("_log"))) unasked.add(name + "#" + run);
            build.pause();
            for (var agent : crew) tasks.cancel(agent, player(agent));
            for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(origin).inflate(32))) item.discard();
        }

        private String offset(BlockPos pos) { return pos.subtract(origin).toShortString().replace(" ", ""); }
    }

    // ---- Geometry ----

    private static Scene scene(String name) {
        int crew = Integer.getInteger("olympus.test.labCrew", 0), budget = Integer.getInteger("olympus.test.labTicks", 0);
        var base = switch (name) {
            case "window" -> window();
            case "corner" -> corner();
            case "cottage" -> cottage();
            case "lodge", "white" -> lodge();
            case "beam" -> beam();
            case "drift" -> new Scene(cottage().plan, cottage().standing, 3, 6000, 0);
            case "edge" -> new Scene(cottage().plan, cottage().standing, 1, 6000, 0);
            case "kit", "half" -> new Scene(SchematicProbe.mixed(false).blocks(), at -> at.getY() == 0
                    || at.getY() == 1 && (at.getX() == 0 || at.getX() == 6 || at.getZ() == 1 || at.getZ() == 7) && !(at.getX() == 3 && at.getZ() == 1), 3, 6000, 64);
            case "stands" -> new Scene(cottage().plan, at -> true, 1, 4000, 32);
            case "bare" -> new Scene(cottage().plan, at -> false, 3, 8000, 32);
            case "trunk" -> new Scene(cottage().plan, at -> at.getX() == 1 && at.getZ() == 1 && cottage().plan.get(at).startsWith("spruce_log"), 3, 8000, 32);
            case "tall" -> new Scene(lodge().plan, at -> true, 2, 6000, 32);
            case "mass" -> new Scene(mass(), at -> at.getY() < 4, 10, 8000, 32);
            default -> throw new IllegalArgumentException("No such case: " + name);
        };
        return new Scene(base.plan, base.standing, crew == 0 ? base.crew : crew, budget == 0 ? base.budget : budget,
                Integer.getInteger("olympus.test.labDirt", base.spare));
    }

    /** One tall room. Two windows of the upper course sit a block behind the frame. Their glass and the beam over them are missing. */
    private static Scene window() {
        var b = new LinkedHashMap<BlockPos, String>();
        var open = new HashSet<BlockPos>();
        for (int x = 0; x < 11; x++) for (int z = 0; z < 7; z++) put(b, x, 0, z, "spruce_planks");
        for (int y = 1; y <= 7; y++) for (int x = 0; x < 11; x++) for (int z = 1; z < 7; z++) {
            if (x > 0 && x < 10 && z > 1 && z < 6) continue;
            if (z == 1 && x == 5 && y <= 2) continue;
            boolean glazed = z == 1 && (x == 2 || x == 3 || x == 7 || x == 8) && (y == 5 || y == 6);
            put(b, x, y, z, glazed ? "glass" : "spruce_planks");
            if (glazed) open.add(new BlockPos(x, y, z));
        }
        // The frame in front of the wall: posts, sills and beams.
        for (int x : new int[]{0, 1, 4, 6, 9, 10}) for (int y = 1; y <= 7; y++) put(b, x, y, 0, "spruce_log[axis=y]");
        for (int x : new int[]{2, 3, 7, 8}) {
            put(b, x, 4, 0, "spruce_planks");
            put(b, x, 7, 0, "spruce_log[axis=x]");
            for (int z = 0; z <= 1; z++) open.add(new BlockPos(x, 7, z));
        }
        return new Scene(b, at -> !open.contains(at), 2, 4000, 32);
    }

    /** Two storeys of a wall, and the last upper corner: three logs of the post, the boards beside it and the edge of the roof. */
    private static Scene corner() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) for (int y = 0; y <= 8; y++) {
            boolean post = (x == 0 || x == 6) && (z == 0 || z == 6), wall = x == 0 || x == 6 || z == 0 || z == 6;
            if (y == 0 || y == 8) put(b, x, y, z, "sandstone");
            else if (post) put(b, x, y, z, "spruce_log[axis=y]");
            else if (wall && !(z == 0 && x == 3 && y <= 2)) put(b, x, y, z, "sandstone");
        }
        return new Scene(b, at -> !(at.getX() + at.getZ() <= 2 && at.getY() >= 6), 2, 4000, 32);
    }

    /** The cottage of the assignment with the two end strips of its roof missing. */
    private static Scene cottage() {
        var standing = TwinPlans.cottageStanding().keySet();
        return new Scene(TwinPlans.cottage().blocks(), standing::contains, 3, 4000, 32);
    }

    /** A timber house on two floors from the first block on, with windows a block behind the frame on both fronts. */
    private static Scene lodge() {
        var b = new LinkedHashMap<BlockPos, String>();
        int w = 13, l = 9;
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            boolean front = z == 0 || z == l - 1, wall = z == 1 || z == l - 2 || (x == 0 || x == w - 1) && !front;
            boolean post = front && x % 4 == 0;
            put(b, x, 0, z, wall || front ? "stone_bricks" : "spruce_planks");
            put(b, x, 9, z, "spruce_planks");
            for (int y = 1; y <= 8; y++) {
                boolean beam = y == 4 || y == 8;
                if (post) put(b, x, y, z, "spruce_log[axis=y]");
                else if (front) { if (beam) put(b, x, y, z, "spruce_log[axis=x]"); }
                else if (wall) {
                    boolean glazed = (z == 1 || z == l - 2) && x % 4 != 0 && (y == 2 || y == 3 || y == 6 || y == 7);
                    if (z == 1 && x == 6 && y <= 2) continue;
                    put(b, x, y, z, glazed ? "glass" : beam ? "spruce_planks" : "stone_bricks");
                } else if (y == 4 && !(x <= 2 && z <= 3)) put(b, x, y, z, "spruce_planks");
            }
        }
        return new Scene(b, at -> false, 4, 12_000, 48);
    }

    /** Walls with a doorway, and a solid block of boards on them. */
    private static Map<BlockPos, String> mass() {
        var b = new LinkedHashMap<BlockPos, String>();
        int side = 13;
        for (int y = 0; y < 4 + FLOORS; y++) for (int x = 0; x < side; x++) for (int z = 0; z < side; z++) {
            boolean wall = x == 0 || x == side - 1 || z == 0 || z == side - 1;
            if (y < 4 && (!wall || z == 0 && x == 6 && y <= 1)) continue;
            put(b, x, y, z, y < 4 ? "stone_bricks" : "oak_planks");
        }
        return b;
    }

    /** The finished lodge but for three beams under its roof. They sit behind the frame, so only the room upstairs shows them. */
    private static Scene beam() {
        var open = Set.of(new BlockPos(8, 8, 7), new BlockPos(4, 8, 7), new BlockPos(7, 8, 1));
        return new Scene(lodge().plan, at -> !open.contains(at), 2, 4000, 32);
    }

    private static void put(Map<BlockPos, String> b, int x, int y, int z, String state) { b.put(new BlockPos(x, y, z), state); }

    private SchematicPlan analyze(String name, Map<BlockPos, String> blocks) {
        int w = 1 + blocks.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow();
        int h = 1 + blocks.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow();
        int l = 1 + blocks.keySet().stream().mapToInt(BlockPos::getZ).max().orElseThrow();
        var palette = new ArrayList<>(List.of("minecraft:air"));
        var cells = new short[w * h * l];
        blocks.forEach((at, id) -> {
            String full = BlockStateParser.serialize(state(id));
            if (!palette.contains(full)) palette.add(full);
            cells[(at.getY() * l + at.getZ()) * w + at.getX()] = (short) palette.indexOf(full);
        });
        var model = new SchematicFile.Model("schem", w, h, l, palette, cells, blocks.size(), 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("scaffold-" + name, model, recipes, Map.of());
    }

    private static final Map<String, BlockState> STATES = new HashMap<>();

    private static BlockState state(String id) {
        return STATES.computeIfAbsent(id, key -> {
            try {
                return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, key, false).blockState();
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                throw new AssertionError(key, e);
            }
        });
    }

    private EntityPlayerMPFake player(Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
        for (int left = count; left > 0; ) {
            var stack = new ItemStack(item, Math.min(left, new ItemStack(item).getMaxStackSize()));
            left -= stack.getCount();
            check(p.getInventory().add(stack), "Cannot carry " + id);
        }
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
