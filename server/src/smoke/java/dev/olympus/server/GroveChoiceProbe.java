package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Measure the first bearing separately from the first real spruce receipt. */
public final class GroveChoiceProbe implements SiteLab {
    private static final BlockPos HOME = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final BlockPos SPRUCE = HOME.south(15).east(2), BIRCH = HOME.north(17);
    private static final BlockPos SCREEN = HOME.south(7).east();
    private static final BlockPos BOUGH = HOME.south(13).above();
    private static final BlockPos FIRST = HOME.south(12).east(3), NEXT = HOME.east(16).south(4);
    private static final BlockPos STUMP = HOME.west(128).south(2);
    private final String scene = System.getProperty("olympus.test.labCase", "competing");
    private final boolean preloaded = scene.equals("nextBirch");
    private final boolean second = preloaded || scene.equals("next") || scene.equals("nextOnly");
    private final boolean competing = switch (scene) {
        case "competing", "next", "nextBirch" -> true;
        case "control", "nextOnly" -> false;
        default -> throw new IllegalArgumentException("Use -PlabCase=competing, control, next, nextOnly or nextBirch");
    };
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private MaterialTrip trip;
    private Tasks.Completion end;
    private Gather gather;
    private int randomSpeed, staged, departed, children, overlap, decision, walked, moved, mined, pickup;
    private GroveChart.Crown spruce, birch;
    private BlockPos hint;
    private Vec3 origin, bearing, last;
    private double travel;
    private String first;
    private GroveChart.Crown other;
    private BlockPos newLeaf, cutAt;
    private Vec3 vantage, nextBearing;
    private int rescan, seen, secondDecision, secondWalk, secondMove;
    private String selected;
    private Gather preparation;
    private Tasks.Completion prepared;
    private int setupTick, birchBreaks;
    private boolean cleanBreak;

