package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable comparison of two short swims that fit between the recorded dry waypoints of a wide trip. */
public final class OffsetShoreProbe implements SiteLab {
    private static final BlockPos C = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final BlockPos A = C.west(9), B = A.north(4);
    private static final List<BlockPos> FIRST_BANK = List.of(A, A.south(), A.west(), A.east(),
            A.north(), A.north().west(), A.north().east());
    private static final BlockPos SLOPE = C.offset(-5, 1, 1), RIDGE = C.offset(-11, 6, 7), HOME = RIDGE.south(16);
    private static final List<BlockPos> DOWN = List.of(RIDGE, RIDGE.east(6), SLOPE.south(5).above(5),
            SLOPE.south(4).above(4), SLOPE.south(3).above(3), SLOPE.south(2).above(2), SLOPE.south().above(),
            SLOPE, SLOPE.west(3), A.south(), A);

    private static final int LOGS = 4;
    private final String scene = System.getProperty("olympus.test.labCase", "masked");
    private final boolean loaded = scene.equals("loadedMasked") || scene.equals("loadedOpen");
    private final boolean masked = switch (scene) {
        case "masked", "loadedMasked" -> true;
        case "open", "loadedOpen" -> false;
        default -> throw new IllegalArgumentException("Choose masked, open, loadedMasked or loadedOpen");
    };
    private final Agent scout = new Agent("Atlas", "Atlas");
    private Tasks tasks;
    private SchematicBuild site;
    private MaterialTrip trip;
    private List<BlockPos> trail;
    private Tasks.Completion end;
    private Vec3 previous;
    private Walk walk;
    private BlockPos goal;
    private Object lastMiss;
    private int age, leg, wet, turned, back, misses, lastStalls, lowAir = SwimPlan.MAX_AIR;
    private int launch, harvesting, paid;
    private boolean reachedBank, changed;

