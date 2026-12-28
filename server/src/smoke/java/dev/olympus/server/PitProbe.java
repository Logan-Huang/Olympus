package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Stone for a building site on ground that the world made, where nobody has seen any bare rock. Three workers with a stone
 * pickaxe each stand at the edge of a site and want 32 cobblestone each. They bring it home, or the time is up.
 * {@code :server:smokeOrdinaryStudio -PsiteLab=PitProbe}. {@code -PlabCase} names the places as {@code x,z;x,z}.
 * With names of hazards instead, as in {@code :server:smokeSiteLab -PsiteLab=PitProbe -PlabCase=water;lava;cave;gravel;granite;sand}, it runs on the
 * flat world and hides that thing in the rock ahead as soon as somebody has begun a pit. {@code death}, {@code recall} and
 * {@code restart} strike when somebody stands five steps down: a worker dies there, all are called off, or the crew knows nothing
 * but what the world has saved. Then the others bring home what they need, whoever was called off just walks home, and the hole
 * has to be closed by an idle resident. {@code worn}: the first pickaxe has fifteen stones left in it, and there is another one at
 * home. {@code mouth}: somebody with nothing to do stands on the grass right where the first one comes up. {@code light}: each wants four times as much and has torches, or coal or charcoal and sticks, for it. {@code house}: a big
 * house of planks stands beside the site, to see what the choice of a place costs then. {@code farm}: a fenced field and a corner of an old wall lie where the pits would be. No pit comes within eight blocks of the
 * wall, no hole within eight blocks of the field, and no room under it. {@code cellar}: a house with a room under it that nobody
 * has seen, six blocks beside the first pit of the other cases. {@code wooden}: each has a wooden pickaxe and two logs and wants 64.
 * {@code pocket}: there are four stones in the room of the first pit and earth all round.
 * {@code dike}: one alone finds a row of stone behind the stair and then three rows of diorite right across the room.
 * {@code wall}: the site calls whoever has sixteen stones, as it does when no block can be laid. They come home with those.
 * {@code brink}: somebody on the stair is pushed to the front edge of a tread before the last block of the next step.
 * {@code dune}: sand six deep lies where the first pits would be. There may be a stair in it, but no room under it.
 * {@code fall} and {@code rise}: the ground lies one block lower or two higher from the fifth step on, as beside most houses on real ground.
 * {@code kiln}: one with a wooden pickaxe, a bench and four sticks brings 47 stones and two furnaces out of them, eight stones each, and
 * {@code kilns}: all three do. What counts is when they stand at the site with both. {@code -PlabKits=true} gives the same packs to every other case.
 * {@code pair}: two of them like that, the second one 900 ticks later, when the first one stands at the stone, as in the second wave for a lodge.
 * {@code ore}: one alone with that pack meets copper ore on the fifth step, which a wooden pickaxe gets nothing out of. At a lodge of the 25th that was the end of the pit.
 * {@code pond}: the bank of a pond over the sixth step. A pit of five crews ended at the same one on the 25th.
 * {@code under}: a cave with water in it lies three blocks deep under the room. At a lodge of the 25th two went down there and did not find back.
 * {@code ledge}: the same one alone, and a ledge of bare rock stands on the grass ten blocks off, as close to the lodge of the 25th.
 * {@code tread}: somebody has cut the third step away while a worker is below. It has to be back when all are home.
 * Reading the heightmap is for the scene alone: it finds dry ground for the site and shows what was left open afterwards.
 */
