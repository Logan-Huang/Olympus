package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Wrenstep eaves and the planted beds below them. The worker must find its own walk and clicks. */
public final class WrenstepEaveProbe implements SiteLab {
    private static final BlockPos ORIGIN = new BlockPos(80, SiteStage.FLOOR - 13, 80);
    private static final BlockPos START = ORIGIN.offset(19, 15, 19), EAVE = ORIGIN.offset(24, 18, 18);
    private static final BlockPos BED = ORIGIN.offset(23, 13, 20);
    private static final BlockPos FENCE = ORIGIN.offset(23, 14, 22);
    private static final String STAIR = "cobbled_deepslate_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]";
    // ce938aedd7f6a5d3. Each layer runs north to south (z17..22), each row west to east (x19..25).
    private static final String[][] LAYERS = {
            {"m######", "######m", "##ggggg", "aaffffg", "#.ffffg", "p.ggggg"}, // 13
            {"##aaa##", "s#####a", "s#...CF", "s#wwwwF", "S.wwwwF", "..FFFFF"}, // 14
            {"XXXXXYY", ".YDDDY.", ".FTTT..", ".Y.....", ".......", "..t...."}, // 15
            {"ooGGoYY", ".YbdrY.", ".......", ".Y.....", ".......", "......."}, // 16
            {"ooGGoYY", "EY...Y.", ".......", "LY.....", ".......", "......."}, // 17
            {"XXXXXYZ", "nZvnnnN", ".Zv....", "XXv....", ".EW....", "......."}, // 18
            {"nvnnnnN", "ev.....", "ev.....", "ov.....", "EW.....", "......."}  // 19
    };

    // Same public drawing, y13..18. Rows z5..16 span x11..25, then z17..22 span
    // x11..18 up to LAYERS. Omit the outstanding spruce stairs, door and azalea,
    // and the pot whose stair is absent. Scenery only, outside the receipt.
    private static final String[][] NORTH = {
            {"...............", "ggggggggggggggg", "...............", "m#ma#######am#m", "###a###a###a###", "#m##aa###aa##m#", // y13
             "#####m#m#m#####", "###m#######m###", "###############", "###mmm###mmm###", "######a#a######", "###############",
             "######m#", "m######m", "ggggg###", "gggggaa#", "ggggg.##", "ggggg.pp"},
            {"gggggggggggggg.", "...............", "...............", "#maaa#m#m#aaam#", "###a#######a###", "m#ooooooooooo#m", // y14
             "#mBBBoooooooom#", "m#ooooooooooo#m", "m#ooooooooooo#m", "#aoooooooooooa#", "#aoooooooooooa#", "aaoooooooooooaa",
             "##aaa###", "a#####ss", "Fl...#ss", "Flhhh#ss", "F.bdb.SS", "FFFFF..."},
            {"...............", "...............", "...............", ".Y...Y...Y...Y.", "YY###XXXXXXXXYY", ".Ziua..As.ckKZ.", // y15
             ".Z......s....Z.", ".Z......Y....Z.", "YZ...........ZY", ".Z.j.........Z.", ".Z.j.........Z.", ".Z...........Z.",
             "YYXXXXX.", ".YDDDY..", ".lTTTF..", ".l...Y..", "........", "....t..."},
            {"...............", "...............", "...............", ".Y...Y...Y...Y.", "YY###oGGooGGoYY", "<o#aa...s....o>", // y16
             ".G.!....s....G.", ".o......Y....o.", "Yo...........oY", "<o.P.........o>", ".G.P.........G.", ".o...........o.",
             "YYoGGoo.", ".YrdbY..", "........", ".....Y..", "........", "........"},
            {"...............", "...............", "...............", ".Y...Y...Y...Y.", "YY###oGGooGGoYY", "<o###........o>", // y17
             ".GUUU........G.", ".o......Y....o.", "Yo..L.....L..oY", "<o...........o>", ".G...........G.", ".o...........o.",
             "YYoGGooo", ".Y...Y..", "........", ".....YL.", "........", "........"},
            {"...............", "...............", "...............", ".qqqqqqqqqqqqq.", "ZYXXXXXXXXXXXYZ", "ZZRHO....ooooZZ", // y18
             "ZZ.......ooooZZ", "ZZ.......ooooZZ", "ZZXXXXXXXXXXXZZ", "ZZ......ZooooZZ", "ZZ......ZooooZZ", "ZZ......ZooooZZ",
             "ZYXXXXXX", ".nnnzZnn", "....zZ..", "....zXXX", "........", "........"}
    };

