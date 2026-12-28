package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A stone pit that is still open when the last block of the house goes in. Four builders and a small house without some of the cobblestones of its
 * lowest row, on the flat world. {@code :server:smokeSiteLab -PsiteLab=PitAfterProbe -PlabCase=home;below;last}, one site for each name.
 * {@code home}: one of them has dug a pit for the site and left it open. All four stand at the house, and one has the 23 stones it lacks.
 * {@code below}: four stones are open and nobody has any, so somebody goes for them. With the first one in that pack a mate comes to the site with all four,
 * and the last block is in while that one is still in the pit. {@code stair}: the same as soon as somebody is five steps down.
 * {@code last}: as {@code home}, but four stones are open and every one of them has one, right in front. Nobody is free before the end.
 * {@code flood}: as {@code below}, but no mate comes. Once somebody has all four stones the scene lets water run over their head down there for three
 * seconds, as in a pit of a lodge of the 26th. The errand ends in that moment, and the stones still have to get to the house.
 * It counts once the house is signed off, no builder is at it any more, no hole is left and nobody is under the grass. Whoever has no work at the
 * house any more lives on as residents do. Digging the first pit, the packs and the places at the start are set up by the scene.
 */
public final class PitAfterProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int GROUND = -51, HANDS = 4, FIRST = 8, AFTER = 2_400;
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 6000);
    private static final List<String> SITES = List.of(System.getProperty("olympus.test.labCase", "home;below").split(";"));
    private static final BlockPos DOOR = new BlockPos(3, 1, 0);

    private static final class Site {
        final int number;
        final String scene;
        final BlockPos origin;
        final List<Agent> crew = new ArrayList<>();
        /** Ticks at which each began and ended work on the house. */
        final Map<Agent, Integer> began = new HashMap<>(), ended = new HashMap<>();
        /** Those who live on as residents, and those who have been seen closing the hole. */
        final java.util.Set<Agent> free = new java.util.HashSet<>(), covers = new java.util.HashSet<>();
        SchematicBuild build;
        /** The first pit of {@code home}, dug before anybody works at the house. */
        StoneTrip trip;
        int open = -1, laid = -1, signed = -1, shut = -1, up = -1;
        String wrong = "";
        /** The hole was still open when the house was signed off. */
        boolean late;
        boolean over;
        Site(int number, String scene, BlockPos origin) { this.number = number; this.scene = scene; this.origin = origin; }
        boolean below() { return scene.equals("below") || scene.equals("stair") || flood(); }
        boolean flood() { return scene.equals("flood"); }
        /** Where the scene has let in water, and the tick at which it takes it away. */
        BlockPos water;
        int dries;
        /** Cells of the lowest row that are open. */
        List<BlockPos> gaps(SchematicProbe.Spec spec) {
            return scene.equals("last") ? List.of(new BlockPos(0, 1, 0), new BlockPos(2, 1, 0), new BlockPos(4, 1, 0), new BlockPos(6, 1, 0))
                    : below() ? List.of(new BlockPos(4, 1, 0), new BlockPos(5, 1, 0), new BlockPos(6, 1, 0), new BlockPos(6, 1, 1))
                    : spec.blocks().keySet().stream().filter(at -> at.getY() == 1 && spec.blocks().get(at).endsWith("cobblestone")).toList();
        }
        int stones;
        BlockPos middle() { return origin.offset(3, 0, 3); }
    }

    private final List<Site> sites = new ArrayList<>();
    private Tasks tasks;
    private int ticks, ready, clock, age = -1;

    @Override public int limit() { return BUDGET + AFTER + 8000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        int hands = HANDS * SITES.size();
        if (++ticks == 1) {
            check(hands <= Roster.SLOTS.size(), "Too many sites");
            for (int i = 0; i < hands; i++) if (player(server, agent(i)) == null) command.accept("spawn " + Roster.SLOTS.get(i));
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            tasks = StockProbe.tasks();
            return false;
        }
        // A join takes as long as it takes.
        if (ready == 0) {
            for (int i = 0; i < hands; i++) if (player(server, agent(i)) == null) return false;
            ready = ticks;
            for (int i = 0; i < hands; i++) {
                command.accept("mode " + Roster.SLOTS.get(i) + " manual");
                command.accept("combat " + Roster.SLOTS.get(i) + " false");
            }
        }
        if (ticks == ready + 20) stage(server, level);
        if (ticks < ready + 60) return false;
        clock++;
        for (var site : sites) for (var agent : site.crew) {
            var p = player(server, agent);
            check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
        }
        // First the hole that somebody has left at the sites where all are at home.
        boolean digs = false;
        for (var site : sites) if (site.trip != null) digs |= !dug(server, site);
        if (digs) {
            check(clock < 3000, "The first pit was never dug");
            return false;
        }
        if (++age == 0) for (var site : sites) {
            for (int k = 0; k < HANDS; k++) equip(player(server, site.crew.get(k)), site, k);
            for (var agent : site.crew) if (!site.below() || site.flood() || agent != site.crew.getLast()) start(server, site, agent);
        }
        for (var site : sites) if (!site.over) watch(server, command, site);
        if (!sites.stream().allMatch(site -> site.over)) return false;
        for (var site : sites) for (var agent : site.crew) tasks.cancel(agent, player(server, agent));
        check(sites.stream().allMatch(site -> site.wrong.isEmpty()), sites.stream().map(site -> site.scene + ": " + site.wrong).toList().toString());
        return true;
    }

    /** One digs a few stones as a load for the site and is taken away then. Everybody still wants some, so the pit stays open. */
    private boolean dug(MinecraftServer server, Site site) {
        var p = player(server, site.crew.getFirst());
        if (stones(p) < FIRST) {
            if (Solo.tick(site.trip, p) != Skill.Outcome.RUNNING) throw new AssertionError("No first pit: " + site.trip.detail());
            return false;
        }
        site.trip.stop(p);
        site.trip = null;
        LOG.info("LAB_DUG site={} case={} tick={} hole={}", site.number, site.scene, clock, pit(site) == null ? "none" : pit(site).lid().size());
        put(p, site.origin.offset(0, 0, -5));
        return true;
    }

    /** Whoever has the stones, and some earth and a pickaxe for all. */
    private void equip(EntityPlayerMPFake p, Site site, int k) {
        p.getInventory().clearContent();
        give(p, "stone_pickaxe", 1);
        give(p, "dirt", 8);
        int stones = site.scene.equals("last") ? site.stones / HANDS : k == (site.below() ? HANDS - 1 : 0) && !site.flood() ? site.stones : 0;
        give(p, "cobblestone", stones);
        put(p, site.origin.offset(2 * k, 0, -5));
    }

    private void watch(MinecraftServer server, Consumer<String> command, Site site) {
        var pit = pit(site);
        int hole = pit == null ? 0 : pits().stream().filter(one -> StonePit.flat(one.mouth(), site.origin) < 90).mapToInt(one -> one.lid().size()).sum();
        if (hole > 0 && site.open < 0) {
            site.open = age;
            LOG.info("LAB_PIT site={} age={} mouth={} ahead={} foot={}", site.number, age, pit.mouth().toShortString(), pit.ahead(), pit.foot());
        }
        var late = site.crew.getLast();
        if (site.below() && !site.began.containsKey(late)) {
            var down = site.crew.stream().filter(agent -> player(server, agent).getBlockY() <= site.origin.getY() - 5
                    && (site.scene.equals("stair") || stones(player(server, agent)) > 0)).findFirst().orElse(null);
            if (down != null) {
                LOG.info("LAB_BELOW site={} age={} {} at={} {}", site.number, age, down.alias(), player(server, down).blockPosition().toShortString(), tasks.state(down));
                start(server, site, late);
            }
        }
        if (site.flood()) {
            var level = server.overworld();
            var wet = site.water != null ? null : site.crew.stream().map(agent -> player(server, agent)).filter(p -> stones(p) >= site.stones
                    && p.onGround() && p.getBlockY() <= site.origin.getY() - 5).findFirst().orElse(null);
            if (wet != null) {
                site.water = wet.blockPosition().above();
                site.dries = age + 60;
                level.setBlockAndUpdate(site.water, net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
                LOG.info("LAB_FLOOD site={} age={} {} at={} stones={}", site.number, age, wet.getScoreboardName(), wet.blockPosition().toShortString(), stones(wet));
            }
            if (site.water != null && age == site.dries) level.setBlockAndUpdate(site.water, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        }
        if (site.laid < 0 && site.build.stats().paid() >= site.stones) {
            site.laid = age;
            LOG.info("LAB_LAST site={} age={} hole={} crew={}", site.number, age, hole, crew(server, site));
        }
        if (site.signed < 0 && site.build.built()) {
            site.signed = age;
            LOG.info("LAB_SIGNOFF site={} age={} after={} hole={} crew={}", site.number, age, age - site.laid, hole, crew(server, site));
        }
        for (var agent : site.crew) {
            var p = player(server, agent);
            if (tasks.state(agent).contains("closing the stone pit") && site.covers.add(agent))
                LOG.info("LAB_COVER site={} age={} signed={} {} job={} hole={}", site.number, age, site.signed, agent.alias(), site.free.contains(agent) ? "own" : "house", hole);
            // Nobody is ever shut in, not even for a moment.
            if (hole == 0 && site.signed >= 0 && under(site, p) && site.wrong.isEmpty()) site.wrong = agent.alias() + " is under the closed ground at " + p.blockPosition().toShortString();
            if (site.began.containsKey(agent) && site.ended.containsKey(agent) && !tasks.busy(agent) && site.free.add(agent)) {
                LOG.info("LAB_FREE site={} age={} signed={} {} at={} hole={}", site.number, age, site.signed, agent.alias(), p.blockPosition().toShortString(), hole);
                command.accept("mode " + agent.alias() + " civilization");
            }
        }
        if (site.signed == age && hole > 0) site.late = true;
        if (hole > 0) site.shut = -1;
        else if (site.shut < 0 && site.signed >= 0) {
            site.shut = age;
            LOG.info("LAB_CLOSED site={} age={} after={} crew={}", site.number, age, age - site.signed, crew(server, site));
        }
        boolean down = site.crew.stream().anyMatch(agent -> under(site, player(server, agent)));
        if (down) site.up = -1;
        else if (site.up < 0) site.up = age;
        if (age % 200 == 0) LOG.info("LAB_PROGRESS site={} age={} left={} hole={} crew={}", site.number, age, site.build.open(4), hole, crew(server, site));
        boolean done = site.signed >= 0 && site.shut >= 0 && !down && site.ended.size() == HANDS;
        if (!done && age < (site.signed < 0 ? BUDGET : site.signed + AFTER)) return;
        // A moment more, in case somebody digs it open again.
        if (done && age < Math.max(site.shut, site.ended.values().stream().mapToInt(at -> at).max().orElse(0)) + 100) return;
        site.over = true;
        var out = new ArrayList<String>();
        if (!site.wrong.isEmpty()) out.add(site.wrong);
        if (site.signed < 0) out.add("never signed off");
        if (site.open < 0) out.add("there was no pit");
        else if (site.signed >= 0 && site.covers.isEmpty()) out.add("nobody closed it");
        if (hole > 0) out.add(hole + " blocks of the hole are open");
        if (down) out.add("somebody is still below");
        if (site.ended.size() < HANDS) out.add("only " + site.ended.size() + " have ended their work");
        site.wrong = String.join(", ", out);
        LOG.info("LAB_RESULT site={} case={} last={} signed={} ended={} up={} closed={} covers={} late={} wrong=\"{}\"", site.number, site.scene, site.laid, site.signed,
                site.crew.stream().map(agent -> agent.alias() + "=" + site.ended.getOrDefault(agent, -1)).toList(), site.up, site.shut, site.covers.stream().map(Agent::alias).toList(), site.late, site.wrong);
    }

    private List<String> crew(MinecraftServer server, Site site) {
        return site.crew.stream().map(agent -> agent.alias() + "@" + player(server, agent).blockPosition().subtract(site.origin).toShortString() + " " + tasks.state(agent)).toList();
    }

    /** Under the grass, in a pit of this site. */
    private boolean under(Site site, EntityPlayerMPFake p) { return p.getBlockY() < site.origin.getY() - 1; }

    private static int stones(EntityPlayerMPFake p) { return p.getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE); }

    /** The pit that was dug for this site, the open one first. */
    private StonePit pit(Site site) {
        return pits().stream().filter(one -> one.dug() && StonePit.flat(one.mouth(), site.origin) < 90).min(java.util.Comparator.comparingInt(one -> one.lid().isEmpty() ? 1 : 0)).orElse(null);
    }

    /** All pits of the crew. The shipped code has no use for such a list. */
    @SuppressWarnings("unchecked") private List<StonePit> pits() {
        try {
            var pits = StonePits.class.getDeclaredField("pits");
            pits.setAccessible(true);
            return (List<StonePit>) pits.get(tasks.claims().pits);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        var recipes = SchematicRecipes.capture(server);
        var archive = new SchematicArchive(Path.of("pit-after-probe.json"));
        var spec = house();
        var palette = new ArrayList<>(List.of("minecraft:air"));
        var cells = new short[spec.w() * spec.h() * spec.l()];
        spec.blocks().forEach((at, state) -> {
            if (!palette.contains(state)) palette.add(state);
            cells[(at.getY() * spec.l() + at.getZ()) * spec.w() + at.getX()] = (short) palette.indexOf(state);
        });
        for (int i = 0; i < SITES.size(); i++) {
            check(SITES.get(i).matches("home|below|stair|last|flood"), "Unknown case " + SITES.get(i));
            var site = new Site(i + 1, SITES.get(i), new BlockPos(100 + 240 * i, GROUND, 0));
            var plan = SchematicPlan.analyze(spec.name(), new SchematicFile.Model("schem", spec.w(), spec.h(), spec.l(), palette, cells,
                    spec.blocks().size(), 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1), recipes, Map.of());
            var gaps = site.gaps(spec);
            site.stones = gaps.size();
            var done = new BitSet();
            for (int t = 0; t < plan.targets.size(); t++) {
                var target = plan.targets.get(t);
                var at = new BlockPos(target.x(), target.y(), target.z());
                if (gaps.contains(at)) continue;
                level.setBlock(site.origin.offset(at), TwinStage.state(spec.blocks().get(at)), 18);
                done.set(t);
            }
            // The upper half of the door is no block of its own.
            level.setBlock(site.origin.offset(DOOR).above(), TwinStage.state(spec.blocks().get(DOOR.above())), 18);
            check(plan.targets.size() - done.cardinality() == site.stones, "Not the right row is open: " + (plan.targets.size() - done.cardinality()));
            for (int k = 0; k < HANDS; k++) {
                var agent = agent(HANDS * i + k);
                site.crew.add(agent);
                var p = player(server, agent);
                p.getInventory().clearContent();
                put(p, site.origin.offset(2 * k, 0, -5));
            }
            var receipt = new SchematicArchive.Site(plan.fingerprint, spec.name(), site.origin.getX(), site.origin.getY(), site.origin.getZ(),
                    spec.w(), spec.h(), spec.l(), plan.targets.size(), SchematicArchive.encode(done), List.of(), false, true);
            site.build = new SchematicBuild(plan, site.origin, site.crew, tasks, archive, recipes, receipt);
            tasks.claims().reserveYard(site.build, site.build.area());
            if (!site.below()) {
                give(player(server, site.crew.getFirst()), "stone_pickaxe", 1);
                site.trip = new StoneTrip(tasks.claims(), site.middle(), 2 * FIRST, () -> true, new PitPick(tasks));
            }
            sites.add(site);
        }
    }

    /** One room of five by five under a flat roof, with a door in the north wall and a row of cobblestone round the foot of its walls. */
    private static SchematicProbe.Spec house() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 5; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) {
            var at = new BlockPos(x, y, z);
            boolean wall = x == 0 || z == 0 || x == 6 || z == 6, door = x == DOOR.getX() && z == DOOR.getZ() && (y == 1 || y == 2);
            if (door) b.put(at, "minecraft:oak_door[facing=south,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
            else if (y == 0 || y == 4 || wall) b.put(at, y == 1 ? "minecraft:cobblestone" : "minecraft:oak_planks");
        }
        return new SchematicProbe.Spec("footing", 7, 5, 7, b);
    }

    private void start(MinecraftServer server, Site site, Agent agent) {
        site.began.put(agent, age);
        tasks.start(agent, player(server, agent), UUID.randomUUID(), site.build.member(agent), result -> {
            site.ended.put(agent, age);
            LOG.info("LAB_ENDED site={} age={} {} {} {}", site.number, age, agent.alias(), result.status(), result.detail());
            site.build.finished(result);
        });
    }

    private static Agent agent(int i) { return new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i)); }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id()); }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        if (count > 0) check(p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count)), "Cannot carry " + id);
    }

    private static void put(EntityPlayerMPFake p, BlockPos at) {
        p.snapTo(Vec3.atBottomCenterOf(at));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
