package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Identical log-only trips with one test-only loose seed or none. */
public final class SpruceSeedTripProbe implements SiteLab {
    private static final BlockPos HOME = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final int DISTANCE = 112, HEIGHT = 6;
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final SpruceNursery nursery = new SpruceNursery();
    private final boolean offer = switch (System.getProperty("olympus.test.labCase", "drop")) {
        case "drop" -> true;
        case "none" -> false;
        default -> throw new IllegalArgumentException("Use -PlabCase=drop or -PlabCase=none");
    };
    private Tasks tasks;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private BlockPos root, pickup;
    private ItemEntity seed;
    private boolean searched, claimed, returned, planting;
    private int age, speed, logs, finished;

    @Override public int limit() { return 10_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
        }
        var p = SiteStage.player(server, scout);
        if (p == null && age == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Lost the survival scout");
        if (++age == 40) command.accept("mode Atlas manual");
        if (age == 60) {
            server.tickRateManager().setTickRate(180);
            SiteStage.put(p, HOME);
            SiteStage.kit(p, Map.of("stone_axe", 1, "bread", 4));
        }
        if (age < 90) return false;
        if (trip == null) {
            depart(p);
            return false;
        }
        var stats = p.getStats();
        check(stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LEAVES) == 0, "Unexpected natural leaf yield path");
        if (end == null) {
            if (!planting) watchCut(p);
            return false;
        }
        check(end.status().equals("succeeded"), "At " + p.blockPosition() + " " + end);
        int now = server.getTickCount();
        int held = p.getInventory().countItem(Items.SPRUCE_LOG);
        int seeds = p.getInventory().countItem(Items.SPRUCE_SAPLING);
        int used = stats.getValue(Stats.ITEM_USED, Items.SPRUCE_SAPLING);
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_SAPLING);
        if (!returned) {
            int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
            int caught = stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
            check(searched && trip.farthest() >= DISTANCE - 6 && p.blockPosition().distSqr(HOME) <= 9
                    && held == HEIGHT && cut >= held && caught >= held,
                    "Log return searched=" + searched + " farthest=" + trip.farthest() + " at=" + p.blockPosition()
                            + " cut=" + cut + " picked=" + caught + " held=" + held);
            check(used == 0 && picked == seeds && seeds == (offer ? 1 : 0)
                    && (!offer || claimed && !seed.isAlive() && !tasks.claims().inUse(p, pickup)),
                    "Seed return claimed=" + claimed + " picked=" + picked + " held=" + seeds + " used=" + used);
            logs = held;
            returned = true;
            Olympus.LOG.info("SEED_RETURN testOnlyDrop={} claimed={} farthest={} cut={} picked={} held={} seeds={}",
                    offer, claimed, trip.farthest(), cut, caught, held, seeds);
        }
        check(held == logs && picked == (offer ? 1 : 0), "Changed cargo during planting");
        var claims = tasks.claims();
        if (!planting) {
            // Both cases must have a real observed, permitted patch outside the reserved yard.
            check(now - finished < 600, "No eligible ground near the yard");
            if (!p.onGround()) return false;
            var candidate = SiteTimber.patch(p.blockPosition(), now + 137 * p.getId(), claims::sighted,
                    at -> !claims.inYard(at) && !claims.building(at) && Protection.permits(p, at));
            if (candidate == null || !candidate.closerThan(HOME, 18)) return false;
            var plant = SiteTimber.find(claims, p, "spruce", now, nursery);
            if (offer) {
                check(plant != null && seeds == 1 && used == 0, "No planting from returned seed");
                planting = true;
                start(p, plant);
                return false;
            }
            check(plant == null && seeds == 0 && used == 0, "Planting without a seed");
        } else {
            check(seeds == 0 && used == 1, "Unpaid planting");
            if (now < finished + SpruceNursery.PAUSE) return false;
            var receipt = nursery.due(now, p.blockPosition());
            check(receipt != null, "No planting receipt");
            var at = receipt.pos();
            check(at.closerThan(HOME, 24) && !claims.inYard(at) && !claims.inUse(p, at)
                    && Sight.spots(p, at) && p.level().getBlockState(at).is(Blocks.SPRUCE_SAPLING),
                    "Unverified site sapling at " + at);
            nursery.finish(receipt, now, SpruceNursery.Check.SAPLING, null);
        }
        claims.releaseYard();
        p.level().getGameRules().set(GameRules.RANDOM_TICK_SPEED, speed, server);
        Olympus.LOG.info("LAB_RESULT spruce-seed-trip testOnlyDrop={} logs={} seedsPicked={} planted={} ticks={}",
                offer, held, picked, used, age);
        return true;
    }

    private void depart(EntityPlayerMPFake p) {
        var level = p.level();
        check(p.blockPosition().equals(HOME) && p.onGround() && p.getInventory().countItem(Items.SPRUCE_LOG) == 0
                && p.getInventory().countItem(Items.SPRUCE_SAPLING) == 0, "Expected empty timber pack at home");
        var claims = tasks.claims();
        claims.reserveYard(new AABB(HOME).inflate(1, 0, 1));
        trip = MaterialTrip.expedition(claims, p, "spruce_log", 4, HOME.offset(-1, 0, -1), HOME.offset(1, 3, 1), 0);
        // Fixture tree. Keep the crown above Replant's five-block leaf search and suppress random
        // decay in both cases. No stock or tree position is passed to the expedition.
        speed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, level.getServer());
        root = HOME.relative(trip.heading(), DISTANCE);
        level.getChunkAt(root);
        for (int y = 0; y < HEIGHT; y++) level.setBlockAndUpdate(root.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            level.setBlockAndUpdate(root.offset(x, HEIGHT, z), Blocks.SPRUCE_LEAVES.defaultBlockState());
        start(p, trip);
    }

    private void watchCut(EntityPlayerMPFake p) {
        var claims = tasks.claims();
        if (!searched && trip.detail().endsWith("finding soil for a sapling")) {
            check(p.getInventory().countItem(Items.SPRUCE_LOG) == HEIGHT && !claims.harvesting(p, root),
                    "Expected paid logs and a released column before the seed search");
            searched = true;
            if (!offer) return;
            // TEST ONLY. One loose, ownerless drop off the route, with the normal pickup delay.
            // The worker must claim it and walk over it before carrying it home.
            for (var side : java.util.List.of(trip.heading().getClockWise(), trip.heading().getCounterClockWise())) {
                var at = root.relative(side, 2);
                var point = Vec3.atBottomCenterOf(at);
                var drop = new ItemEntity(p.level(), point.x, point.y + .05, point.z,
                        new ItemStack(Items.SPRUCE_SAPLING), 0, 0, 0);
                if (p.distanceToSqr(drop) < 3 || p.distanceToSqr(drop) > 16 || !p.hasLineOfSight(drop)
                        || !Protection.permits(p, at) || claims.inUse(p, at) || !Salvage.unclaimed(drop)
                        || claims.salvage.protectedDrop(drop) || !claims.salvage.safe(p, drop)) continue;
                drop.setDefaultPickUpDelay();
                check(p.level().addFreshEntity(drop), "Test drop rejected");
                seed = drop;
                pickup = at;
                break;
            }
            check(seed != null, "No safe visible test drop beside " + root + " from " + p.blockPosition());
        }
        if (seed != null && seed.isAlive() && trip.detail().endsWith("collecting a sapling")
                && claims.inUse(p, pickup) && p.hasLineOfSight(seed)) claimed = true;
    }

    private void start(EntityPlayerMPFake p, Skill skill) {
        end = null;
        tasks.start(scout, p, UUID.randomUUID(), skill, result -> {
            end = result;
            finished = p.level().getServer().getTickCount();
        });
    }
}