    private final Agent agent = new Agent("Atlas", "Atlas");
    private final String scene = System.getProperty("olympus.test.labCase", "single");
    // Bot10's logged position is one block south of bot7's. Only the fence receipt and block vary.
    private final boolean westOnly = scene.equals("westOnly");
    private final boolean missingFence = westOnly || scene.equals("bot10Gap");
    private final boolean paired = missingFence || scene.equals("bot10Fence");
    private final boolean cleanup = paired || scene.equals("eastCleanup");
    private final int budget = cleanup ? Math.clamp(Integer.getInteger("olympus.test.labTicks", 2600), 2400, 2700)
            : Integer.getInteger("olympus.test.labTicks", 1800);
    private final boolean north = scene.equals("northReturn");
    // Bot7's last recorded failed position. In range of the cell, but on its north side.
    private final boolean east = cleanup || scene.equals("eastReturn");
    private final BlockPos arrival = north ? ORIGIN.offset(21, 15, 5) : east ? ORIGIN.offset(25, 15, paired ? 15 : 14) : START;
    private final boolean trampled = north || scene.equals("trampled");
    private final boolean run = switch (scene) {
        case "single", "trampled", "northReturn", "eastReturn", "eastCleanup", "bot10Fence", "bot10Gap", "westOnly" -> false;
        case "northRun" -> true;
        default -> throw new IllegalArgumentException("Use single, northRun, trampled, northReturn, eastReturn, eastCleanup, bot10Fence, bot10Gap or westOnly");
    };
    private final List<BlockPos> gaps = trampled ? List.of() : run ? List.of(EAVE.west(2), EAVE.west(), EAVE) : List.of(EAVE);
    private final Set<BlockPos> placed = new HashSet<>();
    private final BlockState want = SiteStage.state(STAIR);
    private Tasks tasks;
    private SchematicBuild build;
    private int ticks, start;
    private Vec3 placedFrom;
    private int tilled = -1, planted = -1;
    private Skill worker, lastChild;
    private Object lastJob;
    private int deferred, tillJobs, sowJobs, trips;
    private int bedIndex = -1, samples;
    private SiteWays sampled;
    private final Map<Integer, BlockPos> owedSpruce = new HashMap<>();
    private int eaveIndex = -1, eaveJobs;
    private int westAttempts;
    private final Map<BlockPos, Integer> supports = new HashMap<>();
    private static final List<BlockPos> BEAMS = List.of(EAVE.below(), EAVE.north());
    private int fenceIndex = -1, lastKnown = -1, gardenWalks;
    private BlockPos lastHeading;
    private ClickLook lastLook;
    private Skill lastLeg;
    private boolean legEnded;
    private final Set<BlockPos> posts = new HashSet<>();
    private BlockPos support;
    private int soilBefore = -1, minedBefore, damage, descent = -1;

