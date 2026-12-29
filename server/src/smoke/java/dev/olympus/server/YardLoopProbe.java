package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** One stair remains, but the only builder has nobody to make room for on either approach. */
public final class YardLoopProbe implements SiteLab {
    private static final boolean LOOKOUT = "lookout".equals(System.getProperty("olympus.test.labCase"));
    private static final int GRADE = 13, RISE = 12, WIDTH = 37, DEPTH = 29, HEIGHT = LOOKOUT ? 20 : 18;
    private static final int STOCK = LOOKOUT ? 20 : 19, SILL = LOOKOUT ? 3 : 0;
    private static final BlockPos FLOOR = new BlockPos(148, SiteStage.FLOOR + RISE, 100);
    private static final BlockPos START = FLOOR.north(25).below(RISE);
    private static final BlockPos TARGET = FLOOR.south().above(LOOKOUT ? 4 : 1);
    private static final String STAIRS = "cobbled_deepslate_stairs";
    private final Agent helper = new Agent("Atlas", "Atlas");
    private Tasks tasks;
    private SchematicBuild build;
    private Skill worker, lastChild;
    private Tasks.Completion result;
    private Vec3 previous;
    private int row = -16, settle, age, arrivals, decisions, aside, returns, quietTurns;
    private boolean deferred, approaching, low;
    private int climbed, inspected, descending, landed, earlierReturns;
    private int stairIndex = -1, height;
    private BlockPos base;
    private Dirt before;

