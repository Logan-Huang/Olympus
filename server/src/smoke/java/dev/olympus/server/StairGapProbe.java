package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable graded yard. Either builder may pay for the lower row. Neither gets a scripted job or handoff.
 * -PlabCase=sealed isolates the upper terrace above a drop with no safe route around either end. */
public final class StairGapProbe implements SiteLab {
    private static final String ITEM = "cobbled_deepslate_stairs";
    private static final String STATE = "minecraft:" + ITEM + "[facing=south,half=bottom,shape=straight,waterlogged=false]";
    private static final int DUE = 19, STOCK = 20, LENGTH = 41, RISE = 16, LIMIT = 3600;
    private static final boolean SEALED = "sealed".equals(System.getProperty("olympus.test.labCase"));
    private static final int CREST = 18, APRON = 6, SOAK = 1000;
    private static final BlockPos ORIGIN = new BlockPos(200, SiteStage.FLOOR, 144);
    private static final BlockPos ROW = ORIGIN.south(LENGTH - 1);
    private final Builder lower = new Builder("Atlas", ORIGIN.offset(16, 0, 37), 8f, 16);
    private final Builder upper = new Builder("Hermes", ORIGIN.offset(2, RISE, 1), 6.55f, 11);
    private final List<Builder> pair = List.of(lower, upper);
    private final List<Agent> crew = List.of(lower.agent, upper.agent);
    private Tasks tasks;
    private SchematicBuild site;
    private BlockState stair;
    private int row = -RISE, settled, age, paid, firstPaid;
    private int atEdge, firstSurvey, refusal, checks, consecutive, lastCheck, deadline, longestWait;
    private SchematicRoute.Cell lastEdge;
    private boolean seenGap;

    @Override public int limit() { return LIMIT + 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (row == -RISE) {
            if (!SiteStage.here(server, crew)) return false;
            for (var agent : crew) command.accept("mode " + agent.alias() + " manual");
        }
        if (row < LENGTH) {
            terrain(server.overworld(), row++);
            return false;
        }
        if (settled++ == 0) {
            stage(server);
            return false;
        }
        if (settled < 35) return false;
        if (age == 0) {
            check(site.verified() == 0 && standing(server.overworld()) == 0 && site.due().equals(Map.of(ITEM, DUE)),
                    "Expected exactly 19 unplaced stairs");
            for (var b : pair) b.start();
            Olympus.LOG.info("STAIR_GAP_START low={} high={} away={}/{} rally={} stock={} due={}", lower.start,
                    upper.start, site.away(lower.start), site.away(upper.start), site.rally(), upper.held(), site.due());
            age++;
            return false;
        }
        for (var b : pair) b.sample();
        if (SEALED) return sealed(server);
        int used = lower.used() + upper.used(), held = lower.held() + upper.held();
        int verified = site.verified();
        check(used + held <= STOCK && verified <= used && site.stats().paid() <= used, "Unpaid stair or extra stock");
        if (paid != site.stats().paid()) {
            paid = site.stats().paid();
            if (firstPaid == 0) firstPaid = age;
            Olympus.LOG.info("STAIR_GAP_PAID age={} paid={} verified={} used={}/{} held={}/{} at={}/{}", age, paid,
                    verified, lower.used(), upper.used(), lower.held(), upper.held(), lower.feet(), upper.feet());
        }
        if (age % 400 == 0 || age == lower.firstWait) {
            Olympus.LOG.info("STAIR_GAP_WATCH age={} low={} high={} deferrals={} work={}",
                    age, lower.summary(), upper.summary(), site.stats().reasons(4), site.actions());
            gates(server.getTickCount());
        }
        if (age < LIMIT && verified < DUE && (lower.running() || upper.running())) {
            age++;
            return false;
        }
        int actual = standing(server.overworld());
        Olympus.LOG.info("LAB_RESULT stair-gap age={} firstPaid={} paid={} verified={} standing={} held={} used={} "
                        + "low={} high={} deferrals={} work={}", age, firstPaid, paid, verified, actual, held, used,
                lower.summary(), upper.summary(), site.stats().reasons(4), site.actions());
        check(actual == DUE && verified == DUE && paid == DUE && used == DUE && held == STOCK - DUE,
                "Unsettled stair debt at " + age + " " + site.stats().line(ORIGIN));
        return true;
    }