    @Override public int limit() { return cleanup ? 2800 : budget + 1000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            command.accept("spawn Atlas");
            server.tickRateManager().setTickRate(80);
            tasks = StockProbe.tasks();
            return false;
        }
        var p = SiteStage.player(server, agent);
        if (p == null) return false;
        var level = server.overworld();
        if (start == 0) {
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            setup(server, p);
            start = ticks + 30;
        }
        checkBeds(level);
        if (ticks < start) return false;
        check(p.level() == level && Survival.allowed(agent, p) && p.isAlive(), "Lost survival builder");
        if (ticks == start) {
            if (trampled) {
                check(p.onGround() && p.blockPosition().equals(arrival) && Protection.permits(p, BED)
                        && Protection.permits(p, BED.above()), "Invalid start or bed permission");
                if (north) check(!p.isWithinBlockInteractionRange(BED, 0) && level.getBlockState(arrival.below()).is(Blocks.GRASS_BLOCK)
                        && p.getInventory().countItem(Items.WOODEN_HOE) == 1 && p.getInventory().countItem(Items.WHEAT_SEEDS) == 1,
                        "Invalid north return or kit");
                // Damage the recorded plot only in the fixture, before the first worker scan.
                level.setBlock(BED.above(), Blocks.AIR.defaultBlockState(), 18);
                level.setBlock(BED, Blocks.DIRT.defaultBlockState(), 18);
                check(level.getBlockState(BED).is(Blocks.DIRT) && level.getBlockState(BED.above()).isAir(),
                        "Expected bare dirt under the stale receipt");
            } else if (east) {
                if (paired) {
                    damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
                    if (westOnly) check(BEAMS.stream().allMatch(at -> level.getBlockState(at).isAir())
                            && level.getBlockState(EAVE.above()).isAir() && level.getBlockState(EAVE.south()).isAir()
                            && p.getInventory().countItem(Items.SPRUCE_LOG) == 0,
                            "West-only setup needs five empty neighbors and no supplied beams");
                    check(level.getBlockState(arrival).isAir() && level.getBlockState(arrival.above()).isAir()
                            && level.getBlockState(EAVE.west()) == want && level.getBlockState(EAVE.east()).isAir()
                            && (missingFence ? level.getBlockState(FENCE).isAir() : level.getBlockState(FENCE).is(Blocks.SPRUCE_FENCE))
                            && p.getInventory().countItem(Items.SPRUCE_FENCE) == 0 && p.getInventory().countItem(Items.DIRT) == 0,
                            "Invalid bot10 setup before assignment " + scene);
                }
                check(p.onGround() && p.blockPosition().equals(arrival) && level.getBlockState(arrival.below()).is(Blocks.COBBLESTONE)
                        && Protection.permits(p, EAVE) && level.getBlockState(EAVE).isAir()
                        && p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS) == 19, "Invalid east return or stair stock");
                var terrain = new NavigationTerrain(p, false).onFoot().surfaceTrip();
                Olympus.LOG.info("LAB_EAST_START head={} footing={} south={}", level.getBlockState(arrival.above()),
                        terrain.at(new NavigationRoute.Cell(arrival.getX(), arrival.getZ())),
                        terrain.at(new NavigationRoute.Cell(arrival.getX(), arrival.getZ() + 1)));
            } else check(p.onGround() && p.blockPosition().equals(START) && !p.isWithinBlockInteractionRange(EAVE, 0)
                    && Protection.permits(p, EAVE) && level.getBlockState(EAVE).isAir(), "Invalid porch start or target");
            if (run) for (var gap : gaps)
                check(Protection.permits(p, gap) && level.getBlockState(gap).isAir()
                        && level.getBlockState(gap.north()).is(Blocks.SPRUCE_LOG), "Missing beam or blocked gap at " + gap);
            worker = build.member(agent);
            tasks.start(agent, p, UUID.randomUUID(), worker, build::finished);
            if (paired) Olympus.LOG.info("LAB_BOT10_START case={} from={} fence={} owedSpruce={} supports={}", scene,
                    arrival.subtract(ORIGIN), level.getBlockState(FENCE), owedSpruce.size(), westOnly ? 1 : supports.size());
        }
        if (trampled) return repair(level, p);
        int used = p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE_STAIRS);
        var feet = p.position().subtract(Vec3.atLowerCornerOf(ORIGIN));
        if (east) return eastReturn(level, p, feet, used);
        if (run) {
            check(level.getBlockState(EAVE.east()).isAir(), "Unexpected east spruce stair");
            for (var gap : gaps) {
                var state = level.getBlockState(gap);
                if (state.isAir() && !placed.contains(gap)) continue;
                check(state == want, "Wrong or lost stair at " + gap);
                if (placed.add(gap)) {
                    check(!p.blockPosition().equals(START) && used == placed.size(), "Unpaid stair at " + gap);
                    placedFrom = feet;
                    Olympus.LOG.info("LAB_EAVE_CLICK ticks={} cell={} feet={} state={} used={}", ticks - start,
                            gap.subtract(ORIGIN).toShortString(), feet, state, used);
                }
            }
            check(used == placed.size() && used + p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS) == gaps.size(),
                    "Stair payment disagrees with the drawing");
        } else if (used > 0 && placedFrom == null) {
            placedFrom = feet;
            Olympus.LOG.info("LAB_EAVE_CLICK ticks={} feet={} state={} used={}", ticks - start, feet, level.getBlockState(EAVE), used);
            check(!p.blockPosition().equals(START) && level.getBlockState(EAVE) == want, "Wrong stair from " + feet);
        }
        int age = ticks - start;
        if (!build.built() && age < budget) {
            if (age > 0 && age % 300 == 0) Olympus.LOG.info("LAB_EAVE_PROGRESS ticks={} feet={} left={} crew={}",
                    age, feet, build.open(5), build.actions());
            return false;
        }
        Olympus.LOG.info("LAB_RESULT case={} ticks={} built={} verified={}/{} left={} used={} placedFrom={} state={} beds=8 crew={} {} {}",
                run ? "wrenstepNorthRun" : "wrenstepEave", age, build.built(), build.verified(), build.total(), build.open(5), used, placedFrom,
                level.getBlockState(EAVE), build.actions(), build.stats().line(ORIGIN), SchematicPlace.stats.line());
        check(build.built() && build.verified() == build.total() && build.outstandingTemporary() == 0, "Unfinished eave");
        check(placedFrom != null && used == gaps.size() && build.stats().paid() == gaps.size() && level.getBlockState(EAVE) == want
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLED_DEEPSLATE_STAIRS) == 0
                && p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS) == 0, "Wrong payment or stair state");
        return true;
    }

    // Only the single east eave failure was located in the log. Both spruce logs are
    // fixture assumptions. The seven unpaid spruce stairs stay in the real order.
    private boolean eastReturn(ServerLevel level, EntityPlayerMPFake p, Vec3 feet, int used) {
        int age = ticks - start;
        BitSet done = field(SchematicBuild.class, build, "done");
        BitSet paid = field(SchematicBuild.class, build, "paidHere");
        if (westOnly) {
            for (var at : BEAMS) check(level.getBlockState(at).isAir() && !done.get(supports.get(at)) && !paid.get(supports.get(at)),
                    "Filled or credited missing spruce log at " + at);
        } else check(level.getBlockState(EAVE.below()).is(Blocks.SPRUCE_LOG) && level.getBlockState(EAVE.north()).is(Blocks.SPRUCE_LOG),
                    "Missing assumed eave logs");
        for (var gap : owedSpruce.entrySet())
            check(!done.get(gap.getKey()) && !paid.get(gap.getKey()) && level.getBlockState(gap.getValue()).isAir(),
                    "Filled or credited an unpaid spruce stair at " + gap.getValue());
        int left = p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS);
        var state = level.getBlockState(EAVE);
        check(used <= 1 && left + used == 19 && (used == 0 ? state.isAir() : state == want)
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLED_DEEPSLATE_STAIRS) == 0, "Wrong stair or payment at " + feet);
        boolean click = used == 1 && placedFrom == null;
        if (click) {
            check(!arrival.equals(p.blockPosition()), "No move away from the failed stance");
            if (westOnly) check(level.getBlockState(EAVE.above()).isAir() && level.getBlockState(EAVE.south()).isAir()
                    && done.get(supports.get(EAVE.west())) && !paid.get(supports.get(EAVE.west())),
                    "Click needed a different support");
            placedFrom = feet;
            Olympus.LOG.info("LAB_EAVE_CLICK ticks={} feet={} state={} used={} retained={}", age, feet, state, used, left);
        }
        if (paired) observeFence(level, p, age, click, done, paid);
        observeLook(age, feet);
        observeEast(age, p, feet, click, done);
        boolean ready = !cleanup || reclaimed(level, p, age, feet, click);
        int expected = westOnly ? 145 : missingFence ? 147 : 148;
        if (age < budget && (!ready || build.verified() != expected || !done.get(eaveIndex) || build.outstandingTemporary() != 0)) return false;
        Olympus.LOG.info("LAB_RESULT case={} ticks={} built={} verified={}/{} due={} used={} retained={} placedFrom={} jobs={} beds=8 crew={} {}",
                paired ? scene : cleanup ? "wrenstepEastCleanup" : "wrenstepEastReturn", age, build.built(), build.verified(), build.total(),
                build.due(), used, left, placedFrom, eaveJobs,
                build.actions(), build.stats().line(ORIGIN));
        if (westOnly && placedFrom == null) {
            int[] missing = field(SchematicBuild.class, build, "missing");
            String stop = missing[eaveIndex] > 0 ? "mandatory prerequisite missing"
                    : westAttempts > 0 || eaveJobs > 0 ? "attempted but no legal click completed"
                    : "never selected, inspect lower-course wait and supply work";
            throw new AssertionError("West-only eave " + stop + ", jobs=" + eaveJobs + ", target misses=" + westAttempts);
        }
        if (paired) check(placedFrom != null, "No eave click in " + scene + ", jobs=" + eaveJobs + ", garden walks=" + gardenWalks);
        check(ready, "East cleanup stalled at " + feet + " after click from " + placedFrom + ", descent=" + descent);
        var due = westOnly ? Map.of("spruce_stairs", 7, "spruce_fence", 1, "spruce_log", 2)
                : missingFence ? Map.of("spruce_stairs", 7, "spruce_fence", 1) : Map.of("spruce_stairs", 7);
        check(!build.built() && build.total() == 155 && build.verified() == expected && build.due().equals(due)
                && build.outstandingTemporary() == 0 && done.get(eaveIndex) && paid.get(eaveIndex) && build.stats().paid() == 1
                && placedFrom != null && used == 1 && left == 18 && state == want, "Expected only the east eave paid with " + due + " due");
        return true;
    }

    // Compare cached crew observations to the fixture separately. No extra survey, path or click requests.
    private void observeFence(ServerLevel level, EntityPlayerMPFake p, int age, boolean click, BitSet done, BitSet paid) {
        check(p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage && !p.isInLiquid() && !p.isOnFire(),
                "Unsafe bot10 approach or descent " + p.position());
        check(level.getBlockState(EAVE.west()) == want && !paid.get(fenceIndex)
                        && (missingFence ? !done.get(fenceIndex) && level.getBlockState(FENCE).isAir()
                                : level.getBlockState(FENCE).is(Blocks.SPRUCE_FENCE)),
                "Lost west support or changed entrance marker at " + age);
        SchematicSight sight = field(SchematicBuild.class, build, "sight");
        if (sight == null) return;
        int known = 0;
        for (var entry : supports.entrySet()) if (done.get(entry.getValue()) && sight.known(entry.getKey())) known++;
        Skill child = field(worker.getClass(), worker, "child");
        boolean look = child instanceof ClickLook && child != lastLook;
        if (look && field(ClickLook.class, child, "walk") instanceof JobSteps steps
                && steps.name().equals("approaching the garden steps")) gardenWalks++;
        int sample = known * 4 + (sight.known(FENCE) ? 2 : 0) + (done.get(fenceIndex) ? 1 : 0);
        if (sample != lastKnown || look || click || age == budget)
            Olympus.LOG.info("LAB_BOT10_VIEW case={} ticks={} knownSupports={}/{} below={} north={} west={} fenceKnown={} fenceDone={} "
                            + "fenceClaimed={} gardenWalks={} click={} feet={} action={}", scene, age, known, westOnly ? 1 : 3,
                    sight.known(EAVE.below()), sight.known(EAVE.north()), sight.known(EAVE.west()), sight.known(FENCE),
                    done.get(fenceIndex), tasks.claims().inUse(p, FENCE), gardenWalks, click, p.blockPosition().subtract(ORIGIN), worker.detail());
        lastKnown = sample;
    }

    // outstandingTemporary() excludes the worker's own pillars. Follow every dirt
    // placement from the first lift, including the earlier survey column.
    private boolean reclaimed(ServerLevel level, EntityPlayerMPFake p, int age, Vec3 feet, boolean click) {
        var stats = p.getStats();
        int up = build.stats().scaffoldUp(), down = build.stats().scaffoldDown();
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.DIRT);
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT);
        int used = stats.getValue(Stats.ITEM_USED, Items.DIRT);
        int held = p.getInventory().countItem(Items.DIRT);
        var pillars = build.pillars();
        if (up > 0 && soilBefore < 0) {
            soilBefore = picked;
            minedBefore = mined;
        }
        for (var at : pillars) if (posts.add(at))
            check(level.getBlockState(at).is(Blocks.DIRT), "Unexpected pillar material at " + at);
        var below = p.blockPosition().below();
        if (click && (!paired || pillars.contains(below))) {
            check(pillars.contains(below) && level.getBlockState(below).is(Blocks.DIRT),
                    "Cleanup case requires a paid click from a pillar at " + feet);
            support = below;
            damage = stats.getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
        }
        if (placedFrom == null) return false;
        check(stats.getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage && !p.isInLiquid() && !p.isOnFire(),
                "Unsafe descent at " + feet);
        Skill child = field(worker.getClass(), worker, "child");
        boolean descending = child instanceof SchematicBuild.SchematicPillar pillar && pillar.down;
        if (descent < 0 && descending && below.equals(support) && pillars.contains(support)) descent = age;
        boolean landed = p.onGround() && (paired ? feet.y >= 13 && feet.y <= 15 : feet.y == 13) && (support == null || feet.y < placedFrom.y)
                && level.getBlockState(below).isFaceSturdy(level, below, net.minecraft.core.Direction.UP);
        int dropped = stats.getValue(Stats.ITEM_DROPPED, Items.DIRT);
        boolean free = pillars.isEmpty() && posts.stream().allMatch(at -> level.getBlockState(at).isAir()
                && !tasks.claims().inUse(p, at));
        // The paired scenes can also pay from a legal ground stance without ever making a pillar.
        boolean soil = paired && soilBefore < 0 ? used == 0 && held == picked
                : mined - minedBefore == used && picked - soilBefore == used && held == soilBefore;
        boolean clear = (support == null || descent >= 0) && landed && !(child instanceof SchematicBuild.SchematicPillar)
                && free && build.outstandingTemporary() == 0 && up == down && up == used
                && soil && dropped == 0;
        if (click || age == descent || age % 100 == 0 || age == budget || clear)
            Olympus.LOG.info("LAB_EAST_CLEANUP ticks={} feet={} post={} descent={} landed={} scaffold={}/{} active={} temp={} "
                            + "sitesFree={} dirtBefore={} used={} mined={} recovered={} held={} dropped={} clear={} child={} crew={}",
                    age, feet, support == null ? "-" : support.subtract(ORIGIN), descent, landed, up, down, pillars.size(), build.outstandingTemporary(),
                    free, soilBefore, used, mined - minedBefore, picked - Math.max(0, soilBefore), held, dropped, clear,
                    child == null ? "-" : child.detail(), build.actions());
        return clear;
    }

    // A ClickLook counts as LOOK even while its nested walk moves. Its "there"
    // flag also covers a failed walk, so keep the outgoing leg's actual detail.
    private void observeLook(int age, Vec3 feet) {
        Skill child = field(worker.getClass(), worker, "child");
        var look = child instanceof ClickLook active ? active : null;
        if (lastLook != null && lastLook != look) reportLook(age, feet, lastLook, "exit");
        if (look != null) {
            Skill walk = field(ClickLook.class, look, "walk");
            Skill leg = walk instanceof JobSteps ? field(JobSteps.class, walk, "current") : walk;
            boolean ended = field(ClickLook.class, look, "there");
            if (look != lastLook || leg != lastLeg || ended != legEnded || age % 40 == 0)
                reportLook(age, feet, look, look != lastLook ? "start" : ended ? "scan" : "walk");
            lastLeg = leg;
            legEnded = ended;
        } else lastLeg = null;
        lastLook = look;
    }

    private void reportLook(int age, Vec3 feet, ClickLook look, String phase) {
        Skill walk = field(ClickLook.class, look, "walk");
        List<?> dark = field(ClickLook.class, look, "dark");
        Olympus.LOG.info("LAB_EAST_LOOK ticks={} phase={} feet={} elapsed={} dark={} there={} previous={} route={}",
                age, phase, feet, field(ClickLook.class, look, "ticks"), dark.size(), field(ClickLook.class, look, "there"),
                lastLeg == null ? "-" : lastLeg.detail(), walk.detail());
    }

    // Observe the worker's existing search. A cut-off sample after assignment does not
    // establish which selector ran. Never start a search or an aim from this probe.
    private void observeEast(int age, EntityPlayerMPFake p, Vec3 feet, boolean click, BitSet done) {
        var type = worker.getClass();
        Object job = field(type, worker, "job");
        BlockPos target = job == null ? null : field(job.getClass(), job, "pos");
        BlockPos heading = field(type, worker, "heading");
        SiteWays reach = field(type, worker, "reach");
        int misses = build.stats().deferrals();
        if (job != lastJob && EAVE.equals(target)) eaveJobs++;
        String trigger = click ? "click" : misses != deferred ? "defer" : job != lastJob ? job == null ? "release" : "select"
                : !java.util.Objects.equals(heading, lastHeading) ? "heading" : reach != sampled && samples < 2 ? "scan"
                : age == budget ? "limit" : age % 300 == 0 ? "progress" : null;
        if (trigger == null) return;
        if (reach != sampled) samples++;
        sampled = reach;
        lastJob = job;
        lastHeading = heading;
        deferred = misses;
        var here = p.blockPosition();
        int now = p.level().getServer().getTickCount();
        BitSet busy = field(SchematicBuild.class, build, "busy");
        BitSet parked = field(SchematicBuild.class, build, "parked");
        int[] beneath = field(SchematicBuild.class, build, "beneath");
        int lower = beneath[eaveIndex];
        if (westOnly) {
            // ready() can start or refresh a shortage timer. Sample only decisions already made by the builder.
            int[] missing = field(SchematicBuild.class, build, "missing");
            int[] tries = field(SchematicBuild.class, build, "tries");
            int[] facesDue = field(SchematicBuild.class, build, "facesDue");
            byte[] faces = field(SchematicBuild.class, build, "faces");
            CrewLack lack = field(SchematicBuild.class, build, "lack");
            Map<String, ?> lacks = field(CrewLack.class, lack, "lacks");
            var log = lacks.get("spruce_log");
            westAttempts = tries[eaveIndex];
            Olympus.LOG.info("LAB_WEST_ONLY ticks={} missingDeps={} openLowerCourse={} belowMisses={} logShortage={} now={} "
                            + "cachedFace={} busy={} parked={} jobs={} targetMisses={} action={}", age, missing[eaveIndex],
                    lower >= 0 && !done.get(lower), tries[supports.get(EAVE.below())], log, now,
                    facesDue[eaveIndex] == 0 ? "unchecked" : Byte.toString(faces[eaveIndex]),
                    busy.get(eaveIndex), parked.get(eaveIndex), eaveJobs, westAttempts, worker.detail());
        }
        List<?> stances = field(type, worker, "stances");
        SchematicPlace.Aim aim = field(type, worker, "aim");
        try {
            var cut = type.getDeclaredMethod("cutOff", BlockPos.class, BlockPos.class, int.class);
            cut.setAccessible(true);
            Object ready = "-";
            // No lower-course check, expired park or adjacent worker can change state here.
            if (!westOnly && reach != null && arrival.equals(here) && !parked.get(eaveIndex) && !busy.get(eaveIndex)
                    && (lower < 0 || done.get(lower))) {
                var test = SchematicBuild.class.getDeclaredMethod("ready", int.class, int.class);
                test.setAccessible(true);
                ready = test.invoke(build, eaveIndex, now);
            }
            Olympus.LOG.info("LAB_EAST ticks={} trigger={} feet={} atFloor={} places={} near={} cutOff={} ready={} busy={} parked={} job={} jobs={} heading={} stance={} stances={} closest={} deferred={} action={}",
                    age, trigger, feet, build.atSiteFloor(here), reach == null ? 0 : reach.places(),
                    reach == null ? "-" : reach.near(EAVE.getX(), EAVE.getY(), EAVE.getZ()), cut.invoke(worker, EAVE, here, now),
                    ready, busy.get(eaveIndex), parked.get(eaveIndex), target == null ? "-" : target.subtract(ORIGIN).toShortString(),
                    eaveJobs, heading == null ? "-" : heading.subtract(ORIGIN).toShortString(),
                    aim == null ? "-" : aim.stance().subtract(ORIGIN).toShortString(), stances == null ? 0 : stances.size(),
                    field(type, worker, "closest"), misses, worker.detail());
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private boolean repair(ServerLevel level, EntityPlayerMPFake p) {
        int age = ticks - start;
        int hoes = p.getStats().getValue(Stats.ITEM_USED, Items.WOODEN_HOE);
        int seeds = p.getStats().getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS);
        var feet = p.position().subtract(Vec3.atLowerCornerOf(ORIGIN));
        var soil = level.getBlockState(BED);
        var crop = level.getBlockState(BED.above());
        if (north) {
            if (samples < 2 && arrival.equals(p.blockPosition())) sampleNorth(age, level.getServer().getTickCount());
            observeNorth(age, feet);
        }
        if (tilled < 0 && soil.is(Blocks.FARMLAND)) {
            check(hoes == 1 && !p.blockPosition().equals(arrival), "No paid till away from the start");
            tilled = age;
            Olympus.LOG.info("LAB_TILL ticks={} feet={} soil={}", age, feet, soil);
        }
        if (planted < 0 && crop.is(Blocks.WHEAT)) {
            check(tilled >= 0 && seeds == 1, "Wheat appeared without tilling and sowing");
            planted = age;
            Olympus.LOG.info("LAB_SOW ticks={} feet={} crop={}", age, feet, crop);
        }
        if (!build.built() && age < budget) {
            if (age > 0 && age % 300 == 0) Olympus.LOG.info("LAB_BED_PROGRESS ticks={} feet={} soil={} crop={} left={} crew={}",
                    age, feet, soil, crop, build.open(5), build.actions());
            return false;
        }
        if (north) cleanupState(p);
        Olympus.LOG.info("LAB_RESULT case={} ticks={} built={} verified={}/{} left={} tilled={} planted={} hoes={} seeds={} crew={} {}",
                north ? "wrenstepNorthReturn" : "wrenstepTrampled", age, build.built(), build.verified(), build.total(),
                build.open(5), tilled, planted, hoes, seeds, build.actions(), build.stats().line(ORIGIN));
        check(build.built() && build.verified() == (north ? 148 : 155) && build.stats().paid() == 2 && build.outstandingTemporary() == 0
                && tilled >= 0 && planted > tilled && soil.is(Blocks.FARMLAND) && crop.is(Blocks.WHEAT), "Unrepaired plot");
        var pack = p.getInventory();
        check(hoes == 1 && seeds == 1 && pack.countItem(Items.WHEAT_SEEDS) == 0 && pack.countItem(Items.WOODEN_HOE) == 1
                && pack.getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.WOODEN_HOE) && s.getDamageValue() == 1)
                && p.getStats().getValue(Stats.ITEM_USED, Items.DIRT) == 0
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT) == 0
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.WHEAT) == 0, "Wrong tool, seed or soil payment");
        return true;
    }

    // "Waiting for scaffold cleanup" also covers the final review and room survey.
    private void cleanupState(EntityPlayerMPFake p) {
        SchematicPlan plan = field(SchematicBuild.class, build, "plan");
        Set<BlockPos> scaffold = field(SchematicBuild.class, build, "scaffold");
        java.util.Collection<?> unseen = field(SchematicBuild.class, build, "unseen");
        Olympus.LOG.info("LAB_NORTH_CLEAN temporary={} scaffold={} reviewed={} snowChecks={} indoor={} unseen={} dead={} dirtUsed={} dirtMined={}",
                build.outstandingTemporary(), scaffold.size(), field(SchematicBuild.class, build, "reviewed"),
                field(SchematicBuild.class, build, "finalSnowChecks"), plan.indoorAir.length, unseen.size(),
                field(SchematicBuild.class, build, "dead"), p.getStats().getValue(Stats.ITEM_USED, Items.DIRT),
                p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT));
    }

    // Only sample a fresh station search at the start. Never run ready() on a parked
    // tile (it can clear an expired park), or one with a lower dependency or a nearby body.
    private void sampleNorth(int age, int now) {
        SiteWays reach = field(worker.getClass(), worker, "reach");
        if (reach == null || reach == sampled) return;
        sampled = reach;
        samples++;
        BitSet parked = field(SchematicBuild.class, build, "parked");
        BitSet busy = field(SchematicBuild.class, build, "busy");
        int[] beneath = field(SchematicBuild.class, build, "beneath");
        int[] missing = field(SchematicBuild.class, build, "missing");
        check(bedIndex >= 0 && beneath[bedIndex] < 0 && arrival.getY() > BED.getY(), "Unexpected north bed support");
        try {
            var ready = SchematicBuild.class.getDeclaredMethod("ready", int.class, int.class);
            var cut = worker.getClass().getDeclaredMethod("cutOff", BlockPos.class, BlockPos.class, int.class);
            ready.setAccessible(true);
            cut.setAccessible(true);
            Olympus.LOG.info("LAB_NORTH_REACH ticks={} ready={} busy={} parked={} missing={} places={} whole={} near={} cutOff={}",
                    age, parked.get(bedIndex) ? "parked" : ready.invoke(build, bedIndex, now), busy.get(bedIndex),
                    parked.get(bedIndex), missing[bedIndex], reach.places(), reach.whole(),
                    reach.near(BED.getX(), BED.getY(), BED.getZ()), cut.invoke(worker, BED, arrival, now));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    // Count observed assignments by identity, not time spent on a job or a walk within it.
    private void observeNorth(int age, Vec3 feet) {
        Object job = field(worker.getClass(), worker, "job");
        Skill child = field(worker.getClass(), worker, "child");
        boolean dispatch = child != lastChild && (child instanceof MaterialTrip || child instanceof SiteErrand);
        if (dispatch) trips++;
        if (job != null && job != lastJob) {
            BlockPos pos = field(job.getClass(), job, "pos");
            if (BED.equals(pos)) tillJobs++;
            if (BED.above().equals(pos)) sowJobs++;
        }
        var stats = build.stats();
        if (age == 0 || age == budget || build.built() || job != lastJob || dispatch || deferred != stats.deferrals())
            Olympus.LOG.info("LAB_NORTH ticks={} feet={} tillJobs={} sowJobs={} trips={} deferred={} cells={} reasons={} crew={} child={}",
                    age, feet, tillJobs, sowJobs, trips, stats.deferrals(), stats.cells(ORIGIN, 3), stats.reasons(3), build.actions(),
                    child == null ? "-" : child.detail());
        lastJob = job;
        lastChild = child;
        deferred = stats.deferrals();
    }

    private void checkBeds(ServerLevel level) {
        for (int x = 21; x <= 24; x++) for (int z = 20; z <= 21; z++) {
            var bed = ORIGIN.offset(x, 13, z);
            if (trampled && ticks > start && planted < 0 && bed.equals(BED)) continue;
            check(level.getBlockState(bed).is(Blocks.FARMLAND) && level.getBlockState(bed.above()).is(Blocks.WHEAT),
                    "Damaged planted bed at " + bed);
        }
    }

    static SchematicFile.Model drawing(boolean run) {
        // Keep the real dimensions and grade for the worker's inset survey. Leave the rest unspecified.
        var cells = new short[37 * 26 * 29];
        Arrays.fill(cells, (short) -1);
        var palette = new ArrayList<>(List.of("minecraft:air"));
        int count = 0;
        for (int y = 13; y <= 19; y++) for (int z = 17; z <= 22; z++) for (int x = 19; x <= 25; x++) {
            String state = "minecraft:" + block(LAYERS[y - 13][z - 17].charAt(x - 19));
            // All spruce stairs were outstanding. Exclude them from this smaller order
            // so neither a receipt nor a click can rely on the missing east stair.
            if (run && state.startsWith("minecraft:spruce_stairs[")) continue;
            if (!palette.contains(state)) palette.add(state);
            int entry = palette.indexOf(state);
            cells[(y * 29 + z) * 37 + x] = (short) entry;
            if (entry != 0) count++;
        }
        return new SchematicFile.Model("schem", 37, 26, 29, palette, cells, count, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1).withSections(null, 13);
    }

    private static void northApproach(ServerLevel level) {
        var states = new HashMap<Character, BlockState>();
        int placed = 0;
        for (int y = 0; y < NORTH.length; y++) for (int z = 0; z < NORTH[y].length; z++) {
            var row = NORTH[y][z];
            for (int x = 0; x < row.length(); x++) {
                char key = row.charAt(x);
                if (key == '.') continue;
                var at = ORIGIN.offset(11 + x, 13 + y, 5 + z);
                level.getChunkAt(at);
                var state = states.computeIfAbsent(key, k -> SiteStage.state(block(k)));
                check(level.getBlockState(at).isAir() && level.setBlock(at, state, 18), "Blocked north approach at " + at);
                placed++;
            }
        }
        check(placed == 691, "Incomplete north approach");
    }

    private void setup(MinecraftServer server, EntityPlayerMPFake p) {
        var level = server.overworld();
        level.getChunkAt(arrival);
        if (north || east) northApproach(level);
        for (int z = 17; z <= 22; z++) for (int x = 19; x <= 25; x++)
            check(level.getBlockState(ORIGIN.offset(x, 12, z)).is(Blocks.GRASS_BLOCK), "Expected flat yard");
        var model = drawing(run || north);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-Eave.schem", model, recipes, Map.of(),
                (x, y, z) -> y == 12 && x >= 19 && x <= 25 && z >= 17 && z <= 22 ? Blocks.GRASS_BLOCK.defaultBlockState() : null);
        var done = new BitSet();
        for (int i = 0; i < plan.targets.size(); i++) {
            var target = plan.targets.get(i);
            var pos = ORIGIN.offset(target.x(), target.y(), target.z());
            if (paired) {
                if (BEAMS.contains(pos) || pos.equals(EAVE.west())) supports.put(pos, i);
                if (westOnly && BEAMS.contains(pos)) {
                    check(plan.state(target).is(Blocks.SPRUCE_LOG), "Unexpected beam in the drawing at " + pos);
                    continue;
                }
                if (pos.equals(FENCE)) {
                    check(plan.state(target).is(Blocks.SPRUCE_FENCE), "Wrong entrance marker");
                    fenceIndex = i;
                    if (missingFence) continue;
                }
            }
            if (north && pos.equals(BED)) bedIndex = i;
            if (east && plan.state(target).is(Blocks.SPRUCE_STAIRS)) {
                owedSpruce.put(i, pos);
                continue;
            }
            if (gaps.contains(pos)) {
                check(plan.state(target) == want, "Wrong drawing target");
                if (east) eaveIndex = i;
                continue;
            }
            level.setBlock(pos, plan.state(target), 18);
            done.set(i);
        }
        int total = run || north ? 148 : 155;
        if (paired) check(fenceIndex >= 0 && done.get(fenceIndex) != missingFence && supports.size() == 3
                && done.get(supports.get(EAVE.west())) && BEAMS.stream().allMatch(at -> done.get(supports.get(at)) != westOnly),
                "Bad bot10 support or entrance receipt");
        if (east) check(eaveIndex >= 0 && owedSpruce.size() == 7 && owedSpruce.containsValue(EAVE.east()), "Incomplete east eave gaps");
        if (westOnly) check(Arrays.stream(plan.deps[eaveIndex]).allMatch(done::get)
                && NearbyWork.serves(want, net.minecraft.core.Direction.WEST),
                "West-only layout has an unpaid mandatory prerequisite or no usable west face");
        check(model.specified() == total && plan.targets.size() == total
                        && done.cardinality() == total - gaps.size() - owedSpruce.size() - (missingFence ? 1 : 0) - (westOnly ? 2 : 0),
                "Incomplete drawing slice");
        if (run) check(plan.report.unsupported() == 0 && plan.report.impossible() == 0
                && plan.temps.stream().allMatch(temp -> done.get(temp.forTarget())), "Run needs an extra support");
        var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ(),
                model.width(), model.height(), model.length(), plan.targets.size(), SchematicArchive.encode(done), List.of(), false, true);
        build = new SchematicBuild(plan, ORIGIN, List.of(agent), tasks, new SchematicArchive(Path.of("eave-probe.json")), recipes, receipt);
        tasks.claims().reserveYard(build, build.area());
        p.getInventory().clearContent();
        if (trampled) {
            p.getInventory().setItem(0, new ItemStack(Items.WOODEN_HOE));
            p.getInventory().setItem(1, new ItemStack(Items.WHEAT_SEEDS));
        } else p.getInventory().setItem(0, new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS, east ? 19 : gaps.size()));
        SiteStage.put(p, arrival);
    }

    private static String block(char key) {
        return switch (key) {
            case '.' -> "air";
            case '#' -> "cobblestone";
            case 'm' -> "mossy_cobblestone";
            case 'g' -> "grass_block";
            case 'a' -> "andesite";
            case 'f' -> "farmland[moisture=0]";
            case 'p' -> "dirt_path";
            case 'o' -> "oak_planks";
            case 's' -> "spruce_planks";
            case 'F' -> "spruce_fence";
            case 'C' -> "composter";
            case 'w' -> "wheat[age=0]";
            case 'b' -> "cornflower";
            case 'd' -> "oxeye_daisy";
            case 'r' -> "poppy";
            case 'S' -> "cobblestone_stairs[facing=north]";
            case 'Y' -> "spruce_log[axis=y]";
            case 'X' -> "spruce_log[axis=x]";
            case 'Z' -> "spruce_log[axis=z]";
            case 'E' -> "spruce_stairs[facing=east,half=top]";
            case 'W' -> "spruce_stairs[facing=west]";
            case 'N' -> "spruce_stairs[facing=north]";
            case 'D' -> "coarse_dirt";
            case 'T' -> "spruce_trapdoor[facing=south,half=bottom,open=true]";
            case 't' -> "torch";
            case 'G' -> "glass_pane";
            case 'L' -> "lantern[hanging=true]";
            case 'n' -> STAIR;
            case 'v' -> "cobbled_deepslate_stairs[facing=west]";
            case 'e' -> "cobbled_deepslate_stairs[facing=east,half=top]";
            case 'B' -> "stone_bricks";
            case 'l' -> "oak_leaves[distance=7,persistent=true,waterlogged=false]";
            case 'h' -> "short_grass";
            case 'i' -> "smoker[facing=south,lit=false]";
            case 'u' -> "furnace[facing=south,lit=false]";
            case 'A' -> "barrel[facing=south,open=false]";
            case 'c' -> "chest[facing=south,type=single,waterlogged=false]";
            case 'k' -> "crafting_table";
            case 'K' -> "stonecutter[facing=south]";
            case 'j' -> "oak_fence[east=false,north=false,south=false,waterlogged=false,west=false]";
            case '<' -> "spruce_trapdoor[facing=west,half=bottom,open=true,powered=false,waterlogged=false]";
            case '>' -> "spruce_trapdoor[facing=east,half=bottom,open=true,powered=false,waterlogged=false]";
            case '!' -> "wall_torch[facing=south]";
            case 'P' -> "oak_pressure_plate[powered=false]";
            case 'U' -> "cobblestone_stairs[facing=north,half=top,shape=straight,waterlogged=false]";
            case 'q' -> "cobbled_deepslate_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]";
            case 'R' -> "cobblestone_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]";
            case 'H' -> "bricks";
            case 'O' -> "cobblestone_stairs[facing=west,half=bottom,shape=straight,waterlogged=false]";
            case 'z' -> "cobbled_deepslate_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]";
            default -> throw new IllegalArgumentException("Unknown eave block " + key);
        };
    }
}
