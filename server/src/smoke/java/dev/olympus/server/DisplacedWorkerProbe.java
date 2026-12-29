package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable post-trip state. A core builder has no cargo and is already beyond the regroup radius.
 * The same relief shift comes on duty in both scenes. Only the test partition changes. */
public final class DisplacedWorkerProbe implements SiteLab {
    // The seventh permanent slot (bot7 in the default roster) uses its slot name in SiteLab.
    private static final Agent FAR = new Agent("Artemis", "Artemis"), LOCAL = new Agent("Atlas", "Atlas");
    private static final BlockPos BASE = new BlockPos(96, 80, 96), ORIGIN = BASE.north(2);
    private static final int HALF = 7, GATE = 156, START = 184, STOCK = 12, LOGS = 8;
    private static final int WAIT = 600, WATCH = 4 * WAIT;
    private static final BlockPos ISLET = BASE.east(START), BANK = BASE.east(GATE);
    private final String scene = System.getProperty("olympus.test.labCase", "open");
    private final boolean rehire = scene.equals("rehire");
    private final boolean island = scene.equals("island") || scene.equals("shore") || rehire;
    private final boolean sealed = switch (scene) {
        case "open", "shore", "rehire" -> false;
        case "sealed", "island" -> true;
        default -> throw new IllegalArgumentException("Expected open, sealed, island, shore or rehire");
    };
    private final Map<BlockPos, Integer> starts = new HashMap<>();
    private AgentManager manager;
    private Tasks tasks;
    private EntityPlayerMPFake scout, builder;
    private SchematicBuild site;
    private SchematicArchive archive;
    private List<ConstructionJob> orders;
    private Tasks.Completion lost;
    private Skill worker, leg;
    private Vec3 previous;
    private int column = -12, staged, started, released, shift, replaced, opened, window, crossed, arrived;
    private int uses, paid, jobs, attempts, repeats, rehires, cooldowns, roomSamples, eligibleSamples, idleSamples;
    private int retry, priorAttempts, repeated, wet, landed;
    private boolean cooling, midstream;
    private Skill hired, swimmer;
    private String crossingDuty = "none";
    private int farthestDry;