    // Test setup only. The default has tapered sides and a full-width flight of single steps.
    private void terrain(ServerLevel level, int z) {
        for (int x = -RISE; x < DUE + RISE; x++) {
            var at = ORIGIN.offset(x, 0, z);
            int side = Math.max(0, Math.max(-x, x - DUE + 1));
            int height = Math.min(RISE - side, Math.clamp(34 - z, 0, RISE + Math.min(0, z)));
            // Vertical sides on all four edges, with eight empty columns before the lower flight.
            if (SEALED && z <= CREST + 8) height = z >= -APRON && z <= CREST && side <= APRON ? RISE : 0;
            if (z == LENGTH - 1 && side == 0) level.setBlock(at.below(), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            for (int y = 0; y < height; y++) level.setBlock(at.above(y), Blocks.STONE_BRICKS.defaultBlockState(), 2);
        }
    }

    // Observe the real survey's admitted attempts. Never invoke begin() or reveal the gap to the crew.
    private boolean sealed(MinecraftServer server) {
        int now = server.getTickCount();
        var feet = upper.feet();
        int x = feet.getX() - ORIGIN.getX(), z = feet.getZ() - ORIGIN.getZ();
        check(x >= -APRON && x < DUE + APRON && z >= -APRON && z <= CREST && feet.getY() >= upper.start.getY(),
                "Left the isolated terrace at " + age + " " + upper.summary());
        var job = upper.read("job");
        check(job == null || (int) field(job, "target") < 0, "Holder claimed an unreachable stair at " + age);
        check(upper.held() == STOCK && lower.held() == 0 && upper.used() + lower.used() == 0
                        && upper.requests + lower.requests == 0 && !((Map<?, ?>) field(site, "passes")).containsKey(ITEM)
                        && site.verified() == 0 && site.stats().paid() == 0, "Unreachable stock moved or credited at " + age);
        if (firstSurvey == 0 && upper.read("stairLeg") != null) firstSurvey = age;
        if (refusal == 0 && lower.remaining("closed", CrewGift.pair(upper.p, ITEM), now) > 0) refusal = age;
        if (z == CREST && upper.p.onGround() && feet.getY() == upper.start.getY()) {
            var sight = (SchematicSight) field(site, "sight");
            var gap = feet.south();
            if (atEdge == 0) {
                var level = server.overworld();
                check(level.getBlockState(feet.below()).is(Blocks.STONE_BRICKS)
                                && level.getBlockState(gap.below()).isAir() && level.getBlockState(gap.below(2)).isAir(),
                        "Invalid sealed edge at " + feet);
                atEdge = age;
            }
            seenGap |= sight.known(gap.below()) && sight.known(gap.below(2));
            var survey = upper.read("stairSurvey");
            var last = (SchematicRoute.Cell) field(survey, "last");
            int next = (int) field(survey, "next");
            if (last != null && last.z() == feet.getZ() && last.x() == feet.getX() && next != deadline) {
                consecutive = last.equals(lastEdge) ? consecutive + 1 : 1;
                if (consecutive > 1) {
                    check(now >= deadline && (consecutive <= 3 || age - lastCheck >= 300),
                            "Repeated survey before backoff elapsed");
                    longestWait = Math.max(longestWait, age - lastCheck);
                }
                lastEdge = last;
                lastCheck = age;
                deadline = next;
                checks++;
                Olympus.LOG.info("STAIR_GAP_EDGE age={} feet={} attempt={} retryLeft={} seenGap={}",
                        age, feet, checks, next - now, seenGap);
            }
        } else lastEdge = null;
        boolean observed = atEdge > 0 && age - atEdge >= SOAK && refusal > 0;
        if (!observed && age < LIMIT && upper.running() && lower.running()) {
            age++;
            return false;
        }
        int actual = standing(server.overworld());
        Olympus.LOG.info("LAB_RESULT stair-gap-sealed age={} survey={} edge={} gapSeen={} checks={} longestWait={} "
                        + "refused={} standing={} paid={} verified={} low={} high={}", age, firstSurvey, atEdge,
                seenGap, checks, longestWait, refusal, actual, site.stats().paid(), site.verified(), lower.summary(), upper.summary());
        check(observed && firstSurvey > 0 && firstSurvey < atEdge && upper.running() && lower.running()
                        && seenGap && checks >= 2 && longestWait >= 300 && actual == 0 && site.due().equals(Map.of(ITEM, DUE)),
                "Missing approach, witnessed refusal or sustained backoff at the sealed edge");
        return true;
    }

    private void stage(MinecraftServer server) {
        var cells = new short[DUE * LENGTH * (RISE + 1)];
        Arrays.fill(cells, (short) -1);
        Arrays.fill(cells, (LENGTH - 1) * DUE, LENGTH * DUE, (short) 0);
        var model = new SchematicFile.Model("schem", DUE, RISE + 1, LENGTH, List.of(STATE), cells,
                DUE, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1, null, 13);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-Stair-Gap.schem", model, recipes, Map.of());
        check(plan.targets.size() == DUE && plan.report.unsupported() == 0 && plan.report.impossible() == 0,
                "Invalid supported stair row");
        stair = SiteStage.state(STATE);
        site = new SchematicBuild(plan, ORIGIN, crew, tasks, new SchematicArchive(Path.of("stair-gap.json")), recipes, null);
        tasks.claims().reserveYard(site, site.area());
        for (var b : pair) {
            b.p = SiteStage.player(server, b.agent);
            SiteStage.put(b.p, b.start);
            SiteStage.kit(b.p, b == upper ? Map.of(ITEM, STOCK) : Map.of("cobblestone", 3, "dirt", 7));
            b.p.setHealth(b.hp);
            b.p.getFoodData().setFoodLevel(b.food);
            b.p.getFoodData().setSaturation(0);
        }
    }

    /** Fixture observer only. Never pass a read of the target row into a worker. */
    private int standing(ServerLevel level) {
        int n = 0;
        for (int x = 0; x < DUE; x++) {
            var at = ROW.east(x);
            check(level.isLoaded(at) && level.getBlockState(at.below()).is(Blocks.STONE_BRICKS), "Missing support " + at);
            var state = level.getBlockState(at);
            check(state.isAir() || state.equals(stair), "Wrong stair at " + at + " " + state);
            if (!state.isAir()) n++;
        }
        return n;
    }

    // Only cached observations. Do not call ready (can unpark work), repeat a search or cast new rays.
    private void gates(int now) {
        var sight = (SchematicSight) field(site, "sight");
        int crest = 0;
        for (int x = 0; x < DUE; x++) {
            var feet = ORIGIN.offset(x, RISE, 18);
            if (sight.known(feet.below()) && sight.known(feet) && sight.known(feet.above())) crest++;
        }
        Olympus.LOG.info("STAIR_GAP_GATES age={} busy={} parked={} unmet={} crestSeen={} low={} high={}", age,
                ((BitSet) field(site, "busy")).cardinality(), ((BitSet) field(site, "parked")).cardinality(),
                Arrays.stream((int[]) field(site, "missing")).filter(n -> n > 0).count(), crest,
                lower.gates(now, upper), upper.gates(now, lower));
    }

    private static Object field(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private final class Builder {
        final Agent agent;
        final BlockPos start;
        final float hp;
        final int food;
        EntityPlayerMPFake p;
        Skill worker, route;
        CrewGift gift;
        int usedBefore, pickupBefore, minedBefore, madeBefore, damageBefore, minY, maxY;
        int requests, failed, received, waitSamples, firstWait, walks, handStart, handStock, donorStock;
        int paused, firstLevel;

        Builder(String name, BlockPos start, float hp, int food) {
            agent = new Agent(name, name);
            this.start = start;
            this.hp = hp;
            this.food = food;
        }

        void start() {
            check(start.equals(feet()) && p.onGround() && !p.isInLiquid() && Protection.permits(p, start)
                    && p.getHealth() == hp && p.getFoodData().getFoodLevel() == food && site.away(start) <= CrewStock.YARD
                    && held() == (this == upper ? STOCK : 0), "Invalid starting hand " + agent);
            minY = maxY = start.getY();
            usedBefore = uses();
            pickupBefore = pickups();
            madeBefore = p.getStats().getValue(Stats.ITEM_CRAFTED, Items.COBBLED_DEEPSLATE_STAIRS);
            minedBefore = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLED_DEEPSLATE_STAIRS);
            damageBefore = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
            worker = site.member(agent);
            tasks.start(agent, p, UUID.randomUUID(), worker, site::finished);
        }

        void sample() {
            var stats = p.getStats();
            check(p.isAlive() && Survival.allowed(agent, p) && p.getHealth() >= hp
                    && stats.getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damageBefore
                    && stats.getValue(Stats.ITEM_CRAFTED, Items.COBBLED_DEEPSLATE_STAIRS) == madeBefore
                    && stats.getValue(Stats.BLOCK_MINED, Blocks.COBBLED_DEEPSLATE_STAIRS) == minedBefore,
                    "Damage, recraft or removed stair " + summary());
            if (p.onGround()) {
                minY = Math.min(minY, feet().getY());
                maxY = Math.max(maxY, feet().getY());
                if (firstLevel == 0 && Math.abs(feet().getY() - start.getY()) >= RISE - 1) {
                    firstLevel = age;
                    Olympus.LOG.info("STAIR_GAP_LEVEL age={} agent={} at={} held={}", age, agent.alias(), feet(), held());
                }
            }
            if (running() && !tasks.assigned(agent, worker)) paused++;
            var child = (Skill) read("child");
            if (child != route && (moving(child) || moving(route))) {
                if (moving(child)) walks++;
                if (walks <= 8 || walks % 20 == 0)
                    Olympus.LOG.info("STAIR_GAP_ROUTE age={} agent={} at={} previous={} next={} reason={}", age,
                            agent.alias(), feet(), route == null ? "-" : route.detail(),
                            child == null ? "-" : child.detail(), read("reason"));
            }
            route = child;
            if (tasks.assigned(agent, worker) && child == null && worker.detail().endsWith("waiting for " + ITEM + " from whoever has it")) {
                if (firstWait == 0) {
                    firstWait = age;
                    Olympus.LOG.info("STAIR_GAP_WAIT age={} agent={} low={} high={} stock={}/{}", age, agent.alias(),
                            lower.feet(), upper.feet(), lower.held(), upper.held());
                }
                waitSamples++;
            }
            var taking = (CrewGift) read("taking");
            var donor = this == upper ? lower : upper;
            if (gift != null && gift.ended() != 0) {
                int delta = pickups() - handStart;
                if (gift.failed()) failed++;
                else {
                    check(delta > 0 && held() + used() == handStock + delta
                            && donor.held() + donor.used() == donorStock - delta, "Unbalanced transfer " + agent);
                    received += delta;
                }
                Olympus.LOG.info("STAIR_GAP_HAND age={} agent={} failed={} pickup={} held={}", age, agent.alias(),
                        gift.failed(), delta, held());
                gift = null;
            }
            if (taking != null && taking != gift && taking.ended() == 0 && taking.item().equals(ITEM)) {
                check(gift == null && taking.recipient() == p, "Unexpected overlapping handoff");
                gift = taking;
                requests++;
                handStart = pickups();
                handStock = held() + used();
                donorStock = donor.held() + donor.used();
                Olympus.LOG.info("STAIR_GAP_ASK age={} agent={} at={} pair={}", age, agent.alias(), feet(), gift.pair());
            }
        }

        private Object read(String name) { return field(worker, name); }

        private String gates(int now, Builder donor) {
            var ways = (SiteWays) read("reach");
            int near = 0;
            if (ways != null) for (int x = 0; x < DUE; x++)
                if (ways.near(ROW.getX() + x, ROW.getY(), ROW.getZ())) near++;
            var here = feet();
            return agent.alias() + " job=" + (read("job") != null) + " waitTurn=" + read("waitTurn")
                    + " shunnedLeft=" + remaining("shunned", ITEM, now)
                    + " pairClosedLeft=" + remaining("closed", CrewGift.pair(donor.p, ITEM), now)
                    + (ways == null ? " reach=none" : " places=" + ways.places() + " whole=" + ways.whole()
                    + " self=" + (ways.to(here.getX(), here.getY(), here.getZ()) != null)
                    + " reachLeft=" + Math.max(0, (int) read("reachUntil") - now) + " nearRow=" + near);
        }

        private int remaining(String name, String key, int now) {
            var until = ((Map<?, ?>) read(name)).get(key);
            return until == null ? 0 : Math.max(0, (int) until - now);
        }

        private boolean moving(Skill step) {
            return step instanceof Walk || step != null && switch (step.getClass().getSimpleName()) {
                case "Follow", "Hop" -> true;
                default -> false;
            };
        }

        boolean running() { return tasks.job(agent) == worker; }
        BlockPos feet() { return p.blockPosition(); }
        int held() { return p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS); }
        int uses() { return p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE_STAIRS); }
        int used() { return uses() - usedBefore; }
        int pickups() { return p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.COBBLED_DEEPSLATE_STAIRS); }
        String summary() {
            return agent.alias() + " at=" + feet().toShortString() + " y=" + minY + ".." + maxY + " hp=" + p.getHealth()
                    + " held=" + held() + " used=" + used() + " pickup=" + (pickups() - pickupBefore)
                    + " firstWait=" + firstWait + " waitSamples=" + waitSamples + " requests=" + requests
                    + " failed=" + failed + " received=" + received + " walks=" + walks + " otherLevel=" + firstLevel
                    + " paused=" + paused + " running=" + running();
        }
    }
}