    @Override public int limit() { return preloaded ? 7300 : 6800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, agent);
        if (p == null && staged == 0 && setupTick == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(agent, p), "Lost survival scout");
        int now = server.getTickCount();
        if (staged == 0) {
            if (setupTick == 0) {
                if (!p.onGround()) return false;
                check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                        && tasks.claims().sites().isEmpty() && p.getInventory().isEmpty(), "Expected a fresh SiteLab");
                server.tickRateManager().setTickRate(180);
                setupTick = now;
            }
            if (preloaded && !prepareBirch(p, now - setupTick)) return false;
            // During setup only, allow scheduled leaf updates to propagate before random decay.
            randomSpeed = p.level().getGameRules().get(GameRules.RANDOM_TICK_SPEED);
            p.level().getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
            stage(p);
            staged = now;
            return false;
        }
        if (preloaded) check(retained(p), "Lost birch payment or took extra birch at tick " + now);
        if (trip == null) {
            if (now - staged > 480) throw new AssertionError("Missing departure chart or first sight line " + crowns());
            if (now - staged < 120 || !p.onGround()) return false;
            spruce = crown(second ? FIRST.west() : SPRUCE);
            birch = crown(BIRCH);
            if (second) other = crown(NEXT);
            if (spruce == null || competing && birch == null || second && other == null) return false;
            check(crowns().size() == (competing ? 2 : 1) + (second ? 1 : 0)
                    && spruce.leaves() == (second ? 8 : 25) && (!second || other.leaves() == 25)
                    && (!competing || birch.leaves() == 100 && birch.logs() == 0), "Unexpected map " + crowns());
            check(p.blockPosition().equals(HOME) && startingPack(p), "Unexpected departure inventory or stance");
            // Check the full first OutcropSight.near ray without publishing a sighting or seeding the survey.
            var ray = Vec3.directionFromRotation(0, 0).normalize().scale(Sight.VIEW);
            if (!Sight.hits(Sight.ray(p, p.getEyePosition().add(ray)), BOUGH)) return false;
            p.level().getGameRules().set(GameRules.RANDOM_TICK_SPEED, randomSpeed, server);
            departed = now;
            last = p.position();
            // Same fallback across both scenes, perpendicular to the two crowns.
            int occupied = 15 ^ (1 << Direction.EAST.get2DDataValue());
            trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 46, HOME.offset(-2, 0, -2), HOME.offset(2, 3, 2), occupied);
            check(trip.heading() == Direction.EAST, "Unexpected departure bearing");
            if (preloaded) check((int) field(MaterialTrip.class, trip, "start") == 0, "Birch counted as spruce");
            tasks.start(agent, p, id, trip, result -> end = result);
            return false;
        }
        int age = now - departed;
        travel += p.position().subtract(last).horizontalDistance();
        last = p.position();
        if (children == 0 && travel > .001)
            throw new AssertionError("Moved before spruce handoff at " + last + " " + evidence(age) + " task=" + trip.detail());
        Skill child = field(MaterialTrip.class, trip, "child");
        if (child instanceof Gather current) {
            if (current != gather) {
                gather = current;
                children++;
                if (children == 1) {
                    OutcropSight.Find trigger = field(MaterialTrip.class, trip, "target");
                    check(trigger != null && trigger.pos().equals(BOUGH) && trigger.state().is(Blocks.SPRUCE_LEAVES)
                            && trigger.pos().distSqr(HOME) >= 12 * 12 && trigger.pos().distSqr(HOME) <= 16 * 16
                            && Sight.sees(p, trigger.pos())
                            && "spruce".equals(field(Gather.class, current, "species"))
                            && ((TimberCut) field(Gather.class, current, "cut")).minimum() == 46,
                            "Missing natural spruce handoff at " + trigger);
                    int distance = trigger.state().getValue(BlockStateProperties.DISTANCE);
                    Olympus.LOG.info("LAB_PROGRESS scene=groveChoice handoff={} trigger={} logDistance={} feet={}",
                            age, trigger.pos(), distance, p.position());
                    check(distance == 6 && CanopyStep.natural(trigger.state()), "Detached handoff " + trigger);
                }
            }
            if (moved == 0) observe(p, age);
            if (second && secondMove == 0) observeNext(p, age);
        }
        if (second && gather != null) check(gather == child && children == 1 && tasks.assigned(agent, trip)
                && tasks.current(agent, id) && !trip.homebound(), "Interrupted first Gather " + evidence(age));
        int cuts = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
        int paid = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
        int held = p.getInventory().countItem(Items.SPRUCE_LOG);
        if (mined == 0 && cuts > 0) {
            mined = age;
            if (second) cutAt = field(Gather.class, gather, "column");
        }
        if (pickup == 0 && paid > 0 && held > 0) pickup = age;
        if (pickup > 0 && gather != null && gather.collected() > 0) {
            check(tasks.current(agent, id) && tasks.assigned(agent, trip) && !trip.homebound()
                    && moved > 0 && mined >= moved && pickup >= mined && cuts >= paid && held == paid
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.BIRCH_LOG) == (preloaded ? 1 : 0),
                    "Unproven harvest " + evidence(age));
            // Eventual payment alone cannot distinguish the northward detour from following the visible spruce.
            check("spruceSight".equals(first), "Expected the witnessed spruce before chart dispatch " + evidence(age));
            if (second) {
                check(secondMove > secondWalk && secondMove < mined && cutAt != null
                        && (cutAt.atY(HOME.getY()).equals(FIRST) || cutAt.atY(HOME.getY()).equals(NEXT)),
                        "Missing second walk or known spruce column " + evidence(age));
                if (preloaded) Olympus.LOG.info("LAB_PROGRESS scene=nextBirch {} birchRetained={} cuts={} picked={} held={} credited={}",
                        evidence(age), p.getInventory().countItem(Items.BIRCH_LOG), cuts, paid, held, gather.collected());
                check(!"birchChart".equals(selected), "Birch displaced the new spruce sighting " + evidence(age));
            }
            Olympus.LOG.info("LAB_RESULT scene=groveChoice {} cuts={} picked={} held={} credited={}",
                    evidence(age), cuts, paid, held, gather.collected());
            return true;
        }
        if (end != null || age >= 6000 || !tasks.current(agent, id) || !tasks.assigned(agent, trip))
            throw new AssertionError("No paid spruce " + evidence(age) + " feet=" + p.position() + " task=" + trip.detail() + " end=" + end);
        return false;
    }

    // Separate smoke setup, outside the search's sight radius. One visible upright block,
    // no leaves to chart. Stage the normal scene only after this independent job has ended.
    private boolean prepareBirch(EntityPlayerMPFake p, int age) {
        check(age <= 480, "Birch setup timed out " + (preparation == null ? "before start" : preparation.detail()));
        if (age == 0) {
            check(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.BIRCH_LOG) == 0
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BIRCH_LOG) == 0, "Expected fresh birch stats");
            SiteStage.put(p, STUMP.north(2));
            p.level().setBlockAndUpdate(STUMP, Blocks.BIRCH_LOG.defaultBlockState());
            return false;
        }
        if (preparation == null) {
            if (!p.onGround()) return false;
            var hit = Sight.ray(p, Vec3.atCenterOf(STUMP), Sight.RANGE);
            check(Sight.hits(hit, STUMP) && p.level().getBlockState(STUMP).is(Blocks.BIRCH_LOG)
                    && Protection.permits(p, STUMP) && p.isWithinBlockInteractionRange(STUMP, 0)
                    && p.getInventory().isEmpty() && crowns().isEmpty(), "Invalid isolated birch setup");
            preparation = new Gather(tasks.claims(), 1, hit.getBlockPos()).ofWood("birch");
            PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, entity) -> {
                if (player != p || !state.is(Blocks.BIRCH_LOG)) return true;
                birchBreaks++;
                var aim = p.getEyePosition().add(p.getViewVector(1).scale(Math.min(4.5, p.blockInteractionRange())));
                cleanBreak = prepared == null && tasks.assigned(agent, preparation) && STUMP.equals(pos)
                        && p.onGround() && Protection.permits(p, pos) && p.isWithinBlockInteractionRange(pos, 0)
                        && Sight.hits(Sight.ray(p, aim, Sight.RANGE), pos);
                return true;
            });
            tasks.start(agent, p, UUID.randomUUID(), preparation, result -> prepared = result);
            return false;
        }
        if (prepared == null) return false;
        check(prepared.status().equals("succeeded") && preparation.collected() == 1 && retained(p) && startingPack(p)
                && tasks.activeCount() == 0 && !tasks.claims().inUse(p, STUMP) && crowns().isEmpty()
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG) == 0
                && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG) == 0,
                "Unverified birch payment " + prepared + " breaks=" + birchBreaks + " clean=" + cleanBreak);
        Olympus.LOG.info("LAB_PROGRESS scene=nextBirch prepTicks={} stump={} birchMined=1 picked=1 held=1 credited=1 chart=empty",
                age, STUMP);
        return true;
    }

    private boolean retained(EntityPlayerMPFake p) {
        return cleanBreak && birchBreaks == 1 && p.getInventory().countItem(Items.BIRCH_LOG) == 1
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.BIRCH_LOG) == 1
                && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BIRCH_LOG) == 1;
    }

    private boolean startingPack(EntityPlayerMPFake p) {
        var pack = p.getInventory();
        if (!preloaded) return pack.isEmpty();
        int count = 0;
        for (int i = 0; i < pack.getContainerSize(); i++) count += pack.getItem(i).getCount();
        return count == 1 && pack.countItem(Items.BIRCH_LOG) == 1;
    }

    // Arrange only disposable geometry. AgentManager's normal surface sampler must create the marks.
    private void stage(EntityPlayerMPFake p) {
        SiteStage.put(p, HOME);
        var level = p.level();
        if (second) stageNext(p);
        else {
            for (int i = 0; i < 3; i++)
                level.setBlockAndUpdate(SCREEN.above(i), (i == 2 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
            // The narrow outcrop screens all four logs. The western tip remains visible at eye height.
            tree(p, SPRUCE, false);
        }
        // Four connected canopies on one other tile. The lane between stems stays dry and clear.
        if (competing) for (int x : new int[]{-2, 3}) for (int z : new int[]{-2, 3})
            tree(p, BIRCH.offset(x, 0, z), true);
    }

    private static void stageNext(EntityPlayerMPFake p) {
        var level = p.level();
        // Leave the south lane clear. Both viewpoints face the same rock in front of the first stem.
        // The near east spur masks the next crown at departure. A shorter one screens its stem later.
        var rock = Blocks.STONE.defaultBlockState();
        for (int y = 0; y < 5; y++) {
            for (int x = 1; x <= 3; x++) level.setBlockAndUpdate(HOME.offset(x, y, 10), rock);
            for (int z = 0; z <= 3; z++) level.setBlockAndUpdate(HOME.offset(5, y, z), rock);
            if (y < 4) for (int z = 3; z <= 5; z++) level.setBlockAndUpdate(HOME.offset(13, y, z), rock);
        }
        // All eight canopy columns are within seven of the first south landing, so none
        // should be mistaken for the next eligible lead. The tip is six faces from wood.
        var leaf = Blocks.SPRUCE_LEAVES.defaultBlockState();
        for (int x = 0; x <= 3; x++) {
            level.setBlockAndUpdate(HOME.offset(x, 4, 13), leaf);
            level.setBlockAndUpdate(HOME.offset(x, 3, 13), leaf);
            if (x >= 2) for (int z = 11; z <= 12; z++) level.setBlockAndUpdate(HOME.offset(x, 4, z), leaf);
        }
        level.setBlockAndUpdate(BOUGH.above(), leaf);
        level.setBlockAndUpdate(BOUGH, leaf);
        for (int y = 0; y < 4; y++) level.setBlockAndUpdate(FIRST.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
        tree(p, NEXT, false);
    }

    private static void tree(EntityPlayerMPFake p, BlockPos base, boolean birch) {
        var level = p.level();
        level.getChunkAt(base);
        int height = birch ? 5 : 4;
        var log = (birch ? Blocks.BIRCH_LOG : Blocks.SPRUCE_LOG).defaultBlockState();
        var leaves = (birch ? Blocks.BIRCH_LEAVES : Blocks.SPRUCE_LEAVES).defaultBlockState();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            level.setBlockAndUpdate(base.offset(x, height, z), leaves);
        if (!birch) {
            // From the fourth log go two along Z, two west and two down.
            int side = base.equals(NEXT) ? 1 : -1;
            var tip = base.offset(-2, 1, 2 * side);
            level.setBlockAndUpdate(base.offset(0, 3, side), leaves);
            for (int x = -2; x <= 2; x++) level.setBlockAndUpdate(base.offset(x, 3, 2 * side), leaves);
            level.setBlockAndUpdate(tip.above(), leaves);
            level.setBlockAndUpdate(tip, leaves);
        }
        // Place logs last to trigger vanilla neighbor updates. Never assign leaf distances.
        for (int i = 0; i < height; i++) level.setBlockAndUpdate(base.above(i), log);
    }

    private Map<Long, GroveChart.Crown> crowns() {
        GroveChart chart = field(Claims.class, tasks.claims(), "chart");
        return field(GroveChart.class, chart, "crowns");
    }

    private GroveChart.Crown crown(BlockPos base) {
        for (var c : crowns().values()) if (c.x() == base.getX() && c.z() == base.getZ()) return c;
        return null;
    }

    private boolean ready(EntityPlayerMPFake p, GroveChart.Crown c) {
        var pos = new BlockPos(c.x(), c.y(), c.z());
        double range = p.position().subtract(Vec3.atCenterOf(pos)).horizontalDistance();
        return range >= 12 && range <= 24 && Math.abs(c.y() - p.getBlockY() - 5) <= 24
                && tasks.claims().permitted(p, c) && !tasks.claims().skipFoliage(p, pos);
    }

    private void observe(EntityPlayerMPFake p, int age) {
        check(children == 1, "First gather ended before a measurable walk");
        Scout scout = field(Gather.class, gather, "scout");
        Vec3 direction = field(Scout.class, scout, "direction");
        if (direction == null) {
            if (((Enum<?>) field(Gather.class, gather, "stage")).name().equals("SCOUT")) {
                // After Gather's scan but before Scout can rest the selected tile.
                origin = p.position();
                check(origin.distanceToSqr(Vec3.atBottomCenterOf(HOME)) < .001 && ready(p, spruce)
                        && (!competing || ready(p, birch)), "Missing simultaneous dispatch eligibility " + crowns());
                hint = freshLeaf(p, scout);
                check(!tasks.claims().skipFoliage(p, hint), "Spruce lead already cooling down " + hint);
                overlap = age;
            }
            return;
        }
        if (decision == 0) {
            check(overlap > 0 && p.position().distanceToSqr(origin) < .001 && hint.equals(freshLeaf(p, scout))
                    && !(boolean) field(Scout.class, scout, "canopy") && !(boolean) field(Scout.class, scout, "underRock"),
                    "Missing same-vantage overlap at first bearing");
            GroveChart.Crown mapped = field(Scout.class, scout, "mapped");
            check(mapped == null || mapped.equals(spruce) || competing && mapped.equals(birch), "Unexpected chart " + mapped);
            first = mapped == null ? "spruceSight" : mapped.equals(spruce) ? "spruceChart" : "birchChart";
            var target = mapped == null ? hint : new BlockPos(mapped.x(), mapped.y(), mapped.z());
            bearing = Vec3.atCenterOf(target).subtract(origin).horizontal().normalize();
            var fallback = Vec3.directionFromRotation(0, Math.floorMod(p.getUUID().hashCode(), 360));
            check(direction.dot(bearing) > .999999 && (direction.z < 0) == first.equals("birchChart")
                            && (mapped != null || direction.dot(fallback) < .99999),
                    "Bearing does not match selection " + direction + " " + first);
            decision = age;
            Olympus.LOG.info("LAB_PROGRESS scene=groveChoice competing={} overlap={} leaf={} spruce={} birch={} decision={} first={} direction={}",
                    competing, overlap, hint, spruce, birch, decision, first, direction);
        }
        if (!scout.travelling()) return;
        Vec3 start = field(Scout.class, scout, "walkStart");
        Vec3 choice = field(Scout.class, scout, "choice");
        check((int) field(Scout.class, scout, "walks") == 1 && start.distanceToSqr(origin) < .001
                && choice.subtract(start).dot(bearing) > 2, "First walk missed selected bearing " + choice);
        if (walked == 0) walked = age;
        if (p.position().subtract(start).dot(bearing) >= 2) {
            moved = age;
            Olympus.LOG.info("LAB_PROGRESS scene=groveChoice first={} walk={} to={} moved={} feet={}", first, walked, choice, moved, p.position());
        }
    }

    // Inspect the active sweep, never call Survey.timber again. With no trunk, the closest
    // visible permitted entry wins its sector and all others on the first stationary look.
    private BlockPos freshLeaf(EntityPlayerMPFake p, Scout scout) {
        Survey survey = field(Gather.class, gather, "survey");
        Map<BlockPos, Boolean> leads = field(Survey.class, survey, "leads");
        check(!leads.isEmpty() && !leads.containsValue(true), "Expected foliage only " + leads);
        var leaf = leads.keySet().stream().min(Comparator.comparingDouble(at -> p.getEyePosition().distanceToSqr(Vec3.atCenterOf(at)))).orElseThrow();
        double distance = origin.distanceTo(Vec3.atCenterOf(leaf));
        check(distance >= 12 && distance <= 16 && !scout.rejected(leaf) && Protection.permits(p, leaf)
                && !tasks.claims().building(leaf) && !tasks.claims().inYard(leaf) && Sight.sees(p, leaf),
                "No actionable spruce canopy " + leaf);
        var state = p.level().getBlockState(leaf);
        check(leaf.equals(BOUGH) && state.is(Blocks.SPRUCE_LEAVES) && CanopyStep.natural(state)
                && state.getValue(BlockStateProperties.DISTANCE) == 6, "Invalid visible bough " + leaf + " " + state);
        if (second) {
            check(leads.keySet().stream().noneMatch(GroveChoiceProbe::eastern)
                    && !Sight.sees(p, NEXT.offset(-2, 2, 2)), "Second crown present on first look " + leads);
            screened(p, FIRST);
        } else for (int y = 0; y < 4; y++) {
            var hit = Sight.throughLeaves(p, Vec3.atCenterOf(SPRUCE.above(y)));
            check(hit != null && Sight.hits(hit, SCREEN.atY(hit.getBlockPos().getY())), "Unscreened stem at " + y);
        }
        return leaf;
    }

    private static boolean eastern(BlockPos pos) {
        return Math.abs(pos.getX() - NEXT.getX()) <= 2 && Math.abs(pos.getZ() - NEXT.getZ()) <= 2;
    }

    private static void screened(EntityPlayerMPFake p, BlockPos base) {
        for (int y = 0; y < 4; y++) {
            var hit = Sight.throughLeaves(p, Vec3.atCenterOf(base.above(y)));
            check(hit != null && Sight.hits(hit, hit.getBlockPos())
                    && p.level().getBlockState(hit.getBlockPos()).is(Blocks.STONE),
                    "Lost screen in front of " + base.above(y) + " at " + p.position());
        }
    }

    // Read the active sweep both before and after the choice. Never replay Survey.timber or chart.choose.
    // With no logs and the nearest unvisited leaf eligible, it wins both its sector and the sweep.
    private BlockPos secondLeaf(EntityPlayerMPFake p, Scout scout, List<Vec3> visited) {
        Survey survey = field(Gather.class, gather, "survey");
        Map<BlockPos, Boolean> leads = field(Survey.class, survey, "leads");
        check(!leads.containsValue(true), "Unexpected direct timber " + leads);
        var leaf = leads.keySet().stream().filter(pos -> visited.stream().noneMatch(v ->
                        v.subtract(Vec3.atCenterOf(pos)).horizontalDistanceSqr() < 49))
                .min(Comparator.comparingDouble(pos -> p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos))))
                .orElseThrow(() -> new AssertionError("No fresh leaf outside visited area " + leads));
        var at = Vec3.atCenterOf(leaf);
        check(eastern(leaf) && !scout.rejected(leaf) && Protection.permits(p, leaf)
                && !tasks.claims().building(leaf) && !tasks.claims().inYard(leaf)
                && p.position().distanceTo(at) <= Sight.RANGE && origin.distanceTo(at) <= 24
                && Sight.sees(p, leaf), "Ineligible leaf " + leaf + " at " + p.position() + " leads=" + leads);
        var hint = survey.timberHint(leaf, false, p.level().getBlockState(leaf));
        check(hint != null && hint.namedCrown(), "Detached or wrong species " + leaf);
        screened(p, FIRST);
        screened(p, NEXT);
        return leaf;
    }

    private void observeNext(EntityPlayerMPFake p, int age) {
        Scout scout = field(Gather.class, gather, "scout");
        String stage = ((Enum<?>) field(Gather.class, gather, "stage")).name();
        int walks = field(Scout.class, scout, "walks");
        Set<BlockPos> skipped = field(Gather.class, gather, "skipped");
        Map<?, ?> rejected = field(Scout.class, scout, "rejected");
        check(children == 1 && gather.collected() == 0 && startingPack(p)
                && (stage.equals("SCAN") || stage.equals("SCOUT")) && skipped.isEmpty() && rejected.isEmpty()
                && (int) field(Gather.class, gather, "attempts") == 0 && walks <= 2,
                "Refusal, interruption or early acquisition " + stage + " " + evidence(age));
        if (walks == 0 || moved == 0) return;
        List<Vec3> visited = field(Scout.class, scout, "visited");
        if (rescan == 0) {
            if (!stage.equals("SCAN")) return;
            check(walks == 1 && !scout.travelling() && visited.size() == 2 && "spruceSight".equals(first)
                    && p.position().distanceTo(visited.getLast()) <= 1 && p.position().distanceTo(origin) > 5,
                    "First walk did not reach a new vantage " + visited + " " + evidence(age));
            rescan = age;
            return;
        }
        if (seen == 0) {
            if (stage.equals("SCAN")) return;
            check((int) field(Gather.class, gather, "stageTicks") == 0 && walks == 1 && visited.size() == 2
                    && Vec3.atCenterOf(hint).equals(field(Scout.class, scout, "firstCrown"))
                    && field(Scout.class, scout, "mapped") == null
                    && (int) field(Scout.class, scout, "mapTrips") == 0 && (int) field(Scout.class, scout, "nextMapCheck") <= walks
                    && ready(p, other) && (!competing || ready(p, birch)),
                    "Missing simultaneous second choice " + crowns() + " " + evidence(age));
            vantage = p.position();
            newLeaf = secondLeaf(p, scout, visited);
            check(!tasks.claims().skipFoliage(p, newLeaf), "Previously searched or dispatched tile " + newLeaf);
            seen = age;
            Olympus.LOG.info("LAB_PROGRESS scene={} rescan={} nextSight={} leaf={} feet={} visited={} other={} birch={}",
                    scene, rescan, seen, newLeaf, vantage, visited, other, birch);
            return;
        }
        if (secondDecision == 0) {
            // Scout.direction persists between walks. Require the actual first probe or a new direct walk.
            check(age == seen + 1 && stage.equals("SCOUT") && (walks == 2 || (int) field(Scout.class, scout, "probes") > 0)
                    && p.position().distanceToSqr(vantage) < .001 && newLeaf.equals(secondLeaf(p, scout, visited))
                    && !(boolean) field(Scout.class, scout, "canopy") && !(boolean) field(Scout.class, scout, "underRock")
                    && tasks.claims().permitted(p, other), "Lost second leaf or skipped tile " + evidence(age));
            GroveChart.Crown mapped = field(Scout.class, scout, "mapped");
            check(mapped == null || other.equals(mapped) || competing && birch.equals(mapped), "Unexpected mapping " + mapped);
            selected = mapped == null ? "spruceSight" : mapped.equals(other) ? "spruceChart" : "birchChart";
            var target = mapped == null ? newLeaf : new BlockPos(mapped.x(), mapped.y(), mapped.z());
            nextBearing = Vec3.atCenterOf(target).subtract(vantage).horizontal().normalize();
            Vec3 direction = field(Scout.class, scout, "direction");
            check(direction.dot(nextBearing) > .999999 && (mapped != null || direction.dot(Vec3.directionFromRotation(
                    0, Math.floorMod(p.getUUID().hashCode(), 360))) < .99999), "Unattributed bearing " + direction);
            secondDecision = age;
            Olympus.LOG.info("LAB_PROGRESS scene={} secondDecision={} selected={} direction={} leaf={} mapped={}",
                    scene, age, selected, direction, newLeaf, mapped);
        }
        if (!scout.travelling()) return;
        Vec3 start = field(Scout.class, scout, "walkStart");
        Vec3 goal = field(Scout.class, scout, "choice");
        check(walks == 2 && start.distanceToSqr(vantage) < .001 && goal.subtract(start).dot(nextBearing) > 2,
                "Missing distinct second walk " + goal);
        if (secondWalk == 0) secondWalk = age;
        if (p.position().subtract(start).dot(nextBearing) >= 2) {
            secondMove = age;
            Olympus.LOG.info("LAB_PROGRESS scene={} secondWalk={} goal={} secondMove={} feet={} selected={}",
                    scene, secondWalk, goal, secondMove, p.position(), selected);
        }
    }

    private String evidence(int age) {
        return "competing=" + competing + " overlap=" + overlap + " first=" + first + " decision=" + decision
                + " walk=" + walked + " moved=" + moved + " mined=" + mined + " pickup=" + pickup
                + " age=" + age + " children=" + children + " walkedXZ=" + travel
                + (second ? " case=" + scene + " rescan=" + rescan + " nextSight=" + seen + " leaf=" + newLeaf
                        + " secondDecision=" + secondDecision + " selected=" + selected + " secondWalk=" + secondWalk
                        + " secondMove=" + secondMove + " firstCutColumn=" + cutAt : "");
    }
}