public final class PitProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int LOAD = 32, HALF = 5, AROUND = 48, CLOSING = 1500, UP = 400, STEP = 300;
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 4000);
    /** The way before there was a pit, to compare with. */
    private static final boolean OLD = Boolean.getBoolean("olympus.test.labOld");
    private static final String CASE = System.getProperty("olympus.test.labCase", "");
    /** With {@code game:} in front of the places every step is a job of its own, as in play, with the watch over holes and all other reflexes. */
    private static final boolean GAME = CASE.startsWith("game:");
    private static final String PLACES = GAME ? CASE.substring(5) : CASE;
    private static final String DEFAULT = "48,16;-160,90;30,-200;240,180;-260,-150;90,330";

    private static final class Hand {
        final Agent agent;
        final EntityPlayerMPFake p;
        final StoneRun run;
        BlockPos from;
        /** The tick at which this one sets out. */
        int sets;
        int done = -1;
        float lowest = 20;
        /** Where somebody on the way home was last five blocks from, since when, and the longest that anybody took to get on from there. */
        BlockPos anchor;
        int since, still;
        /** Ticks on the way up out of a pit, this time and at most. */
        int up, longest;
        /** The step somebody digs at, ticks at it, and the most of them. */
        String step = "";
        int at, slowest;

        Hand(Agent agent, EntityPlayerMPFake p, StoneRun run) { this.agent = agent; this.p = p; this.run = run; }
        int stones() { return p.getInventory().countItem(Items.COBBLESTONE) + SmeltPlan.ROCK * kilns(); }
        int kilns() { return p.getInventory().countItem(Items.FURNACE); }
    }

    /** One way to come by the stones, asked again as long as they are not all there. */
    private interface StoneRun { Skill next(EntityPlayerMPFake p, int missing, int tries); }

    private final List<Agent> crew = List.of(new Agent("Atlas", "Atlas"), new Agent("Hermes", "Hermes"), new Agent("Apollo", "Apollo"));
    private final List<String> results = new ArrayList<>();
    private final Skill[] jobs = new Skill[3], given = new Skill[3];
    private final Skill.Outcome[] ended = new Skill.Outcome[3];
    private final int[] tries = new int[3], had = new int[3];
    /** Shared as in a building crew. */
    private EmptyTrips empties = new EmptyTrips();
    private Tasks tasks;
    private List<BlockPos> places;
    private final List<String> hazards = new ArrayList<>();
    private boolean hidden, called, early;
    /** The first cut for a pit and the first stone in a pack. */
    private int cutAt = -1, stoneAt = -1;
    /** Pits of the places before this one. */
    private List<StonePit> before = List.of();
    /** The pit with hardly any stone in it. */
    private StonePit poor;
    /** A step that somebody has cut away. */
    private BlockPos cut;
    private List<Hand> hands = List.of();
    private int[][] ground;
    private BlockPos site;
    private int ticks, clock, next, failed, shut, want = LOAD;
    private int[] shade;
    /** The longest tick of a trip for stone by what it was about, in microseconds of this thread, and how many took over 5 ms. */
    private final java.util.Map<String, long[]> worst = new java.util.TreeMap<>();

    @Override public int limit() { return 1000 + (4 * BUDGET + CLOSING + 200) * (places().size() + 1); }

    private static List<int[]> places() { return places(DEFAULT); }

    static List<int[]> places(String usual) {
        var list = new ArrayList<int[]>();
        if (PLACES.matches("[a-z;]+")) {
            for (int i = 0; i < PLACES.split(";").length; i++) list.add(new int[]{200 * i + 100, 200});
            return list;
        }
        for (var at : (PLACES.isBlank() ? usual : PLACES).split(";")) {
            var xz = at.split(",");
            int x = Integer.parseInt(xz[0].trim()), z = Integer.parseInt(xz[1].trim());
            // With a direction it is the mouth of a pit, and one person begins it with a wooden pickaxe.
            var ahead = xz.length > 2 ? net.minecraft.core.Direction.byName(xz[2].trim()) : null;
            list.add(ahead == null ? new int[]{x, z} : new int[]{x - 20 * ahead.getStepX(), z - 20 * ahead.getStepZ(), x, z, ahead.get2DDataValue()});
        }
        return list;
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
        }
        if (crew.stream().anyMatch(agent -> server.getPlayerList().getPlayer(agent.id()) == null)) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 20) crew.forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        if (ticks < 60) return false;
        if (places == null) {
            places = new ArrayList<>();
            // Places that somebody asks for are taken as they are. That is where something went wrong.
            for (var xz : places()) places.add(PLACES.isBlank() || PLACES.matches("[a-z;]+") ? dry(level, xz[0], xz[1]) : top(level, xz[0], xz[1]));
            if (PLACES.matches("[a-z;]+")) hazards.addAll(List.of(PLACES.split(";")));
        }
        if (hands.isEmpty()) {
            if (next >= places.size()) {
                results.forEach(line -> LOG.info("LAB_RESULT {}", line));
                check(failed == 0, failed + " places without all the stones, with an open hole, a dark room in spite of torches, a wooden pickaxe in spite of stone and wood, somebody left below, too long on the way up or at one step of a stair");
                return true;
            }
            begin(server, level, places.get(next++));
            return false;
        }
        clock++;
        if (cutAt < 0 && pits().stream().anyMatch(pit -> pit.dug() && !before.contains(pit))) cutAt = clock;
        if (stoneAt < 0 && hands.stream().anyMatch(hand -> hand.stones() > 0)) stoneAt = clock;
        if (clock < 20) return false;
        apart();
        if (!hazards.isEmpty() && !hidden && !EVENTS.contains(hazards.get(next - 1))) hidden = hide(level, hazards.get(next - 1));
        for (int i = 0; i < hands.size(); i++) work(level, hands.get(i), i);
        if (clock % 20 == 0) for (int i = 0; i < hands.size(); i++) if (jobs[i] != null && jobs[i].detail().startsWith("stone pit")) {
            var p = hands.get(i).p;
            float speed = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState().getDestroyProgress(p, level, p.blockPosition());
            if (speed < 1 / 25f) LOG.info("LAB_SLOW agent={} tick={} perStone={} hand={} ground={} y={} v={} water={} jump={} sneak={} pose={}", hands.get(i).agent.alias(), clock, Math.round(1 / speed), p.getMainHandItem(), p.onGround(),
                    p.getY(), p.getDeltaMovement(), p.isUnderWater(), p.isJumping(), p.isShiftKeyDown(), p.getPose());
        }
        if (clock % 200 == 0) for (int i = 0; i < hands.size(); i++) if (jobs[i] != null)
            LOG.info("LAB_NOW place={} agent={} tick={} stones={} at={} {}", next, hands.get(i).agent.alias(), clock, hands.get(i).stones(), hands.get(i).p.blockPosition().toShortString(), jobs[i].detail());
        if (!hazards.isEmpty() && !hidden) hidden = strike(level, hazards.get(next - 1));
        boolean over = hands.stream().allMatch(hand -> hand.done >= 0 || !hand.p.isAlive());
        if (!over && clock < BUDGET * want / LOAD) return false;
        if (over && closing(server)) return false;
        report(level, over);
        return false;
    }

    /** With all the stones at home, whoever is free closes what is still open, as an idle builder does. */
    private boolean closing(MinecraftServer server) {
        if (shut == 0) {
            shut = clock;
            shade = dark(server.overworld());
        }
        if (clock - shut > CLOSING) return false;
        // The house stands, and the crew has other things to do.
        tasks.claims().releaseYard();
        for (int i = 0; i < hands.size(); i++) if (jobs[i] == null && hands.get(i).p.isAlive() && hands.get(i).p.onGround())
            jobs[i] = PitLoad.idle(tasks, hands.get(i).p);
        // A worker who has died is missed after a while only.
        return clock - shut < 450 || java.util.Arrays.stream(jobs).anyMatch(java.util.Objects::nonNull);
    }

    private static final java.util.Set<String> EVENTS = java.util.Set.of("death", "recall", "restart", "worn", "farm", "light", "house", "mouth", "cellar", "wooden", "tread", "dune", "wall", "brink", "kiln", "kilns", "pair", "ledge");
    private static final java.util.Set<String> QUIET = java.util.Set.of("worn", "farm", "light", "house", "cellar", "wooden", "dune", "wall", "kiln", "kilns", "pair", "ledge");

    /** What somebody else has built here. */
    private List<Thing> built = List.of();
    private record Thing(AABB box, boolean house) {}

    private static List<Thing> build(ServerLevel level, BlockPos site) {
        var field = site.offset(-10, 0, -27);
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) {
            var at = field.offset(x, 0, z);
            if (x == 0 || z == 0 || x == 6 || z == 6) level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.OAK_FENCE.defaultBlockState());
            else {
                level.setBlockAndUpdate(at.below(), net.minecraft.world.level.block.Blocks.FARMLAND.defaultBlockState());
                level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.WHEAT.defaultBlockState());
            }
        }
        var wall = site.offset(-26, 0, -9);
        for (int i = 0; i < 4; i++) for (int h = 0; h < 2; h++) level.setBlockAndUpdate(wall.offset(i, h, 0), net.minecraft.world.level.block.Blocks.COBBLESTONE.defaultBlockState());
        return List.of(new Thing(new AABB(field).expandTowards(6, 0, 6), false), new Thing(new AABB(wall).expandTowards(3, 1, 0), true));
    }

    /** Sand six deep right where the first pits of the other cases are. */
    private static List<Thing> dune(ServerLevel level, BlockPos site) {
        var from = site.offset(-24, -6, -32);
        for (var at : BlockPos.betweenClosed(from, from.offset(28, 5, 16))) level.setBlock(at, net.minecraft.world.level.block.Blocks.SAND.defaultBlockState(), 2);
        sand = new AABB(from).expandTowards(28, 5, 16);
        return List.of();
    }
    private static AABB sand;

    /** Nine by nine blocks with a flat roof, and a room of cobblestone under it down to where the pits lie. */
    private static List<Thing> cellar(ServerLevel level, BlockPos site) {
        var from = site.offset(-41, -8, -25);
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) for (int y = 0; y <= 12; y++) {
            boolean shell = x == 0 || z == 0 || x == 8 || z == 8 || y == 0 || y == 7 || y == 12, door = z == 8 && x == 4 && (y == 8 || y == 9);
            level.setBlockAndUpdate(from.offset(x, y, z), !shell || door ? net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()
                    : (y < 7 ? net.minecraft.world.level.block.Blocks.COBBLESTONE : net.minecraft.world.level.block.Blocks.OAK_PLANKS).defaultBlockState());
        }
        return List.of(new Thing(new AABB(from).expandTowards(8, 12, 8), true));
    }

    /** Two floors and a flat roof of planks, 41 by 31 blocks, with the crew in front of it. */
    private static List<Thing> house(ServerLevel level, BlockPos site) {
        var from = site.offset(-20, 0, 8);
        for (int x = 0; x < 41; x++) for (int z = 0; z < 31; z++) for (int y = 0; y < 12; y++) if (x == 0 || z == 0 || x == 40 || z == 30 || y % 5 == 0)
            level.setBlock(from.offset(x, y, z), net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState(), 2);
        return List.of(new Thing(new AABB(from).expandTowards(40, 11, 30), true));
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

    /** Places to stand on in the rooms of this site without any light of a torch, of all of them. The light needs a moment. */
    private int[] dark(ServerLevel level) {
        int dark = 0, all = 0;
        for (var pit : pits()) if (pit.foot() > 0 && StonePit.flat(pit.mouth(), site) < 100) for (var at : pit.stances()) {
            all++;
            if (level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, at) == 0) dark++;
        }
        return new int[] {dark, all};
    }

    /** Somebody who digs at the stair stands at the front edge of a tread, as after a push or a slide. */
    private boolean brink() {
        for (int i = 0; i < hands.size(); i++) if (jobs[i] instanceof StoneTrip trip && trip.detail().matches("digging down to the rock, step [4-9]")) {
            var p = hands.get(i).p;
            var pit = pits().stream().filter(one -> one.onStair(p.blockPosition()) && one.step(p.blockPosition()) == one.front() - 1 && one.cells(one.front()).size() == 1).findFirst().orElse(null);
            if (pit == null || !p.onGround()) continue;
            var at = Vec3.atBottomCenterOf(p.blockPosition()).add(pit.ahead().getUnitVec3().scale(0.28));
            p.snapTo(at, p.getYRot(), p.getXRot());
            p.connection.resetPosition();
            LOG.info("LAB_STRIKE brink {} stands at {}", hands.get(i).agent.alias(), at);
            return true;
        }
        return false;
    }

    private boolean stands(ServerLevel level) {
        for (int i = 0; i < hands.size(); i++) if (jobs[i] instanceof StoneTrip trip && trip.detail().startsWith("coming up")) {
            var up = hands.get(i).p.blockPosition();
            var mouth = PitArchive.of(level).holes().stream().map(PitArchive.Hole::mouth).min(java.util.Comparator.comparingDouble(at -> StonePit.flat(at, up))).orElseThrow();
            var idle = hands.get((i + 1) % hands.size());
            if (jobs[(i + 1) % hands.size()] != null) jobs[(i + 1) % hands.size()].stop(idle.p);
            jobs[(i + 1) % hands.size()] = null;
            Survival.inputs(idle.p).stopAll();
            idle.done = clock;
            idle.p.snapTo(Vec3.atBottomCenterOf(mouth), 0, 0);
            idle.p.connection.resetPosition();
            LOG.info("LAB_STRIKE mouth {} stands at {}", idle.agent.alias(), mouth.toShortString());
            return true;
        }
        return false;
    }

    /** What has really been dug, against the distances themselves and not by the rule of the shipped code. */
    private void apart() {
        if (built.isEmpty() || clock % 20 != 0) return;
        for (var thing : built) for (var pit : pits()) if (StonePit.flat(pit.mouth(), site) < 100) {
            var box = thing.box();
            for (var at : BlockPos.betweenClosed(BlockPos.containing(box.minX - 8, box.minY - 8, box.minZ - 8), BlockPos.containing(box.maxX + 7.5, box.maxY + 7.5, box.maxZ + 7.5))) {
                if (!pit.isOpen(at)) continue;
                // A field is far from the hole in the grass, and nothing is dug within two blocks of its ground.
                boolean near = thing.house() || at.getY() >= pit.mouth().getY() - 1
                        || at.getX() >= box.minX - 2 && at.getX() < box.maxX + 2 && at.getZ() >= box.minZ - 2 && at.getZ() < box.maxZ + 2;
                check(!near, "A pit at " + pit.mouth().toShortString() + " " + pit.ahead() + " has " + at.toShortString() + " open beside " + box);
            }
        }
    }

    /** Whatever happens to a crew happens while one of them is five steps down. */
    private boolean strike(ServerLevel level, String what) {
        if (!EVENTS.contains(what)) return false;
        if (QUIET.contains(what)) return false;
        if (what.equals("mouth")) return stands(level);
        if (what.equals("brink")) return brink();
        int deep = -1;
        for (int i = 0; i < hands.size(); i++) if (jobs[i] instanceof StoneTrip && hands.get(i).p.getBlockY() <= hands.get(i).from.getY() - 5) deep = i;
        if (deep < 0) return false;
        var p = hands.get(deep).p;
        LOG.info("LAB_STRIKE {} at={} holes={}", what, p.blockPosition().toShortString(), PitArchive.of(level).holes());
        if (what.equals("tread")) {
            // As a miner did who took the pit for a cave.
            var pit = pits().stream().filter(one -> one.covers(p.blockPosition())).findFirst().orElseThrow();
            cut = pit.tread(3, 0).below();
            level.setBlockAndUpdate(cut, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            return true;
        }
        // The harshest way: nobody tells the pit that the worker is gone.
        if (what.equals("death")) {
            jobs[deep] = null;
            p.hurtServer(level, level.damageSources().genericKill(), 1000);
            return true;
        }
        called = true;
        for (int i = 0; i < jobs.length; i++) {
            if (jobs[i] != null && what.equals("recall")) jobs[i].stop(hands.get(i).p);
            Survival.inputs(hands.get(i).p).stopAll();
            jobs[i] = null;
        }
        if (what.equals("restart")) {
            // As after a start: a new list, and only the saved holes.
            var saved = PitArchive.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE,
                    PitArchive.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, PitArchive.of(level)).getOrThrow()).getOrThrow();
            forget();
            PitArchive.of(level).holes(saved.holes());
            // As the server does at its start.
            tasks.claims().pits.restore(saved.holes());
            for (var hole : saved.holes()) if (!hole.open().isEmpty()) {
                var step = hole.mouth().relative(hole.ahead()).below();
                check(tasks.claims().pits.carries(step.below(), step.getY()) && tasks.claims().pits.owns(step), "The stair at " + hole.mouth().toShortString() + " is free for all after a start");
            }
        }
        return true;
    }

    /** Rock begins four blocks under the grass here, so the room of the pit begins behind the eighth step. */
    private boolean hide(ServerLevel level, String what) {
        var pit = hands.stream().map(hand -> tasks.claims().pits.near(hand.p.getUUID(), hand.p.blockPosition(), pos -> true, level.getServer().getTickCount()))
                .filter(java.util.Objects::nonNull).findFirst().orElse(null);
        if (pit == null) return false;
        var room = pit.mouth().relative(pit.ahead(), 11).below(8);
        switch (what) {
            case "water" -> level.setBlockAndUpdate(room.above(), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
            // The lowest leaf of a tree, right over the head of whoever stands at the mouth.
            case "leaf" -> level.setBlockAndUpdate(pit.mouth().above(2), net.minecraft.world.level.block.Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true));
            case "ore" -> level.setBlockAndUpdate(pit.tread(5, 0), net.minecraft.world.level.block.Blocks.COPPER_ORE.defaultBlockState());
            case "lava" -> level.setBlockAndUpdate(room.above(), net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState());
            case "cave" -> {
                for (var at : BlockPos.betweenClosed(room.offset(-1, 0, -1), room.offset(1, 1, 1))) level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            }
            // The bank of a pond, one block deep and a block lower than the grass, over the sixth step and the next four.
            case "pond" -> {
                for (int step = 6; step <= 10; step++) for (int lane = -3; lane <= 4; lane++) for (int h = 1; h <= 2; h++)
                    level.setBlockAndUpdate(pit.turf(step).relative(pit.ahead().getClockWise(), lane).below(h - 1),
                            (h == 1 ? net.minecraft.world.level.block.Blocks.AIR : net.minecraft.world.level.block.Blocks.WATER).defaultBlockState());
            }
            // A cave with water in it right under the floor of the room, three deep. What is cut over it falls in.
            case "under" -> {
                for (var at : BlockPos.betweenClosed(room.offset(-1, -3, -1), room.offset(1, -1, 1)))
                    level.setBlockAndUpdate(at, (at.getY() == room.getY() - 3 ? net.minecraft.world.level.block.Blocks.WATER : net.minecraft.world.level.block.Blocks.AIR).defaultBlockState());
            }
            case "gravel" -> {
                for (var at : BlockPos.betweenClosed(room.offset(-2, 3, -2), room.offset(2, 3, 2))) level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.GRAVEL.defaultBlockState());
            }
            case "granite" -> {
                // As in many a real place: the whole way on from the foot of the stair is something else.
                for (int step = 9; step <= 10; step++) for (int lane = StonePit.LEFT; lane <= StonePit.RIGHT; lane++) for (int h = 0; h < 4; h++)
                    level.setBlockAndUpdate(pit.mouth().relative(pit.ahead(), step).relative(pit.ahead().getClockWise(), lane).below(8 - h),
                            (h == 1 ? net.minecraft.world.level.block.Blocks.DIRT : net.minecraft.world.level.block.Blocks.GRANITE).defaultBlockState());
            }
            case "dike" -> {
                // One row of stone behind the foot of the stair, and then three rows of something else right across the room.
                for (int step = 10; step <= 12; step++) for (int lane = StonePit.LEFT - 1; lane <= StonePit.RIGHT + 1; lane++) for (int h = -1; h <= StonePit.HEIGHT; h++)
                    level.setBlockAndUpdate(pit.mouth().relative(pit.ahead(), step).relative(pit.ahead().getClockWise(), lane).below(8 - h),
                            net.minecraft.world.level.block.Blocks.DIORITE.defaultBlockState());
            }
            case "pocket" -> {
                // Four stones behind the foot of the stair, and nothing but earth all round them.
                for (int step = 9; step <= 8 + StonePit.LENGTH + 2; step++) for (int lane = StonePit.LEFT - 1; lane <= StonePit.RIGHT + 1; lane++) for (int h = -1; h <= StonePit.HEIGHT; h++)
                    if (step != 9 || lane < 0 || lane > 1 || h < 0 || h > 1) level.setBlockAndUpdate(pit.mouth().relative(pit.ahead(), step).relative(pit.ahead().getClockWise(), lane).below(8 - h),
                            net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
                poor = pit;
            }
            case "sand" -> {
                // It comes down on the steps as soon as somebody digs under it.
                for (int step = 5; step <= 8; step++) for (int h = 1; h <= 2; h++)
                    level.setBlockAndUpdate(pit.mouth().relative(pit.ahead(), step).below(h), net.minecraft.world.level.block.Blocks.SAND.defaultBlockState());
            }
            // The ground lies one block lower from the fifth step on, so the stair comes out of the hill there.
            case "fall" -> slope(level, pit, -1);
            // It lies two blocks higher there, with sand under the grass over two of the steps, as at the lodge of the 25th.
            case "rise" -> {
                slope(level, pit, 2);
                for (int step = 5; step <= 6; step++) for (int up = 0; up <= 2; up++)
                    level.setBlockAndUpdate(pit.turf(step).above(up), net.minecraft.world.level.block.Blocks.SAND.defaultBlockState());
            }
            default -> throw new AssertionError("No such hazard: " + what);
        }
        LOG.info("LAB_HIDDEN {} at {}", what, room.toShortString());
        return true;
    }

    /** Ten steps of ground from the fifth on, eight blocks to both sides, that many blocks higher. */
    private void slope(ServerLevel level, StonePit pit, int by) {
        for (int step = StonePit.HEAD + 1; step <= StonePit.HEAD + 10; step++) for (int lane = -8; lane <= 8; lane++) {
            var turf = pit.turf(step).relative(pit.ahead().getClockWise(), lane);
            for (int up = -1; up <= 4; up++) level.setBlockAndUpdate(turf.above(up), (up < by ? net.minecraft.world.level.block.Blocks.DIRT : net.minecraft.world.level.block.Blocks.AIR).defaultBlockState());
            level.setBlockAndUpdate(turf.above(by), net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState());
            int x = turf.getX() - site.getX() + AROUND, z = turf.getZ() - site.getZ() + AROUND;
            if (x >= 0 && z >= 0 && x < ground.length && z < ground.length) ground[x][z] += by;
        }
    }

    /** Furnaces that each of them brings, and whether they carry what a crew has at the start. */
    private static final int KILNS = 2;
    private static final boolean KITS = Boolean.getBoolean("olympus.test.labKits");
    private static final int LATER = 900;
    private boolean fires() { return KITS || !hazards.isEmpty() && kiln(hazards.get(next - 1)); }
    private static boolean kiln(String what) { return what.startsWith("kiln") || what.equals("pair") || what.equals("ore") || what.equals("ledge"); }
    private boolean complete(Hand hand) { return hand.stones() >= wanted() && (!fires() || hand.kilns() >= KILNS); }

    private boolean wall() { return !hazards.isEmpty() && hazards.get(next - 1).equals("wall"); }
    private int wanted() { return wall() ? SupplyPlan.HANDFUL : want; }

    private void forget() {
        try {
            var pits = Claims.class.getDeclaredField("pits");
            pits.setAccessible(true);
            pits.set(tasks.claims(), new StonePits());
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private void work(ServerLevel level, Hand hand, int i) {
        var p = hand.p;
        hand.lowest = Math.min(hand.lowest, p.getHealth());
        p.getFoodData().setFoodLevel(20);
        if (hand.done >= 0 && jobs[i] == null || !p.isAlive() || clock < hand.sets) return;
        if (jobs[i] == null) {
            if ((called || complete(hand)) && p.getBlockY() >= hand.from.getY() - 1 && p.blockPosition().closerThan(hand.from, 16)) {
                hand.done = clock;
                return;
            }
            if (!p.onGround()) return;
            // The spare one lies at home.
            if (FieldTools.level(p, "pickaxe") <= 0 && p.blockPosition().closerThan(hand.from, 16)) p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
            boolean near = p.getBlockY() >= hand.from.getY() - 1 && p.blockPosition().closerThan(hand.from, 16);
            jobs[i] = called || hand.stones() >= wanted() && !near ? new Walk(hand.from, 6).surfaceTrip(p.blockPosition())
                    : hand.stones() >= wanted() ? Workshop.craft(tasks, p, p.getDirection(), "furnace", KILNS - hand.kilns())
                    : hand.run.next(p, want - hand.stones(), tries[i]++);
            had[i] = hand.stones();
        }
        // The wall stands still and lacks more than anybody carries. This is what the site then says to whoever has some.
        if (wall() && clock % 100 == 0 && jobs[i] instanceof StoneTrip trip && SupplyPlan.enough(4 * want, hand.stones(), true, false)) {
            if (hand.stones() < want) early = true;
            trip.recall();
        }
        var clockwork = java.lang.management.ManagementFactory.getThreadMXBean();
        if (jobs[i] instanceof Walk) {
            if (hand.anchor == null || !hand.anchor.closerThan(p.blockPosition(), 5)) {
                hand.anchor = p.blockPosition().immutable();
                hand.since = clock;
            }
            hand.still = Math.max(hand.still, clock - hand.since);
        } else hand.anchor = null;
        hand.up = jobs[i].detail().startsWith("coming up") ? hand.up + 1 : 0;
        hand.longest = Math.max(hand.longest, hand.up);
        String step = jobs[i].detail().startsWith("digging down") ? jobs[i].detail() : "";
        hand.at = !step.isEmpty() && step.equals(hand.step) ? hand.at + 1 : 0;
        hand.step = step;
        hand.slowest = Math.max(hand.slowest, hand.at);
        String about = jobs[i].detail().replaceAll("[^a-zA-Z ].*", "").strip().replace(' ', '_');
        long begun = clockwork.getCurrentThreadCpuTime();
        var outcome = GAME ? play(hand, i) : Solo.tick(jobs[i], p);
        long spent = (clockwork.getCurrentThreadCpuTime() - begun) / 1000;
        if (jobs[i] instanceof StoneTrip) {
            var most = worst.computeIfAbsent(about, any -> new long[2]);
            most[0] = Math.max(most[0], spent);
            if (spent > 5000) most[1]++;
        }
        if (outcome == Skill.Outcome.RUNNING) return;
        if (jobs[i] instanceof StoneTrip trip) {
            if (hand.stones() > had[i]) empties.found(EmptyTrips.goal(trip));
            else empties.empty(EmptyTrips.goal(trip), clock, false);
        }
        LOG.info("LAB_STEP place={} agent={} tick={} stones={} at={} {}", next, hand.agent.alias(), clock, hand.stones(), p.blockPosition().toShortString(), jobs[i].detail());
        jobs[i].stop(p);
        jobs[i] = null;
    }

    /** The step as a job. The crew's own clock runs it, and this only looks whether it is over. */
    private Skill.Outcome play(Hand hand, int i) {
        if (given[i] != jobs[i]) {
            var job = given[i] = jobs[i];
            ended[i] = null;
            tasks.start(hand.agent, hand.p, java.util.UUID.randomUUID(), job, end -> {
                if (given[i] == job) ended[i] = end.status().equals("succeeded") ? Skill.Outcome.SUCCESS : Skill.Outcome.FAILED;
            });
        }
        return ended[i] == null ? Skill.Outcome.RUNNING : ended[i];
    }

    /** What a building crew does: rock in sight first, and a mine when there is none. */
    private StoneRun mine(Agent agent) {
        return (p, missing, tries) -> tries % 2 == 0 ? new RockFaces(tasks.claims(), RockFaces.load(missing), false)
                : new Procure(tasks, agent, "cobblestone", want, new MineTrail(), null).within(MaterialTrip.PATIENCE, p.getBlockY());
    }

    /** The new way, and a mine as well for a while where it has led to nothing. */
    private StoneRun pit(Agent agent) {
        return (p, missing, tries) -> empties.wait("stone", clock) > 0 ? mine(agent).next(p, missing, 1)
                : new StoneTrip(tasks.claims(), site, RockFaces.load(missing), () -> hands.stream().anyMatch(hand -> hand.p != p && hand.stones() < want),
                        new PitPick(tasks));
    }

    private void begin(MinecraftServer server, ServerLevel level, BlockPos at) {
        clock = shut = 0;
        empties = new EmptyTrips();
        // A new morning for each place, so that nobody is judged by the fights of a night without a weapon.
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 1000");
        site = at;
        hidden = called = early = false;
        cutAt = stoneAt = -1;
        before = List.copyOf(pits());
        poor = null;
        cut = null;
        sand = null;
        for (var entity : level.getEntities((Entity) null, new AABB(at).inflate(96), e -> e instanceof Enemy)) entity.discard();
        var spot = places().get(next - 1);
        boolean alone = spot.length > 2;
        boolean one = alone || !hazards.isEmpty() && List.of("kiln", "ore", "ledge", "dike").contains(hazards.get(next - 1));
        String what = alone ? "wooden" : hazards.isEmpty() ? "" : hazards.get(next - 1);
        built = what.equals("farm") ? build(level, at) : what.equals("house") ? house(level, at) : what.equals("cellar") ? cellar(level, at) : what.equals("dune") ? dune(level, at) : List.of();
        want = what.equals("light") ? 4 * LOAD : what.equals("wooden") && !alone ? 2 * LOAD : kiln(what) ? 47 : LOAD;
        worst.clear();
        shade = null;
        ground = heights(level);
        // It is on top of the ground, so what is taken of it leaves no hole.
        if (what.equals("ledge")) for (var rock : BlockPos.betweenClosed(at.offset(-HALF - 7, 0, -HALF - 16), at.offset(-HALF + 4, 2, -HALF - 12)))
            level.setBlockAndUpdate(rock, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        tasks.claims().releaseYard();
        tasks.claims().reserveYard(new AABB(at.offset(-HALF, 0, -HALF)).expandTowards(2 * HALF, 8, 2 * HALF));
        var fresh = new ArrayList<Hand>();
        for (int i = 0; i < crew.size(); i++) {
            var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(crew.get(i).id());
            p.getInventory().clearContent();
            var pick = new ItemStack(what.equals("wooden") || fires() ? Items.WOODEN_PICKAXE : Items.STONE_PICKAXE);
            if (what.equals("wooden")) p.getInventory().add(new ItemStack(Items.OAK_LOG, 2));
            if (fires()) {
                p.getInventory().add(new ItemStack(Items.OAK_LOG, 3));
                p.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
                p.getInventory().add(new ItemStack(Items.STICK, 4));
            }
            if (what.equals("worn") && i == 0) pick.setDamageValue(pick.getMaxDamage() - 15);
            p.getInventory().add(pick);
            if (what.equals("light")) {
                p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
                p.getInventory().add(i == 0 ? new ItemStack(Items.TORCH, 6) : new ItemStack(i == 1 ? Items.COAL : Items.CHARCOAL, 2));
                if (i > 0) p.getInventory().add(new ItemStack(Items.STICK, 2));
            }
            p.getInventory().add(new ItemStack(Items.BREAD, 8));
            p.setHealth(p.getMaxHealth());
            p.setDeltaMovement(Vec3.ZERO);
            var from = top(level, at.getX() - HALF - 1 + 2 * i, at.getZ() - HALF - 2);
            p.snapTo(Vec3.atBottomCenterOf(from), 0, 0);
            p.connection.resetPosition();
            var hand = new Hand(crew.get(i), p, OLD ? mine(crew.get(i)) : pit(crew.get(i)));
            hand.from = from;
            if (one && i > 0 || what.equals("pair") && i > 1) hand.done = 1;
            if (what.equals("pair") && i == 1) hand.sets = LATER;
            fresh.add(hand);
            jobs[i] = null;
            tries[i] = had[i] = 0;
        }
        hands = fresh;
        if (alone) {
            var pit = new StonePit(top(level, spot[2], spot[3]), net.minecraft.core.Direction.from2DDataValue(spot[4]));
            tasks.claims().pits.add(pit, at);
            // What lies there is for this report only.
            for (int down = 5; down <= 13; down++) {
                var kinds = new java.util.TreeMap<String, Integer>();
                for (int step = 5; step <= 24; step++) for (int lane = StonePit.LEFT; lane <= StonePit.RIGHT; lane++)
                    kinds.merge(FieldOfView.id(level.getBlockState(pit.tread(step, lane).atY(pit.mouth().getY() - down))), 1, Integer::sum);
                LOG.info("LAB_ROCK mouth={} down={} {}", pit.mouth().toShortString(), down, kinds);
            }
        }
        LOG.info("LAB_PLACE place={} site={}", next, at.toShortString());
    }

    private void report(ServerLevel level, boolean over) {
        var text = new StringBuilder((hazards.isEmpty() ? "" : hazards.get(next - 1) + " ") + "place=" + next + " site=" + site.toShortString().replace(" ", "") + " " + (over ? "DONE" : "OPEN") + " ticks=" + (over ? shut : clock) + " cut=" + cutAt + " stone=" + stoneAt);
        for (int i = 0; i < hands.size(); i++) {
            var hand = hands.get(i);
            text.append(' ').append(hand.agent.alias()).append('=').append(hand.stones()).append('@').append(hand.done).append(" hp=").append(hand.lowest).append(" still=").append(hand.still).append(" up=").append(hand.longest).append(" step=").append(hand.slowest);
            if (jobs[i] != null && GAME) tasks.cancel(hand.agent, hand.p);
            else if (jobs[i] != null) jobs[i].stop(hand.p);
            jobs[i] = null;
        }
        // Blocks that somebody has to climb or could fall into where there was level ground.
        var now = heights(level);
        int open = 0, deepest = 0, hole = 0;
        var dug = pits();
        for (int x = 0; x < now.length; x++) for (int z = 0; z < now.length; z++) {
            int drop = ground[x][z] - now[x][z];
            if (drop >= 2) open++;
            // Trees come down as well on ground that the world made. This is where somebody has dug a pit.
            int column = x, row = z;
            if (drop >= 2 && dug.stream().anyMatch(pit -> pit.covers(new BlockPos(site.getX() + column - AROUND, pit.mouth().getY() - 1, site.getZ() + row - AROUND)))) hole++;
            deepest = Math.max(deepest, drop);
        }
        // The least ground over a room, in blocks. The sky would be 0.
        int cover = 99;
        for (var pit : dug) if (pit.foot() > 0 && StonePit.flat(pit.mouth(), site) < 100) for (var at : pit.stances()) if (pit.inRoom(at)) for (int h = 2; h >= 0; h--) if (pit.isOpen(at.above(h))) {
            if (sand != null) check(!sand.contains(Vec3.atCenterOf(new BlockPos(at.getX(), site.getY() - 1, at.getZ()))), "A room under the sand at " + at.toShortString());
            cover = Math.min(cover, Math.max(0, top(level, at.getX(), at.getZ()).getY() - at.getY() - h - 1));
            break;
        }
        long down = hands.stream().filter(hand -> hand.p.isAlive() && hand.p.getBlockY() < (hazards.isEmpty()
                // Real ground goes up and down. There it is somebody with ground overhead.
                ? top(level, hand.p.getBlockX(), hand.p.getBlockZ()) : hand.from).getY() - 2).count();
        // What stands round a hole that nobody has closed.
        for (var pit : dug) if (StonePit.flat(pit.mouth(), site) < 100) for (var at : pit.lid()) for (int lane = -2; lane <= 2; lane++) {
            var column = new StringBuilder();
            for (int h = 3; h >= -4; h--) column.append(' ').append(FieldOfView.id(level.getBlockState(at.relative(pit.ahead().getClockWise(), lane).above(h))));
            LOG.info("LAB_HOLE mouth={} step={} lane={} from {} down:{}", pit.mouth().toShortString(), pit.step(at), lane, at.getY() + 3, column);
        }
        if (shade != null) text.append(" dark=").append(shade[0]).append('/').append(shade[1]);
        worst.forEach((about, most) -> LOG.info("LAB_COST place={} {}={}us over5ms={}", next, about, most[0], most[1]));
        if (!built.isEmpty()) text.append(" made=").append(tasks.claims().vision.made(new AABB(site).inflate(60), StonePits::made).size());
        text.append(" picks=");
        for (var hand : hands) text.append(FieldTools.level(hand.p, "pickaxe"));
        // Every bench is back in a pack.
        int benches = 0;
        for (var pit : dug) if (StonePit.flat(pit.mouth(), site) < 100) for (int step = 0; step <= StonePit.DEEPEST + StonePit.LENGTH; step++) for (int lane = StonePit.LEFT; lane <= StonePit.RIGHT; lane++)
            for (int h = -1; h <= StonePit.HEAD; h++) if (level.getBlockState(pit.tread(step, lane).above(h)) instanceof net.minecraft.world.level.block.state.BlockState state && (PitPick.bench(state) || state.is(net.minecraft.world.level.block.Blocks.FURNACE))) benches++;
        if (benches > 0) text.append(" benches=").append(benches);
        if (fires()) text.append(" kilns=").append(hands.stream().map(Hand::kilns).toList());
        boolean mended = cut == null || !level.getBlockState(cut).isAir();
        if (cut != null) text.append(" step=").append(mended ? "back" : "gone");
        text.append(" below=").append(down).append(" closing=").append(over ? clock - shut : 0).append(" open=").append(open).append(" deepest=").append(deepest).append(" hole=").append(hole).append(" cover=").append(cover);
        results.add(text.toString());
        LOG.info("LAB_PLACE_END {}", text);
        boolean lit = hazards.isEmpty() || !hazards.get(next - 1).equals("light") || shade != null && shade[0] == 0;
        boolean armed = hazards.isEmpty() || !hazards.get(next - 1).equals("wooden") || hands.stream().allMatch(hand -> FieldTools.level(hand.p, "pickaxe") >= 2);
        // Alone it takes about a hundred ticks. Whoever needs much longer was shut in by a colleague.
        boolean stuck = hands.stream().anyMatch(hand -> hand.longest > UP || hand.slowest > STEP);
        // Somebody has come home with less than a load.
        boolean heard = !wall() || early;
        // Nobody goes to the one with four stones again.
        boolean left = poor == null || poor.closed() != null;
        if (poor != null) LOG.info("LAB_POOR place={} mouth={} closed={}", next, poor.mouth().toShortString(), poor.closed());
        if (!over || !left || stuck || !heard || !lit || !armed || !mended || benches > 0 || down > 0 || hole > 0 || cover < 2 || !hazards.isEmpty() && open > 0) failed++;
        hands = List.of();
    }

    private int[][] heights(ServerLevel level) {
        var all = new int[2 * AROUND + 1][2 * AROUND + 1];
        for (int x = 0; x < all.length; x++) for (int z = 0; z < all.length; z++) all[x][z] = top(level, site.getX() + x - AROUND, site.getZ() + z - AROUND).getY();
        return all;
    }

    /** The nearest place on dry land to the one asked for, in steps of sixteen blocks. */
    static BlockPos dry(ServerLevel level, int x, int z) {
        for (int ring = 0; ring < 32; ring++) for (int turn = 0; turn < 8; turn++) {
            var at = top(level, x + (int) Math.round(16 * ring * Math.cos(turn * Math.PI / 4)), z + (int) Math.round(16 * ring * Math.sin(turn * Math.PI / 4)));
            boolean land = true;
            for (int dx = -16; dx <= 16 && land; dx += 8) for (int dz = -16; dz <= 16 && land; dz += 8) {
                var spot = top(level, at.getX() + dx, at.getZ() + dz);
                land = level.getFluidState(spot.below()).isEmpty() && Math.abs(spot.getY() - at.getY()) <= 10;
            }
            if (land) return at;
        }
        throw new AssertionError("No dry land near " + x + "," + z);
    }

    static BlockPos top(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);
        var at = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        // Nobody begins on a trunk in the crown of a tree.
        while (level.getBlockState(at.below()).is(net.minecraft.tags.BlockTags.LOGS) || level.getBlockState(at.below()).is(net.minecraft.tags.BlockTags.LEAVES)
                || level.getBlockState(at.below()).isAir()) at = at.below();
        return at;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