    @Override public int limit() { return 5_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn Atlas");
            return false;
        }
        if (age == 0 && !SiteStage.here(server, List.of(scout))) return false;
        var p = SiteStage.player(server, scout);
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Lost survival scout");
        if (++age == 1) {
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            server.tickRateManager().setTickRate(100);
        }
        if (age <= 65) row(server.overworld(), age - 33);
        if (age == 66 && loaded) tree(server.overworld());
        if (age == 70) {
            SiteStage.put(p, HOME);
            SiteStage.kit(p, loaded ? Map.of("iron_axe", 1) : Map.of());
        }
        if (age < 90) return false;
        lowAir = Math.min(lowAir, p.getAirSupply());
        check(lowAir > SwimPlan.SAFE_FLOOR && p.getHealth() == p.getMaxHealth()
                && (harvesting != 0 || p.getInventory().countItem(Items.SPRUCE_LOG) == 0)
                && (previous == null || previous.distanceToSqr(p.position()) < 1), "Unsafe movement at " + p.position());
        if (loaded) account(p);
        previous = p.position();
        if (p.isInWater()) {
            check(Swim.deliberate(p) && (turned > 0 || leg >= DOWN.size()), "Unplanned entry at " + previous);
            if (++wet == 1) Olympus.LOG.info("OFFSET_WET tick={} back={} leg={} feet={}", age, back, leg, previous);
        }
        check(age < limit() - 50, "Offset timeout leg=" + leg + " back=" + back + " goal=" + goal + " at=" + previous);
        if (turned > 0) return returning(p);
        if (trip == null) depart(p);
        else outward(p);
        return false;
    }

    // Setup only. Raised rim, three-deep water, broad stairs and flush stepping banks.
    // Only two columns change. The lip cuts C's sight line to A but leaves B visible.
    private void row(ServerLevel level, int z) {
        for (int x = -32; x <= 32; x++) {
            var at = C.offset(x, 0, z);
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            int height = Math.abs(x) == 32 || Math.abs(z) == 32 ? 1 : -3;
            if (x >= -16 && x <= -4 && z >= 1) height = Math.min(6, z);
            if (at.equals(B) || at.equals(C) || FIRST_BANK.contains(at)) height = 0;
            if (masked && x == -6 && (z == -1 || z == 0)) height = 1;
            for (int y = Math.min(height, 0); y < Math.max(height, 0); y++)
                level.setBlock(at.above(y), (height < 0 ? Blocks.WATER : Blocks.STONE).defaultBlockState(), 2 | 16);
        }
    }

    // Loaded setup only. Extend the back of C away from both water lines for the tree and its falling drops.
    private void tree(ServerLevel level) {
        var root = C.east(2);
        var leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            level.setBlock(root.offset(x, -1, z), Blocks.DIRT.defaultBlockState(), 2 | 16);
            level.setBlock(root.offset(x, LOGS, z), leaves, 2 | 16);
        }
        for (int h = 0; h < LOGS; h++) level.setBlockAndUpdate(root.above(h), Blocks.SPRUCE_LOG.defaultBlockState());
    }

    private static SchematicFile.Model floor() {
        // The existing stone platform is the yard. Four unpaid posts surround its center at HOME.
        int area = 9 * 9;
        var cells = new short[3 * area];
        Arrays.fill(cells, area, 2 * area, (short) 1);
        for (int i : new int[]{0, 8, 72, 80}) cells[2 * area + i] = 2;
        return new SchematicFile.Model("schem", 9, 3, 9, List.of("minecraft:air", "minecraft:stone", "minecraft:spruce_log"),
                cells, area + LOGS, 0, 0, 0, 1).withSections(null, 1);
    }

    private void depart(EntityPlayerMPFake p) {
        check(dry(p) && p.blockPosition().equals(HOME), "Departure not settled");
        var corner = loaded ? HOME.offset(-4, -2, -4) : HOME.east(8).below(2);
        var model = loaded ? floor() : new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{0, 1}, 1, 0, 0, 0, 1).withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-offset.schem", model, List.of(), Map.of());
        site = new SchematicBuild(plan, corner, List.of(scout), tasks, null, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        var to = loaded ? corner.offset(8, 2, 8) : corner.above(2);
        trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", loaded ? LOGS : 46, corner, to, 0);
        trail = field(MaterialTrip.class, trip, "path");
        check(trail.equals(List.of(HOME)) && MaterialTrip.timberSite(tasks.claims(), corner) == site, "Missing graded trip");
        if (loaded) check(site.atSiteFloor(HOME) && site.arrival(C).equals(HOME) && unpaid(),
                "Missing graded spruce order " + site.due());
        start(p, new Walk(RIDGE, .25));
    }

    private void start(EntityPlayerMPFake p, Skill action) {
        end = null;
        tasks.start(scout, p, UUID.randomUUID(), action, result -> end = result);
    }

    // Controlled outbound objectives. Sample actual footfalls at the wide trip's 16-block / five-level spacing.
    private void outward(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        if (dry(p) && (trail.getLast().distSqr(feet) >= 256 || Math.abs(trail.getLast().getY() - feet.getY()) >= 5))
            trail.add(feet.immutable());
        if (end == null) return;
        if (harvesting != 0) {
            if (paid == 0) {
                Olympus.LOG.info("OFFSET_HARVEST tick={} feet={} cut={} picked={} held={} result={}", age, previous,
                        p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG),
                        p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG), p.getInventory().countItem(Items.SPRUCE_LOG), end);
                check(end.status().equals("succeeded") && p.getInventory().countItem(Items.SPRUCE_LOG) == LOGS,
                        "Harvest incomplete " + end);
                paid = age;
                start(p, new Walk(C, .2));
            } else {
                check(end.status().equals("succeeded") && dry(p) && C.equals(feet), "Did not walk back to C " + end);
                turn(p);
            }
            return;
        }
        var expected = leg < DOWN.size() ? DOWN.get(leg) : leg == DOWN.size() ? B : C;
        check(end.status().equals("succeeded") && dry(p) && feet.equals(expected)
                && (leg < DOWN.size() || wet > 0), "Outbound setup miss " + expected + " at " + previous + " " + end);
        if (leg >= DOWN.size()) Olympus.LOG.info("OFFSET_OUT tick={} landed={} wet={} lowAir={}", age, previous, wet, lowAir);
        wet = 0;
        if (++leg < DOWN.size()) start(p, new Walk(DOWN.get(leg), .25));
        else if (leg <= DOWN.size() + 1) {
            var next = leg == DOWN.size() ? B : C;
            var aim = Vec3.atBottomCenterOf(next).subtract(previous);
            var crossing = new WaterCrossing().scan(p, previous.add(aim.scale(2)), true, false, null);
            check(crossing != null && next.equals(crossing.exit()), "No observed outbound bank " + next + " from " + previous);
            if (next.equals(C)) launch = age;
            start(p, Swim.cross(crossing));
        } else if (loaded) {
            harvesting = age;
            start(p, Gather.localTree(tasks.claims(), C, "spruce"));
        } else turn(p);
    }

    private boolean unpaid() {
        return site.working(scout) && site.verified() == 0 && site.clicks() == 0 && site.due().getOrDefault("spruce_log", 0) == LOGS;
    }

    private void account(EntityPlayerMPFake p) {
        var stats = p.getStats();
        int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
        int held = p.getInventory().countItem(Items.SPRUCE_LOG);
        check(cut <= LOGS && picked <= cut && held == picked && (harvesting != 0 || cut == 0)
                && (paid == 0 || held == LOGS) && stats.getValue(Stats.ITEM_USED, Items.SPRUCE_LOG) == 0
                && stats.getValue(Stats.ITEM_DROPPED, Items.SPRUCE_LOG) == 0,
                "Spruce accounting at " + age + " cut=" + cut + " picked=" + picked + " held=" + held);
    }

    private void turn(EntityPlayerMPFake p) {
        var visible = FIRST_BANK.stream().filter(at -> at.equals(
                WaterCrossing.bank(p, at.getX(), at.getZ(), at.getY() - 1))).toList();
        var b = WaterCrossing.bank(p, B.getX(), B.getZ(), B.getY() - 1);
        Olympus.LOG.info("OFFSET_TURN tick={} masked={} feet={} visibleA={} visibleB={} trail={} stagedTurn={} sinceLaunch={} paid={}",
                age, masked, previous, visible, b, trail, !loaded, age - launch, paid);
        check(trail.equals(List.of(HOME, RIDGE, SLOPE)) && B.equals(b) && (masked ? visible.isEmpty() : visible.contains(A)),
                "Missing offset comparison geometry");
        // Only the original empty controls need a staged turn. The four picked logs meet the loaded trip's order.
        if (loaded) check(paid > harvesting && wet == 0 && unpaid(), "Invalid harvest or premature credit");
        else stageEmptyTurn();
        turned = age;
        start(p, trip);
    }

    private void stageEmptyTurn() {
        try {
            var returning = MaterialTrip.class.getDeclaredField("returning");
            returning.setAccessible(true);
            returning.setBoolean(trip, true);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private boolean returning(EntityPlayerMPFake p) {
        int stalls = field(MaterialTrip.class, trip, "stalls");
        if (stalls > lastStalls) {
            misses += stalls - lastStalls;
            Olympus.LOG.info("OFFSET_MISS tick={} walk={} goal={} at={} stalls={}", age, back, goal, previous, stalls);
        }
        lastStalls = stalls;
        Skill child = field(MaterialTrip.class, trip, "child");
        if (child instanceof Walk now && now != walk) {
            walk = now;
            var next = BlockPos.containing((Vec3) field(Walk.class, now, "goal"));
            if (goal == null) check(next.equals(SLOPE), "Unexpected first return goal " + next);
            else if (!goal.equals(next)) changed = true;
            goal = next;
            Olympus.LOG.info("OFFSET_BACK tick={} walk={} goal={} from={} misses={} trail={} sinceLaunch={} held={} step={}",
                    age, ++back, goal, previous, stalls, trail, age - launch, p.getInventory().countItem(Items.SPRUCE_LOG),
                    (Object) field(MaterialTrip.class, trip, "step"));
        }
        Map<Integer, ?> searches = field(WaterCrossing.class, null, "misses");
        var miss = searches.get(p.getId());
        if (miss != null && miss != lastMiss) {
            lastMiss = miss;
            int next = field(miss.getClass(), miss, "next");
            Olympus.LOG.info("OFFSET_SIDE tick={} walk={} missedPairIndex={} sinceLaunch={} search={}",
                    age, back, (next + 3) & 3, age - launch, miss);
        }
        if (wet > 0 && !reachedBank && dry(p) && (B.equals(p.blockPosition()) || FIRST_BANK.contains(p.blockPosition()))) {
            reachedBank = true;
            Olympus.LOG.info("OFFSET_LAND tick={} feet={} wet={} goal={}", age, previous, wet, goal);
        }
        if (end == null) return false;
        if (loaded) check(unpaid(), "Delivery cannot place the posts");
        tasks.claims().releaseYard(site);
        Olympus.LOG.info("OFFSET_RESULT masked={} ticks={} walks={} misses={} changed={} wet={} lowAir={} landed={} feet={} home={} end={}",
                masked, age - turned, back, misses, changed, wet, lowAir, reachedBank, previous, HOME, end);
        if (loaded) {
            Olympus.LOG.info("OFFSET_LOAD case={} cut={} picked={} held={} atFloor={} goal={} sinceLaunch={}", scene,
                    p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG), p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG),
                    p.getInventory().countItem(Items.SPRUCE_LOG), site.atSiteFloor(p.blockPosition()), goal, age - launch);
            check(changed && misses > 0 && reachedBank && dry(p) && site.atSiteFloor(p.blockPosition())
                    && p.getBlockY() == HOME.getY() && end.status().equals("succeeded")
                    && end.detail().equals("reached the house floor with " + LOGS + " spruce_log"),
                    "No physical spruce delivery " + end + " at " + previous);
        } else check(changed && misses > 0 && reachedBank && dry(p) && HOME.distSqr(p.blockPosition()) <= 9
                && end.status().equals("failed") && end.detail().startsWith("returned without spruce_log from "),
                "No physical empty return via changing goals " + end + " at " + previous);
        return true;
    }

    private static boolean dry(EntityPlayerMPFake p) { return p.onGround() && !p.isInLiquid(); }
}