    @Override public int limit() { return LOOKOUT ? 7000 : 5000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn " + helper.alias());
            return false;
        }
        if (row == -16) {
            if (!SiteStage.here(server, List.of(helper))) return false;
            command.accept("mode " + helper.alias() + " manual");
            command.accept("combat " + helper.alias() + " false");
            server.tickRateManager().setTickRate(100);
        }
        var p = SiteStage.player(server, helper);
        if (row <= 16) {
            grade(server.overworld(), row++);
            return false;
        }
        if (++settle == 1) {
            // A one-cell recess opens only to the north. Looking in faces south.
            for (var pos : BlockPos.betweenClosed(FLOOR.south().west(), TARGET.east().south().above()))
                if (!pos.equals(TARGET)) server.overworld().setBlock(pos, Blocks.STONE.defaultBlockState(), 18);
            SiteStage.put(p, START);
            SiteStage.kit(p, Map.of(STAIRS, STOCK, "dirt", 7, "cobblestone", 3, "cobbled_deepslate", 11));
            p.setHealth(9.4F);
            p.getFoodData().setFoodLevel(14);
        }
        if (settle < 30) return false;
        if (build == null) begin(server, p);
        return observe(p);
    }

    private static void grade(ServerLevel level, int z) {
        // Twelve ordinary steps down to the low apron two cells outside the drawing.
        for (int x = -22; x <= 22; x++) {
            var feet = FLOOR.offset(x, 0, z);
            level.getChunkAt(feet);
            int drop = Math.max(0, Math.max(Math.abs(z) - 4, Math.abs(x) - 9));
            for (int y = drop + 1; y <= RISE; y++) level.setBlock(feet.below(y), Blocks.STONE.defaultBlockState(), 18);
        }
    }

    private void begin(MinecraftServer server, EntityPlayerMPFake p) {
        var origin = FLOOR.offset(-WIDTH / 2, -GRADE - 1, -DEPTH / 2);
        var cells = new short[WIDTH * DEPTH * HEIGHT];
        Arrays.fill(cells, (short) -1);
        String stair = "minecraft:" + STAIRS + "[facing=north,half=bottom]";
        var model = new SchematicFile.Model("schem", WIDTH, HEIGHT, DEPTH,
                LOOKOUT ? List.of(stair, "minecraft:stone") : List.of(stair), cells, 1 + SILL, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1, null, GRADE);
        var cell = TARGET.subtract(origin);
        cells[model.index(cell.getX(), cell.getY(), cell.getZ())] = 0;
        // The lookout planner needs a verified course beside the top of the column.
        // Leave the actual front sill to the ordinary survey, with no seeded receipts.
        if (LOOKOUT) for (int x = -1; x <= 1; x++)
            cells[model.index(cell.getX() + x, cell.getY() - 1, cell.getZ())] = 1;
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-Yard-Loop.schem", model, recipes, Map.of());
        if (LOOKOUT) for (int i = 0; i < plan.targets.size(); i++)
            if (STAIRS.equals(plan.targets.get(i).item())) stairIndex = i;
        // The named owner is still away. Admission, survey and all selections belong to the real volunteer.
        build = new SchematicBuild(plan, origin, List.of(new Agent("Hermes", "Hermes")), tasks,
                new SchematicArchive(Path.of("yard-loop.json")), recipes, null);
        var bill = LOOKOUT ? Map.of(STAIRS, 1, "stone", SILL) : Map.of(STAIRS, 1);
        check(p.onGround() && p.blockPosition().equals(START) && p.getHealth() == 9.4F
                && !SchematicSupply.fieldReady(p) && build.away(START) == 11 && build.needsApproach(START, 0)
                && build.rally().above().equals(FLOOR) && build.due().equals(bill)
                && p.level().getBlockState(TARGET).isAir() && Protection.permits(p, TARGET), "Invalid graded start");
        tasks.claims().reserveYard(build, build.area());
        worker = build.volunteer(helper, p);
        check(worker != null && build.volunteers(helper), "Volunteer did not join");
        tasks.start(helper, p, UUID.randomUUID(), worker, end -> result = end);
    }

    private boolean observe(EntityPlayerMPFake p) {
        age++;
        check(p != null && Survival.allowed(helper, p) && p.isAlive() && p.getHealth() >= 9.4F
                && (previous == null || p.position().distanceToSqr(previous) < 1), "Unsafe movement at " + age);
        previous = p.position();
        int used = p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE_STAIRS);
        int held = p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS);
        var actual = p.level().getBlockState(TARGET);
        check(used + held == STOCK && (used == 0 && actual.isAir() && build.verified() <= SILL
                || used == 1 && actual.equals(SiteStage.state(STAIRS + "[facing=north,half=bottom]"))),
                "Unpaid or incorrect stair at " + age + " used=" + used + " held=" + held + " state=" + actual);

        Skill child = read("child");
        Skill approach = read("siteApproach");
        String reason = read("reason");
        if (LOOKOUT && landed == 0) observePillar(p, child, reason, held);
        if (arrivals > 0 && !low && p.onGround() && build.away(p.blockPosition()) > 0
                && p.getBlockY() <= START.getY() + 1) {
            low = true;
            trace("apron", p, reason, child);
        }
        if (approach != null && child == approach && !approaching) {
            approaching = true;
            trace("approach", p, reason, child);
            if (low && !LOOKOUT) check(returns < 2, "Third empty return from the apron at " + p.position());
        }
        // The way there may also end on the top steps right beside the floor, and the work begins from there.
        boolean near = p.onGround() && build.away(p.blockPosition()) <= 6 && p.getBlockY() >= FLOOR.getY() - 2;
        if (approaching && approach == null && (near || reason.equals("back at the house floor"))) {
            check(near && !p.isInLiquid(), "False graded arrival");
            if (low) returns++;
            low = approaching = false;
            arrivals++;
            trace("arrived", p, reason, child);
            if (landed > 0) check(returns - earlierReturns < 2, "Repeated empty apron circuits after the lookout at " + age);
        }
        String miss = read("lastDeferral");
        if (!deferred && miss != null && miss.startsWith("no reachable click for " + TARGET.toShortString())) {
            check(arrivals > 0 && held == STOCK, "Stair was deferred before the physical return");
            deferred = true;
            trace("deferred", p, miss, child);
        }
        // Observe the worker's own tight-room decision cadence, including a declined exit.
        int now = read("asideWait");
        if (deferred && (!LOOKOUT || landed > 0) && now != aside && now % 40 == 20 && read("job") == null) {
            decisions++;
            trace("decision", p, reason, child);
        }
        // An ended Follow settles for two ticks before the next selection. Wait for
        // real idle turns, so that the pause on a low landing cannot satisfy the test.
        if (child != null || approaching || read("job") != null) quietTurns = 0;
        else if (decisions >= 3 && now != aside) quietTurns++;
        aside = now;
        if (child != lastChild && child != null && child != approach) trace("dispatch", p, reason, child);
        lastChild = child;
        boolean paid = used == 1 && build.verified() == SILL + 1
                && build.stats().paid() == 1 + (LOOKOUT ? p.getStats().getValue(Stats.ITEM_USED, Items.STONE) : 0);
        check(result == null || result.status().equals("succeeded"), "Volunteer failed " + result);
        if (age >= limit() - 1000) throw new AssertionError("No conclusive decisions at " + p.position() + " " + worker.detail()
                + " deferrals=" + build.stats().reasons(4) + " decisions=" + decisions + " returns=" + returns
                + " climbed=" + climbed + " inspected=" + inspected + " descending=" + descending + " landed=" + landed);
        // A second real circuit fails above. Give an unpaid worker at least eight
        // decision intervals after dismantling, without counting a pause on the apron.
        if (LOOKOUT && result == null && !paid && (landed == 0 || age - landed < 320 || low || !build.atSiteFloor(p.blockPosition())))
            return false;
        if (result == null && !paid && quietTurns < 6) return false;
        check(arrivals > 0 && deferred, "No post-deferral coverage");
        if (LOOKOUT) {
            check(landed > 0 && !low && !approaching && p.onGround() && build.atSiteFloor(p.blockPosition())
                    && build.pillars().isEmpty(),
                    "Missing post-lookout coverage at " + age);
            checkSill(p, used);
            Olympus.LOG.info("LAB_YARD_LOOKOUT climbed={} inspected={} descending={} landed={} before={} after={} held={} used={}",
                    climbed, inspected, descending, landed, earlierReturns, returns - earlierReturns, held, used);
        }
        trace(paid ? "paid" : result == null ? "settled" : "released", p, reason, child);
        return true;
    }

    // A contribution can confirm existing stone. Only a paid target and an item use count as new work.
    private void checkSill(EntityPlayerMPFake p, int stairs) {
        for (int x = -1; x <= 1; x++)
            check(p.level().getBlockState(TARGET.offset(x, -1, 0)).is(Blocks.STONE), "Missing sill at offset " + x);
        BitSet paid = field(SchematicBuild.class, build, "paidHere");
        int stone = p.getStats().getValue(Stats.ITEM_USED, Items.STONE);
        check(stairIndex >= 0 && paid.get(stairIndex) == (stairs == 1) && paid.cardinality() == stone + stairs
                && build.stats().paid() == stone + stairs && build.prefilled() == SILL - stone && build.verified() == SILL + stairs,
                "Bad sill receipts, stone=" + stone + " stairs=" + stairs + " paid=" + paid + " prefilled=" + build.prefilled());
    }

    private record Dirt(int used, int mined, int held, int picked, int up, int down) {}

    private Dirt dirt(EntityPlayerMPFake p) {
        var stats = p.getStats();
        return new Dirt(stats.getValue(Stats.ITEM_USED, Items.DIRT), stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT),
                p.getInventory().countItem(Items.DIRT), stats.getValue(Stats.ITEM_PICKED_UP, Items.DIRT),
                build.stats().scaffoldUp(), build.stats().scaffoldDown());
    }

    /** Count circuits only after actually surveying from paid blocks and mining back to grade. */
    private void observePillar(EntityPlayerMPFake p, Skill child, String reason, int held) {
        if (climbed == 0 && child instanceof SchematicBuild.SchematicPillar pillar && !pillar.down
                && Boolean.TRUE.equals(read("looking"))) {
            climbed = age;
            base = p.blockPosition().immutable();
            before = dirt(p);
            trace("lookout", p, reason, child);
        }
        if (climbed == 0) return;
        if (inspected == 0 && p.onGround() && p.getBlockY() >= TARGET.getY() - 1
                && build.pillars().contains(p.blockPosition().below()) && this.<Integer>read("settle") > 0) {
            height = p.getBlockY() - base.getY();
            check(height >= 3 && p.blockPosition().equals(base.above(height)) && dirt(p).used - before.used == height,
                    "Lookout did not rise from " + base + " to " + p.blockPosition());
            for (int i = 0; i < height; i++) {
                var at = base.above(i);
                check(build.pillars().contains(at) && p.level().getBlockState(at).is(Blocks.DIRT), "Missing paid post " + at);
            }
            inspected = age;
            trace("inspect", p, reason, child);
        }
        if (inspected > 0 && descending == 0 && child instanceof SchematicBuild.SchematicPillar pillar && pillar.down) {
            descending = age;
            trace("teardown", p, reason, child);
        }
        if (descending == 0 || child instanceof SchematicBuild.SchematicPillar || !p.onGround()
                || !build.atSiteFloor(p.blockPosition()) || !build.pillars().isEmpty()) return;
        for (int i = 0; i < height; i++) {
            var at = base.above(i);
            check(p.level().getBlockState(at).isAir() && !tasks.claims().inUse(p, at), "Unreleased post " + at);
        }
        var after = dirt(p);
        Olympus.LOG.info("LAB_YARD_POST base={} height={} before={} after={} prefilled={} paid={}",
                base, height, before, after, build.prefilled(), build.stats().paid());
        check(held == STOCK && build.due().equals(Map.of(STAIRS, 1)) && after.used - before.used == height
                && after.mined - before.mined == height && after.up - before.up == height && after.down - before.down == height
                && after.held + height == before.held + after.picked - before.picked, "Unbalanced lookout at grade, due=" + build.due());
        checkSill(p, 0);
        landed = age;
        earlierReturns = returns;
        trace("landed", p, reason, child);
    }

    private <T> T read(String name) { return field(worker.getClass(), worker, name); }

    private void trace(String event, EntityPlayerMPFake p, String reason, Skill child) {
        String item = reason.startsWith("climbing down to fetch ") ? reason.substring("climbing down to fetch ".length()) : "-";
        String required = reason.equals("leaving before the door closes") || !item.equals("-") ? "false" : "unknown";
        Object goal = "-";
        if (child != null && child.getClass().getSimpleName().equals("Follow")) {
            List<SchematicRoute.Step> path = field(child.getClass(), child, "steps");
            goal = path.getLast().feet();
            if (event.equals("dispatch") && path.getLast().feet().y() <= START.getY() + 1) {
                Olympus.LOG.info("LAB_YARD_EXIT tick={} landed={} feet={} goal={} reason={} stuck={} fruitless={} held={}",
                        age, landed, p.blockPosition(), goal, reason, read("stuckDefers"), read("fruitless"),
                        p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS));
                check(!reason.equals("leaving before the door closes"),
                        "Solo builder leaving for an absent finisher at " + age + " from " + p.blockPosition() + " to " + goal);
            }
        }
        Olympus.LOG.info("LAB_YARD_LOOP tick={} event={} feet={} goal={} reason={} item={} required={} idle={} aside={}"
                        + " child={} arrivals={} decisions={} returns={} paid={}",
                age, event, p.position(), goal, reason, item, required, read("idle"), read("asideWait"),
                child == null ? "-" : child.detail(), arrivals, decisions, returns, build.stats().paid());
    }
}
