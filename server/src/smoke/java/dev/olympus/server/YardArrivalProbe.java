package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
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

/** Disposable SiteLab. Two volunteers reach the same graded floor on opposite sides of a rescue. */
public final class YardArrivalProbe implements SiteLab {
    private static final Agent FIRST = new Agent("Atlas", "Atlas"), NEXT = new Agent("Athena", "Athena");
    private static final BlockPos ORIGIN = new BlockPos(200, SiteStage.FLOOR - 1, 200);
    private static final BlockPos WEST = ORIGIN.offset(-11, 1, 1), EAST = ORIGIN.offset(23, 1, 1);
    // This 11-wide yard rallies at x=5. Keep the outside loss within 32 of that meeting point.
    private static final BlockPos BLAST = ORIGIN.offset(-27, 0, 1), GLASS = ORIGIN.offset(8, 1, 1);
    private static final int AREA = 11 * 3;
    private static final BlockPos ADJACENT = GLASS.south();
    private final String scenario = System.getProperty("olympus.test.labCase", "funded");
    private final boolean pair = scenario.equals("pair");
    private final boolean funded = switch (scenario) {
        case "funded", "pair" -> true;
        case "empty" -> false;
        default -> throw new IllegalArgumentException("Use funded, empty or pair");
    };
    private Tasks tasks;
    private HoleWatch holes;
    private SchematicArchive archive;
    private SchematicBuild site;
    private Craters.Crater blast;
    private Skill first, next, originalRepair, approach;
    private Tasks.Completion ended;
    private long game;
    private int staged, started, target = -1, firstClaim, release, retry, arrived, secondClaim, selected, paid, verified;
    private int returns, back, outside, otherClaim;
    private int adjacent = -1, bothPaid, bothVerified, clearAtLease;
    private boolean firstWalk, firstApproach, secondWalk;
    private String choice = "none";

    @Override public int limit() { return 3800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            holes = field(Tasks.class, tasks, "holes");
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            for (var agent : List.of(FIRST, NEXT)) {
                command.accept("spawn " + agent.alias());
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            return false;
        }
        int now = server.getTickCount();
        var a = SiteStage.player(server, FIRST);
        var b = SiteStage.player(server, NEXT);
        if (site == null) {
            if (SiteStage.here(server, List.of(FIRST, NEXT))) stage(server, a, b, now);
            return false;
        }
        if (first == null) {
            if (now - staged < 40) return false;
            check(a.blockPosition().equals(WEST) && b.blockPosition().equals(EAST)
                    && site.needsApproach(WEST, 0) && site.needsApproach(EAST, 0), "Invalid approach starts");
            stageLoss(a, b);
            started = now;
            game = a.level().getGameTime();
            first = join(FIRST, a, command);
            return false;
        }
        int age = now - started;
        try {
            long turn = game;
            game = server.overworld().getGameTime();
            check(a != null && b != null && a.isAlive() && b.isAlive(), "Lost one of the volunteers");
            check(game == turn + 1 && age < 3200 && Survival.allowed(FIRST, a) && Survival.allowed(NEXT, b),
                    "Lost a survival turn or ran out of time");
            if (next == null) {
                if (filled(a, age)) return true;
                observeRelease(a, b, age, turn);
                if (retry > 0) next = join(NEXT, b, command);
                return false;
            }
            return observeArrival(a, b, age, turn);
        } catch (AssertionError failure) {
            if (a != null && b != null) trace("failure", a, b, age);
            throw failure;
        }
    }