    @Override public int limit() { return island ? 14_000 : 10_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        int now = server.getTickCount();
        var level = server.overworld();
        if (manager == null) {
            check(level.getSeed() == 20261217L && level.getOverworldClockTime() % 24000 < 12000, "Use daylight SiteLab");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            server.tickRateManager().setTickRate(100);
            manager = field(Olympus.class, null, "manager");
            tasks = StockProbe.tasks();
            orders = field(AgentManager.class, manager, "commissions");
            for (var a : List.of(FAR, LOCAL)) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            return false;
        }
        if (column <= START + 10) {
            for (int i = 0; i < 8 && column <= START + 10; i++) lane(level, column++);
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, List.of(FAR, LOCAL))) return false;
            scout = SiteStage.player(server, FAR);
            builder = SiteStage.player(server, LOCAL);
            check(orders.isEmpty() && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty()
                    && tasks.storage().entries().isEmpty() && tasks.settlement.completed().isEmpty()
                    && scout.getInventory().isEmpty() && builder.getInventory().isEmpty(), "Expected fresh settlement");
            SiteStage.put(scout, BASE.east(START));
            SiteStage.put(builder, BASE.east(2).north(4));
            SiteStage.kit(builder, Map.of("bricks", STOCK));
            uses = used();
            staged = now;
            return false;
        }
        if (site == null) {
            if (now < staged + 30 || !scout.onGround() || !builder.onGround()) return false;
            check(scout.blockPosition().equals(BASE.east(START)) && scout.getFoodData().getFoodLevel() == 20
                    && Farm.ready(scout) && Farm.ready(builder), "Invalid starting stance");
            if (island) {
                if (!NavigationTerrain.loaded(level, ISLET, BANK)) return false;
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
                    check(level.getBlockState(ISLET.relative(side).below()).is(Blocks.WATER), "Islet has a dry neighbor");
                check(bank() == null, "Unexpected flush bank before opening");
            }
            command.accept("mode " + FAR.alias() + " civilization");
            commission(server);
            previous = scout.position();
            started = now;
            return false;
        }
        if (hired != null && (tasks.job(FAR) != hired || !site.volunteers(FAR)))
            throw new AssertionError("Lost the returning volunteer before physical arrival " + summary(now));
        if (island) observeWater(now);
        boolean channel = island && opened > 0 && landed == 0;
        if (!site.active() || !scout.isAlive() || !builder.isAlive() || !channel && scout.isInLiquid() || builder.isInLiquid()
                || scout.getY() < BASE.getY() - (channel ? 3 : 0)
                || scout.getHealth() != scout.getMaxHealth() || builder.getHealth() != builder.getMaxHealth()
                || scout.position().distanceToSqr(previous) >= 4
                || !scout.getInventory().isEmpty()) throw new AssertionError("Unsafe or loaded worker " + summary(now));
        previous = scout.position();
        if (scout.getBlockX() <= BASE.getX() + GATE) {
            if (opened == 0) throw new AssertionError("Bypassed sealed partition " + summary(now));
            if (crossed == 0) {
                crossed = now;
                Olympus.LOG.info("DISPLACED_CROSS volunteer={} {}", site.volunteers(FAR), summary(now));
            }
        }
        if (lost != null && released == 0) {
            check(lost.status().equals("failed") && lost.detail().contains("replanning the route to the yard")
                    && attempts == 3 && site.away(scout.blockPosition()) > 128
                    && (island ? repeats == 2 && ISLET.equals(scout.blockPosition()) : scout.getBlockX() <= BASE.getX() + GATE + 16)
                    && !site.working(FAR) && site.vacancies.containsKey(FAR)
                    && !site.approaches.ready(FAR, now + WAIT - 1) && site.approaches.ready(FAR, now + WAIT),
                    "Setup did not produce a distant failed approach " + lost + " " + summary(now));
            released = now;
            Olympus.LOG.info("DISPLACED_RELEASE vacancy={} retry={} {}", site.vacancies.get(FAR), now + WAIT, summary(now));
        }
        observe(now);
        if (released == 0) {
            if (now - started >= 5000) throw new AssertionError("No initial route failure " + summary(now));
            return false;
        }
        // A second resident starts their shift at the first eligible vacancy round. The manager
        // alone decides whether to backfill, volunteer or do something else. No work is interrupted.
        if (shift == 0 && (now + 1) % 20 == 0 && FAR.equals(site.vacancy(now + 1))) {
            check(!tasks.busy(LOCAL) && builder.onGround(), "Replacement already occupied");
            command.accept("mode " + LOCAL.alias() + " civilization");
            shift = now;
        }
        if (replaced == 0 && site.working(LOCAL)) {
            check(shift > 0 && site.vacancies.isEmpty() && !site.volunteers(LOCAL) && tasks.busy(LOCAL),
                    "Missing manager handoff");
            replaced = now;
            Olympus.LOG.info("DISPLACED_BACKFILL {}", summary(now));
        }
        if (replaced == 0 && now - released >= 200) throw new AssertionError("No replacement " + summary(now));
        if (island && replaced > 0 && (!site.working(LOCAL) || !site.vacancies.isEmpty() || site.working(FAR)))
            throw new AssertionError("Volunteer retry displaced the replacement " + summary(now));
        if (island && repeated == 0 && now - released >= 6 * WAIT)
            throw new AssertionError("No two failed volunteer retries on the islet " + summary(now));
        // Compare the next retry after two subsequent failed jobs, not three legs of one job.
        int anchor = island ? repeated : released;
        // In shore an independent timber shift can legitimately get here first. For rehire keep
        // the partition closed until the manager has offered the fourth site job on its own.
        // Unlike the opening, the deadline stays relative to the third loss in both scenes.
        boolean openNow = rehire ? rehires == 3 && site.volunteers(FAR) : now == anchor + WAIT - 60;
        if (!sealed && opened == 0 && anchor > 0 && openNow) {
            if (rehire) {
                check(replaced > 0 && now >= retry && !cooling && jobs == 4 && attempts == priorAttempts
                        && tasks.assigned(FAR, worker) && ISLET.equals(scout.blockPosition()),
                        "No fresh independent rehire on the dry islet " + summary(now));
                hired = worker;
            } else check(replaced > 0 && cooling, "Expected a live vacancy replacement during cooldown");
            for (int z = 1 - HALF; z < HALF; z++) for (int y = 0; y < 4; y++) {
                var at = BASE.offset(GATE, y, z);
                check(level.getBlockState(at).is(Blocks.STONE_BRICKS), "Gate already altered at " + at);
                level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            }
            opened = now;
            if (island) check(BANK.equals(bank()), "Opened bank not visible from the dry islet");
            Olympus.LOG.info("DISPLACED_OPEN {}", summary(now));
        }
        if (opened > 0 && window > 0 && crossed > 0 && rehires > 0 && site.volunteers(FAR)
                && scout.onGround() && !scout.isInLiquid() && site.away(scout.blockPosition()) <= 6) arrived = now;
        if (anchor == 0 || now - anchor < WATCH && arrived == 0) return false;
        return finish(level, now);
    }

    // Fixture only. In the island pair the rails and crosswall contain a three-deep pool.
    // Only the launch block is flush with the surface until the crosswall opens 28 blocks west.
    private void lane(ServerLevel level, int x) {
        for (int z = -HALF; z <= HALF; z++) {
            var at = BASE.offset(x, 0, z);
            if (z == -HALF || (at.getZ() & 15) == 0) level.getChunkAt(at);
            boolean wall = x == GATE || x == -12 || x == START + 10 || Math.abs(z) == HALF;
            boolean pool = island && x >= GATE;
            for (int y = pool ? -4 : -1; y <= (wall ? 3 : -1); y++) {
                boolean water = pool && y > -4 && !wall && !at.equals(ISLET);
                level.setBlock(at.above(y), (water ? Blocks.WATER : Blocks.STONE_BRICKS).defaultBlockState(), 2);
            }
        }
    }

    // A sight check only. Calling the crossing planner here would alter its direction history.
    private BlockPos bank() {
        return WaterCrossing.bank(scout, BANK.getX(), BANK.getZ(), BANK.getY() - 1);
    }

    private void observeWater(int now) {
        if (opened == 0) {
            if (!ISLET.equals(scout.blockPosition()) || scout.isInLiquid())
                throw new AssertionError("Left dry islet before a bank was available " + summary(now));
            return;
        }
        if (scout.isInLiquid()) {
            if (!scout.isInWater() || !Swim.deliberate(scout) || landed != 0 || scout.getAirSupply() < SwimPlan.SAFE_FLOOR)
                throw new AssertionError("Unsafe crossing " + summary(now));
            if (wet == 0) {
                swimmer = tasks.job(FAR);
                crossingDuty = site.volunteers(FAR) ? "volunteer"
                        : swimmer instanceof MaterialTrip trip && trip.skillName().equals("forage") ? "timber" : "other";
                if (rehire) check(swimmer == hired && tasks.assigned(FAR, hired) && attempts > priorAttempts
                        && field(hired.getClass(), hired, "siteApproach") == leg && leg instanceof Walk,
                        "Swim outside the rehired approach " + summary(now));
                Olympus.LOG.info("DISPLACED_SWIM retry={} {}", retry, summary(now));
            }
            wet++;
            if (Math.abs(scout.getBlockX() - (ISLET.getX() + BANK.getX()) / 2) <= 2) midstream = true;
        } else if (landed == 0 && scout.onGround() && scout.getBlockX() <= BANK.getX()) {
            check(midstream && wet > 0 && scout.getBlockY() == BANK.getY(), "No measured swim to dry land");
            landed = now;
            Olympus.LOG.info("DISPLACED_LAND {}", summary(now));
        }
        if (landed > 0 && scout.onGround() && !scout.isInLiquid() && swimmer != null && tasks.assigned(FAR, swimmer))
            farthestDry = Math.max(farthestDry, BANK.getX() - scout.getBlockX());
    }

    private void commission(MinecraftServer server) {
        var blocks = new HashMap<BlockPos, String>();
        for (int x = 0; x < 4; x++) for (int z = 0; z < 5; z++)
            blocks.put(new BlockPos(x, 0, z), z < 3 ? "minecraft:bricks" : "minecraft:spruce_log[axis=y]");
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("displaced", 4, 1, 5, blocks));
        archive = new SchematicArchive(Path.of("displaced.json"));
        site = new SchematicBuild(plan, ORIGIN, List.of(FAR), tasks, archive, SchematicRecipes.capture(server), null);
        check(site.due().equals(Map.of("bricks", STOCK, "spruce_log", LOGS)), "Wrong debt " + site.due());
        tasks.claims().reserveYard(site, site.area());
        site.commissioned = true;
        orders.add(site);
        // Already attached, like a scout whose field leg just ended. No fake completion, route or receipt.
        tasks.start(FAR, scout, UUID.randomUUID(), site.member(FAR), result -> {
            lost = result;
            site.finished(result);
        });
    }

    private void observe(int now) {
        boolean ready = site.approaches.ready(FAR, now);
        if (!ready && !cooling) {
            cooldowns++;
            if (island && opened == 0) {
                check(now >= retry && !site.volunteers(FAR) && attempts > priorAttempts
                        && starts.size() == 1 && starts.containsKey(ISLET) && jobs == cooldowns
                        && !site.approaches.ready(FAR, now + WAIT - 1) && site.approaches.ready(FAR, now + WAIT),
                        "Failed to isolate repeated job losses " + summary(now));
                priorAttempts = attempts;
                retry = now + WAIT;
                if (cooldowns == 3) repeated = now;
                Olympus.LOG.info("DISPLACED_COOLDOWN retry={} {}", retry, summary(now));
            }
        }
        cooling = !ready;
        if (released > 0 && ready && window == 0) {
            window = now;
            Olympus.LOG.info("DISPLACED_ELIGIBLE {}", summary(now));
        }
        boolean attached = site.working(FAR) || site.volunteers(FAR);
        var current = attached ? tasks.job(FAR) : null;
        if (current != null && current != worker) {
            check(ready && now >= retry && (released == 0 || now >= released + WAIT && site.volunteers(FAR)),
                    "Premature reassignment " + summary(now));
            if (released > 0) rehires++;
            jobs++;
            worker = current;
            Olympus.LOG.info("DISPLACED_JOB {}", summary(now));
        }
        if (current != null) {
            Skill next = field(current.getClass(), current, "siteApproach");
            if (next != null && next != leg) {
                leg = next;
                attempts++;
                if (starts.merge(scout.blockPosition(), 1, Integer::sum) > 1) repeats++;
                Olympus.LOG.info("DISPLACED_LEG {}", summary(now));
            }
        }
        if (site.verified() > paid) {
            paid = site.verified();
            check(replaced > 0 && paid <= used() - uses, "Unpaid progress " + summary(now));
            Olympus.LOG.info("DISPLACED_PAID {}", summary(now));
        }
        if (now % 20 == 0 && replaced > 0) {
            var need = site.need();
            check(!need.held().containsKey("spruce_log") && site.due().getOrDefault("spruce_log", 0) == LOGS,
                    "Unfunded timber credit " + summary(now));
            if (need.room() > 0 && !need.open().isEmpty()) {
                roomSamples++;
                if (ready && !attached) {
                    eligibleSamples++;
                    if (!tasks.busy(FAR)) idleSamples++;
                }
            }
            if (now % 300 == 0) Olympus.LOG.info("DISPLACED_WATCH room={} roles={} open={} {}", need.room(),
                    need.crew(), need.open(), summary(now));
        }
    }

    private int used() { return builder.getStats().getValue(Stats.ITEM_USED, Items.BRICKS); }

    private boolean finish(ServerLevel level, int now) {
        int standing = 0;
        for (int x = 0; x < 4; x++) for (int z = 0; z < 5; z++) {
            var state = level.getBlockState(ORIGIN.offset(x, 0, z));
            if (z < 3 && state.is(Blocks.BRICKS)) standing++;
            check(!state.is(Blocks.SPRUCE_LOG), "Unexpected spruce placement");
        }
        int held = builder.getInventory().countItem(Items.BRICKS);
        Olympus.LOG.info("LAB_RESULT displaced standing={} held={} due={} starts={} {}", standing, held,
                site.due(), starts, summary(now));
        check(paid > 0 && paid == standing && paid == site.verified() && paid == site.stats().paid()
                && paid == used() - uses && paid + held == STOCK && site.due().getOrDefault("bricks", 0) == STOCK - paid
                && site.due().getOrDefault("spruce_log", 0) == LOGS && site.working(LOCAL), "Unbalanced replacement progress");
        check(roomSamples > 0 && window == released + WAIT, "No volunteer room or wrong cooldown");
        if (island) check(repeated > 0 && rehires >= 2 && paid == STOCK
                && (sealed ? starts.size() == 1 && repeats == attempts - 1 && wet == 0 && ISLET.equals(scout.blockPosition())
                : landed > opened && arrived > landed && rehires >= 3), "Missing repeated loss or shore outcome " + summary(now));
        if (rehire) check(hired != null && hired == swimmer && tasks.assigned(FAR, hired)
                && farthestDry >= GATE - 9, "No paid-site approach across the bank and back to the yard");
        check(sealed ? crossed == 0 && site.away(scout.blockPosition()) > 128 : arrived > 0,
                "No safe separation or dry return " + summary(now));
        site.pause();
        orders.remove(site);
        archive.close();
        return true;
    }

    private String summary(int now) {
        return "sealed=" + sealed + " tick=" + now + " released=" + released + " replaced=" + replaced
                + (island ? " scene=" + scene + " repeated=" + repeated + " wet=" + wet + " landed=" + landed
                + " crossingDuty=" + crossingDuty + " sameJob=" + (swimmer != null && tasks.assigned(FAR, swimmer))
                + " dryWest=" + farthestDry : "")
                + " opened=" + opened + " window=" + window + " crossed=" + crossed + " arrived=" + arrived
                + " jobs=" + jobs + " rehires=" + rehires + " attempts=" + attempts + " repeats=" + repeats
                + " cooldowns=" + cooldowns + " room20=" + roomSamples + " readyFree20=" + eligibleSamples
                + " idle20=" + idleSamples + " paid=" + paid + " used=" + (used() - uses)
                + " at=" + scout.blockPosition().toShortString() + " task=" + tasks.report(FAR);
    }
}