    private void stage(MinecraftServer server, EntityPlayerMPFake a, EntityPlayerMPFake b, int now) {
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty()
                && Craters.view(level).isEmpty() && a.getInventory().isEmpty() && b.getInventory().isEmpty(),
                "Expected fresh SiteLab");
        server.tickRateManager().setTickRate(100);
        SiteStage.put(a, WEST);
        SiteStage.put(b, EAST);
        SiteStage.kit(a, Map.of("dirt", 3));
        int targets = pair ? 2 : 1;
        SiteStage.kit(b, funded ? Map.of("glass", targets) : Map.of());
        var cells = new short[AREA * 2];
        Arrays.fill(cells, 0, AREA, (short) 1);
        cells[AREA + 11 + 8] = 2;
        if (pair) cells[AREA + 2 * 11 + 8] = 2;
        var model = new SchematicFile.Model("schem", 11, 2, 3, List.of("minecraft:air",
                "minecraft:stone_bricks", "minecraft:glass"), cells, AREA + targets, 0, 0, 0, 1).withSections(null, 1);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-YardArrival.schem", model, recipes, Map.of());
        var floor = new BitSet();
        for (int t = 0; t < plan.targets.size(); t++) {
            var cell = plan.targets.get(t);
            var at = ORIGIN.offset(cell.x(), cell.y(), cell.z());
            if (at.equals(GLASS)) target = t;
            else if (pair && at.equals(ADJACENT)) adjacent = t;
            else {
                check(cell.y() == 0 && cell.item().equals("stone_bricks"), "Unexpected floor target");
                level.getChunkAt(at);
                level.setBlock(at, Blocks.STONE_BRICKS.defaultBlockState(), 18);
                floor.set(t);
            }
        }
        check(floor.cardinality() == AREA && target >= 0 && level.getBlockState(GLASS).isAir(), "Invalid floor");
        if (pair) check(adjacent >= 0 && level.getBlockState(ADJACENT).isAir(), "Invalid second opening");
        var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, ORIGIN.getX(), ORIGIN.getY(),
                ORIGIN.getZ(), 11, 2, 3, AREA + targets, SchematicArchive.encode(floor), List.of(), false, true);
        archive = new SchematicArchive(Path.of("yard-arrival.json"));
        site = new SchematicBuild(plan, ORIGIN, List.of(new Agent("Hermes", "Hermes")), tasks, archive, recipes, receipt);
        tasks.claims().reserveYard(site, site.area());

        // CraterEscapeProbe's slow outward leg. Here the worker walks onto the floor itself and
        // back across its apron before reaching this patch. Both effects wear off naturally.
        for (int x : new int[]{-12, -13}) for (int z = -2; z <= 4; z++)
            level.setBlock(ORIGIN.offset(x, 0, z), Blocks.SOUL_SAND.defaultBlockState(), 18);
        staged = now;
    }

    // After the normal 40-tick area refresh, record exactly one loss before either shift starts.
    private void stageLoss(EntityPlayerMPFake a, EntityPlayerMPFake b) {
        var level = a.level();
        level.getChunkAt(BLAST);
        check(Craters.inZone(level, BLAST), "Outside crater zone at " + BLAST + " rally=" + tasks.claims().meetingPoint());
        check(level.getBlockState(BLAST).is(Blocks.GRASS_BLOCK) && !tasks.claims().inYard(BLAST)
                && Protection.permits(a, BLAST) && Protection.permits(b, BLAST), "Invalid outside repair");
        Craters.lost(level, BLAST, level.getBlockState(BLAST), Vec3.atCenterOf(BLAST));
        check(Craters.recorded(level, BLAST), "Unrecorded outside loss");
        level.setBlockAndUpdate(BLAST, Blocks.AIR.defaultBlockState());
        check(Craters.available(level) && Craters.view(level).size() == 1 && !Craters.plot(level, BLAST),
                "No eligible outside repair");
        blast = Craters.view(level).getFirst();
        check(blast.worker == null && blast.kind == CraterPlan.Kind.BLAST && blast.center.equals(BLAST),
                "Unexpected initial blast");
        // Preserve the original durations remaining after 40 setup ticks, including the V tail.
        a.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 1260, 4));
        a.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 1090, 5));
    }

    // Admit each volunteer once. No post-start change to the scene, packs, leases, goals or priorities.
    private Skill join(Agent hand, EntityPlayerMPFake p, Consumer<String> command) {
        check(!tasks.busy(hand) && p.onGround() && Farm.ready(p), "Expected an idle, fit volunteer");
        command.accept("mode " + hand.alias() + " civilization");
        var worker = site.volunteer(hand, p);
        check(worker != null && site.volunteers(hand), "Volunteer refused " + hand.alias());
        tasks.start(hand, p, UUID.randomUUID(), worker, result -> { if (hand == NEXT) ended = result; });
        return worker;
    }

    /** Nobody had to be rescued: the first volunteer has walked on and filled the hole with a block of its own, so there is nothing left to hand over. */
    private boolean filled(EntityPlayerMPFake a, int age) {
        if (firstClaim == 0 || a.level().getBlockState(BLAST).isAir()) return false;
        check(a.level().getBlockState(BLAST).is(Blocks.DIRT) && a.getInventory().countItem(Items.DIRT) == 2
                && a.getStats().getValue(Stats.ITEM_USED, Items.DIRT) == 1 && tasks.assigned(FIRST, first), "The hole was filled without a payment");
        if (field(CraterFill.class, originalRepair, "child") != null || read(first, "repair") != null) return false;
        check(!Craters.recorded(a.level(), BLAST), "A filled hole is still on the list");
        trace("filled", a, SiteStage.player(a.level().getServer(), NEXT), age);
        tasks.cancel(FIRST, a);
        tasks.claims().releaseYard(site);
        archive.close();
        return true;
    }

    private void observeRelease(EntityPlayerMPFake a, EntityPlayerMPFake b, int age, long turn) {
        Skill child = read(first, "child"), repair = read(first, "repair");
        firstApproach |= child != null && child == read(first, "siteApproach");
        check(tasks.assigned(FIRST, first) && !tasks.busy(NEXT) && b.blockPosition().equals(EAST)
                && (firstClaim > 0 && !a.level().getBlockState(BLAST).isAir()
                || a.getInventory().countItem(Items.DIRT) == 3 && a.level().getBlockState(BLAST).isAir()),
                "Lost first assignment or changed the scene");
        if (firstClaim == 0 && repair != null) {
            // The way there ends beside the floor as well.
            check(firstApproach && site.away(a.blockPosition()) <= 6 && FIRST.id().equals(blast.worker)
                    && repair instanceof CraterFill && blast.lease > game, "Missing first arrival lease approach=" + firstApproach
                    + " floor=" + site.atSiteFloor(a.blockPosition()) + " at=" + a.blockPosition().toShortString() + " holder=" + blast.worker
                    + " repair=" + repair + " lease=" + (blast.lease - game));
            firstClaim = age;
            originalRepair = repair;
            trace("first", a, b, age);
        }
        if (repair != null) firstWalk |= field(CraterFill.class, repair, "child") instanceof Walk;
        if (release == 0 && firstClaim > 0 && repair != originalRepair) {
            check(firstWalk && holes.leaving(FIRST.id()) && repair == null && blast.worker == null
                    && blast.lease == 0 && blast.failures == 0 && blast.retryAt == turn + 100,
                    "Expected an interrupted outside walk and ordinary release");
            release = age;
            trace("release", a, b, age);
        }
        if (release > 0) {
            check(blast.worker == null && repair == null, "Premature reclaim");
            if (turn < blast.retryAt) return;
            check(age == release + 100 && Craters.available(a.level()), "Missed the actual retry");
            retry = age;
            trace("retry", a, b, age);
        }
        if (age % 300 == 0) trace("progress", a, b, age);
    }

    private boolean observeArrival(EntityPlayerMPFake a, EntityPlayerMPFake b, int age, long turn) {
        var level = b.level();
        Skill child = read(next, "child"), repair = read(next, "repair"), path = read(next, "siteApproach");
        Object job = read(next, "job");
        boolean leased = NEXT.id().equals(blast.worker);
        if (path != null && child == path && approach != path) {
            approach = path;
            if (arrived != 0) {
                returns++;
                trace("return", a, b, age);
            }
        }
        if (arrived == 0) {
            check(tasks.assigned(NEXT, next) && !holes.leaving(NEXT.id())
                    && (leased || blast.worker == null) && level.getBlockState(BLAST).isAir(),
                    "Another decision or owner before the second arrival");
            if (approach == null || child == approach || !site.atSiteFloor(b.blockPosition())) {
                check(!leased && repair == null && job == null, "Assignment before physical arrival");
                return false;
            }
            check(turn >= blast.retryAt && (leased || Craters.available(level))
                    && blast.failures == 0 && b.blockPosition().closerThan(BLAST, 48) && Farm.ready(b)
                    && b.onGround() && b.getFoodData().getFoodLevel() >= 10 && b.getHealth() >= 12
                    && Protection.permits(b, b.blockPosition()), "No eligible blast at second arrival");
            if (pair) {
                check(site.verified() == AREA && site.due().equals(Map.of("glass", 2))
                        && b.getInventory().countItem(Items.GLASS) == 2
                        && b.getStats().getValue(Stats.ITEM_USED, Items.GLASS) == 0, "Expected two unpaid openings");
                proveClick(b, job, GLASS, target, age);
                proveClick(b, job, ADJACENT, adjacent, age);
            } else checkCourse(b, job);
            arrived = age;
            trace("arrival", a, b, age);
        }
        if (job != null && selected == 0) {
            BlockPos pos = field(job.getClass(), job, "pos");
            if (GLASS.equals(pos) || pair && ADJACENT.equals(pos)) selected = age;
        }
        if (choice.equals("none")) {
            if (repair != null) choice = "repair";
            else if (job != null) choice = job.toString();
            else if (child != null) choice = child.skillName();
        }
        if (secondClaim == 0 && leased) {
            check(repair instanceof CraterFill && field(CraterFill.class, repair, "crater") == blast
                    && blast.lease > game && turn >= blast.retryAt, "Second lease was not the arriving volunteer's");
            secondClaim = age;
            trace("second", a, b, age);
        }
        if (otherClaim == 0 && FIRST.id().equals(blast.worker)) {
            otherClaim = age;
            trace("rescuerReclaimed", a, b, age);
        }
        if (repair instanceof CraterFill) secondWalk |= field(CraterFill.class, repair, "child") instanceof Walk;
        if (outside == 0 && !level.getBlockState(BLAST).isAir()) outside = age;
        if (returns > 0 && back == 0 && site.atSiteFloor(b.blockPosition()) && child != approach) back = age;
        if (pair) {
            if (!observePair(a, b, job, age)) return false;
            return finish(a, b);
        }
        int used = b.getStats().getValue(Stats.ITEM_USED, Items.GLASS);
        int held = b.getInventory().countItem(Items.GLASS);
        boolean placed = level.getBlockState(GLASS).is(Blocks.GLASS);
        BitSet payments = field(SchematicBuild.class, site, "paidHere");
        BitSet done = field(SchematicBuild.class, site, "done");
        check(used + held == (funded ? 1 : 0) && used == (placed ? 1 : 0)
                && payments.get(target) == placed && (!done.get(target) || placed), "Unaccounted glass or false credit");
        if (paid == 0 && placed) {
            paid = age;
            if (choice.equals("none")) choice = "glass";
            trace("paid", a, b, age);
        }
        if (verified == 0 && done.get(target)) verified = age;

        // Do not stop at a red handoff. Allow a real repair, return and later payment to show up.
        boolean settled = funded ? verified > 0 : secondWalk && back > 0;
        if (!settled && ended == null && age - arrived < 1400) return false;
        trace("result", a, b, age);
        if (funded) {
            check(paid >= arrived && verified >= paid && (secondClaim == 0 || paid < secondClaim),
                    "Payable glass did not precede the second repair. See YARD_ARRIVAL result");
        } else {
            check(choice.equals("repair") && secondClaim >= arrived && (otherClaim == 0 || secondClaim < otherClaim)
                    && secondWalk && paid == 0,
                    "Empty arrival did not start the ordinary outside repair");
        }
        return finish(a, b);
    }

    private boolean finish(EntityPlayerMPFake a, EntityPlayerMPFake b) {
        if (tasks.assigned(NEXT, next)) tasks.cancel(NEXT, b);
        if (tasks.assigned(FIRST, first)) tasks.cancel(FIRST, a);
        tasks.claims().releaseYard(site);
        archive.close();
        return true;
    }

    private boolean observePair(EntityPlayerMPFake a, EntityPlayerMPFake b, Object job, int age) {
        var level = b.level();
        int used = b.getStats().getValue(Stats.ITEM_USED, Items.GLASS);
        int held = b.getInventory().countItem(Items.GLASS);
        BitSet payments = field(SchematicBuild.class, site, "paidHere");
        BitSet done = field(SchematicBuild.class, site, "done");
        boolean left = level.getBlockState(GLASS).is(Blocks.GLASS);
        boolean right = level.getBlockState(ADJACENT).is(Blocks.GLASS);
        int confirmed = (done.get(target) ? 1 : 0) + (done.get(adjacent) ? 1 : 0);
        check(used + held == 2 && used == (left ? 1 : 0) + (right ? 1 : 0)
                && payments.get(target) == left && payments.get(adjacent) == right
                && (!done.get(target) || left) && (!done.get(adjacent) || right)
                && site.verified() == AREA + confirmed, "Unaccounted glass or false pair credit");
        if (paid == 0 && used > 0) {
            check(used == 1, "Missed the first payment");
            paid = age;
            trace("firstPaid", a, b, age);
        }
        if (verified == 0 && confirmed > 0) verified = age;
        if (used == 1 && (age == paid || age == verified || age == secondClaim)) {
            // Either piece may have been chosen first. Check the unfilled one's own support
            // again with the new obstruction in place, before calling any diversion premature.
            proveClick(b, job, left ? ADJACENT : GLASS, left ? adjacent : target, age);
            if (age == secondClaim) clearAtLease = age;
        }
        if (bothPaid == 0 && used == 2) bothPaid = age;
        if (bothVerified == 0 && confirmed == 2) bothVerified = age;
        if ((bothVerified == 0 || secondClaim == 0) && ended == null && age - arrived < 1400) return false;
        trace("pairResult", a, b, age);
        Olympus.LOG.info("YARD_PAIR result arrived={} paid={} verified={} secondLease={} clearAtLease={} "
                        + "bothPaid={} bothVerified={} uses={} held={} returns={} back={}",
                arrived, paid, verified, secondClaim, clearAtLease, bothPaid, bothVerified, used, held, returns, back);
        check(paid >= arrived && verified >= paid && bothPaid > paid && bothVerified >= bothPaid
                && used == 2 && held == 0 && site.due().isEmpty(), "Pair payment or verification incomplete");
        check(secondClaim > 0, "No ordinary maintenance lease after exhausting both glass blocks");
        check(secondClaim >= bothPaid, clearAtLease > 0
                ? "Repair claimed while a second legal glass click was payable" : "Lease before first glass payment");
        return true;
    }

    // Production prediction uses the present eye and crosshair, restoring view and sneak.
    // No input is sent to place either block. Require its own floor face, even after the first payment.
    private void proveClick(EntityPlayerMPFake p, Object job, BlockPos at, int t, int age) {
        int now = p.level().getServer().getTickCount();
        int slot = SchematicBuild.slot(p, "glass");
        SiteStations stations = field(SchematicBuild.class, site, "stations");
        Map<BlockPos, Integer> avoid = read(next, "avoid");
        var below = at.below();
        check(slot >= 0 && p.onGround() && Farm.ready(p) && !p.isUsingItem()
                && !stations.others(read(next, "stationOwner"), t, now) && avoid.getOrDefault(at, 0) <= now
                && !tasks.claims().inUse(p, at) && !tasks.claims().inUse(p, below)
                && Protection.permits(p, at) && Protection.permits(p, below)
                && p.level().getBlockState(at).isAir() && p.level().getBlockState(below).is(Blocks.STONE_BRICKS)
                && p.isWithinBlockInteractionRange(at, 0) && !Place.occupied(p, at),
                "Pair eligibility changed at " + age + " for " + at);
        if (job == null || !at.equals(field(job.getClass(), job, "pos"))) checkReady(p, t);
        var stack = p.getInventory().getItem(slot);
        var previous = SchematicPlace.miss;
        try {
            var aim = SchematicPlace.plan(p, p.blockPosition(), at, Blocks.GLASS.defaultBlockState(), stack, new int[]{60});
            Olympus.LOG.info("YARD_PAIR proof age={} feet={} target={} glass={} aim={} miss={}",
                    age, p.position(), at, stack.getCount(), aim, SchematicPlace.miss);
            check(aim != null && aim.face() == Direction.UP && below.equals(aim.support())
                    && p.mayUseItemAt(at, aim.face(), stack), "No independent legal glass click at " + age + " for " + at);
        } finally {
            SchematicPlace.miss = previous;
        }
    }

    private void checkCourse(EntityPlayerMPFake p, Object job) {
        var point = Vec3.atBottomCenterOf(GLASS).add(0, -0.01, 0);
        var hit = Sight.ray(p, point);
        check(p.getInventory().countItem(Items.GLASS) == (funded ? 1 : 0) && (funded || p.getInventory().isEmpty())
                && p.getStats().getValue(Stats.ITEM_USED, Items.GLASS) == 0 && site.verified() == AREA
                && site.due().equals(Map.of("glass", 1)) && p.level().getBlockState(GLASS).isAir()
                && p.level().getBlockState(GLASS.below()).is(Blocks.STONE_BRICKS) && !Place.occupied(p, GLASS)
                && p.isWithinBlockInteractionRange(GLASS, 0) && p.getEyePosition().distanceTo(point) <= SchematicPlace.REACH
                && Sight.hits(hit, GLASS.below()) && hit.getDirection() == Direction.UP
                && Protection.permits(p, GLASS) && Protection.permits(p, GLASS.below()),
                "Expected a visible legal top face and the staged bill");
        if (job != null) {
            check(GLASS.equals(field(job.getClass(), job, "pos")), "Unexpected assignment on arrival");
            return; // A real selection has already reserved the cell.
        }
        check(!tasks.claims().inUse(p, GLASS), "Another claim on the course");
        checkReady(p, target);
    }

    private void checkReady(EntityPlayerMPFake p, int target) {
        BitSet parked = field(SchematicBuild.class, site, "parked");
        check(!parked.get(target), "Target was parked");
        // The upper block has a verified base and no park to clear. Read selection eligibility only.
        try {
            var ready = SchematicBuild.class.getDeclaredMethod("ready", int.class, int.class);
            ready.setAccessible(true);
            check((boolean) ready.invoke(site, target, p.level().getServer().getTickCount()), "Course not ready");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static <T> T read(Skill worker, String name) { return field(worker.getClass(), worker, name); }

    private void trace(String phase, EntityPlayerMPFake a, EntityPlayerMPFake b, int age) {
        Olympus.LOG.info("YARD_ARRIVAL {} funded={} age={} first={} released={} eligible={} arrived={} choice={} "
                        + "second={} other={} walk={} outside={} returns={} back={} selected={} paid={} verified={} "
                        + "game={} retryAt={} owner={} a={} b={} firstTask={} nextTask={} end={}",
                phase, funded, age, firstClaim, release, retry, arrived, choice, secondClaim, otherClaim, secondWalk, outside,
                returns, back, selected, paid, verified, game, blast.retryAt, blast.worker, a.blockPosition(),
                b.blockPosition(), first.detail(), next == null ? "-" : next.detail(), ended);
    }
}
