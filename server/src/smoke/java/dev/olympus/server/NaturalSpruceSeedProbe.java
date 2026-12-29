package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A real spruce expedition with a staged attached crown and vanilla loot. */
public final class NaturalSpruceSeedProbe implements SiteLab {
    private static final BlockPos HOME = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final int DISTANCE = 112, HEIGHT = 6;
    private final String scene = System.getProperty("olympus.test.labCase", "natural");
    private final boolean low = scene.equals("lowCrown");
    private final boolean extraTicks = switch (scene) {
        case "natural", "lowCrown" -> false;
        case "decay" -> true;
        default -> throw new IllegalArgumentException("Use -PlabCase=natural, decay or lowCrown");
    };
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private final List<BlockPos> crown = new ArrayList<>();
    private final List<ItemEntity> drops = new ArrayList<>();
    private Tasks tasks;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private BlockPos root;
    private Replant plan;
    private int staged, started, speed, firstCut, lastCut, paid, turn, turnSeeds;
    private int interruptions, pausedTicks, attempts, seek, lastSeek, firstDrop, nearby, claim, pickedAt;
    private int nextLeaf, accelerated, detached, spawned, plantChecks, dropsAtTurn, goneAtTurn = -1;
    private boolean attached, paused, interruptedSearch, planted;

    private enum Source { SHAKE, INCIDENTAL, DECAY }
    private record Leaf(BlockPos pos, int tick) {}
    private final Map<Leaf, Source> cuts = new HashMap<>();
    private final Map<Leaf, Integer> births = new HashMap<>();
    private int firstShake, shakes, firstLog, cutsAtTurn;

    @Override public int limit() { return 7500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, scout);
        if (p == null && staged == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Lost the survival scout");
        int now = server.getTickCount();
        if (staged == 0) {
            if (!p.onGround()) return false;
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty() && p.getInventory().isEmpty(), "Expected fresh SiteLab");
            server.tickRateManager().setTickRate(180);
            SiteStage.put(p, HOME);
            SiteStage.kit(p, Map.of("stone_axe", 1, "bread", 4));
            staged = now;
            return false;
        }
        if (trip == null) {
            if (now - staged >= 30 && p.onGround()) depart(p, now);
            return false;
        }
        int age = now - started;
        check(end != null || tasks.current(scout, id) && tasks.job(scout) == trip, "Lost expedition");
        boolean interrupted = end == null && (!tasks.assigned(scout, trip) || tasks.climbsOut(scout));
        if (interrupted && !paused) interruptions++;
        if (interrupted) pausedTicks++;
        paused = interrupted;
        observe(p, age);
        if (end != null) return verify(p, age);
        if (age >= 7000) throw new AssertionError("Timed out at " + p.blockPosition() + " " + trip.detail() + evidence());
        return false;
    }

    private void depart(EntityPlayerMPFake p, int now) {
        var level = p.level();
        speed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        check(speed > 0 && p.blockPosition().equals(HOME) && p.getInventory().countItem(Items.SPRUCE_LOG) == 0
                && p.getInventory().countItem(Items.SPRUCE_SAPLING) == 0, "Expected ticking world and empty timber pack");
        var claims = tasks.claims();
        claims.reserveYard(new AABB(HOME).inflate(1, 0, 1));
        trip = MaterialTrip.expedition(claims, p, "spruce_log", 45, HOME.offset(-1, 0, -1), HOME.offset(1, 3, 1), 0);
        // Test-only tree after bearing selection. The upper crown is above Replant's five-block shake.
        root = HOME.relative(trip.heading(), DISTANCE);
        level.getChunkAt(root);
        for (int y = 0; y < HEIGHT; y++) level.setBlockAndUpdate(root.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
        for (int y = 0; y <= 3; y++) {
            int radius = Math.min(2, 3 - y);
            for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
                int distance = 1 + y + Math.abs(x) + Math.abs(z);
                if (y == 1 && distance == 6) continue;
                var leaf = root.offset(x, HEIGHT + y, z);
                level.setBlockAndUpdate(leaf, Blocks.SPRUCE_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, distance));
                crown.add(leaf);
            }
        }
        if (low) fringe(p);
        // Count fresh leaf drops at creation, before stacks can merge, fall out of range or get picked up.
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (world != level || end != null || !(entity instanceof ItemEntity drop)
                    || drop.tickCount != 0 || drop.getAge() != 0 || !drop.getItem().is(Items.SPRUCE_SAPLING)
                    || !crown.contains(drop.blockPosition())) return;
            if (firstDrop == 0) firstDrop = level.getServer().getTickCount() - started;
            if (low) births.merge(new Leaf(drop.blockPosition().immutable(), level.getServer().getTickCount() - started),
                    drop.getItem().getCount(), Integer::sum);
            spawned += drop.getItem().getCount();
            drops.add(drop);
        });
        started = now;
        tasks.start(scout, p, id, trip, result -> end = result);
    }

    /** Keep the approach open. Five cells at each height touch the stem or an adjacent leaf. */
    private void fringe(EntityPlayerMPFake p) {
        var ahead = trip.heading();
        for (int y = 3; y <= 5; y++) for (int along = 0; along <= 1; along++) for (int side = -1; side <= 1; side++) {
            if (along == 0 && side == 0) continue;
            var pos = root.above(y).relative(ahead, along).relative(ahead.getClockWise(), side);
            p.level().setBlockAndUpdate(pos, Blocks.SPRUCE_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, along + Math.abs(side)));
            crown.add(pos);
        }
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, entity) -> {
            if (player != p || end != null || !state.is(Blocks.SPRUCE_LEAVES) || !crown.contains(pos)) return;
            int age = p.level().getServer().getTickCount() - started;
            LeafShake shake = plan == null ? null : field(Replant.class, plan, "leaves");
            Map<GlobalPos, Skill> leases = field(Claims.class, tasks.claims(), "holders");
            // The same skill also clears sightlines and frees stranded logs. Only this plan's
            // own leased target, opened with paid timber after felling, is a seed search.
            boolean deliberate = shake != null && shake.active() && pos.equals(field(LeafShake.class, shake, "target"))
                    && leases.get(GlobalPos.of(world.dimension(), pos)) == shake && Replant.looseSpruce(state)
                    && paid > 0 && lastCut > 0 && p.getMainHandItem().is(Items.SPRUCE_LOG)
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG) >= HEIGHT;
            cuts.put(new Leaf(pos.immutable(), age), deliberate ? Source.SHAKE : Source.INCIDENTAL);
            if (deliberate && ++shakes == 1) firstShake = age;
        });
    }

    private void observe(EntityPlayerMPFake p, int age) {
        var stats = p.getStats();
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
        if (!attached && p.blockPosition().closerThan(root, 24)) {
            check(mined == 0 && crown.stream().allMatch(pos -> {
                var state = p.level().getBlockState(pos);
                return state.is(Blocks.SPRUCE_LEAVES) && !state.getValue(BlockStateProperties.PERSISTENT)
                        && state.getValue(BlockStateProperties.DISTANCE) < 7;
            }), "Crown was not attached before felling");
            attached = true;
        }
        if (firstCut == 0 && mined > 0) firstCut = age;
        if (lastCut == 0 && mined == HEIGHT) lastCut = age;
        if (low && firstLog == 0 && stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG) > 0) firstLog = age;
        if (paid == 0 && p.getInventory().countItem(Items.SPRUCE_LOG) == HEIGHT) paid = age;
        if (pickedAt == 0 && stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_SAPLING) > 0) pickedAt = age;
        if (turn == 0 && trip.homebound()) {
            turn = age;
            turnSeeds = p.getInventory().countItem(Items.SPRUCE_SAPLING);
            dropsAtTurn = spawned;
            cutsAtTurn = cuts.size();
            // The small fixture crown lies in one chunk. Never load it to extend the observation.
            if (p.level().isLoaded(root))
                goneAtTurn = (int) crown.stream().filter(pos -> p.level().getBlockState(pos).isAir()).count();
        }
        // Give scheduled neighbour updates time to disconnect the crown. Only the opt-in
        // case adds random ticks, bottom up, two cells per tick, once each. Never reroll loot.
        if (lastCut > 0 && age >= lastCut + 8 && nextLeaf < crown.size()) {
            for (int n = 0; n < 2 && nextLeaf < crown.size(); n++) {
                var pos = crown.get(nextLeaf++);
                check(p.level().isLoaded(pos), "Crown unloaded while checking decay");
                var state = p.level().getBlockState(pos);
                if (!Replant.looseSpruce(state)) continue;
                detached++;
                if (extraTicks) {
                    state.randomTick(p.level(), pos, p.level().getRandom());
                    accelerated++;
                }
            }
        }
        observeSearch(p, age);
    }

    private void observeSearch(EntityPlayerMPFake p, int age) {
        Skill child = field(MaterialTrip.class, trip, "child");
        Replant current = child instanceof Gather gather ? field(Gather.class, gather, "replant") : null;
        if (current != null && current != plan) {
            check(((Gather) child).distantTimber() && (int) field(Replant.class, current, "reserved") == 1,
                    "Missing distant seed reserve");
            attempts++;
            plan = current;
            if (seek == 0) seek = age;
        }
        if (current != null) {
            lastSeek = age;
            if (paused) interruptedSearch = true;
            ItemEntity fallen = field(Replant.class, current, "fallen");
            if (claim == 0 && fallen != null && fallen.isAlive() && drops.contains(fallen)) {
                Map<?, Skill> leases = field(Claims.class, tasks.claims(), "holders");
                if (leases.containsValue(current)) claim = age;
            }
            // Only a proximity/visibility observation. A claim is stronger evidence.
            if (nearby == 0) for (var drop : drops) {
                if (drop.isAlive() && drop.getAge() <= 160 && p.distanceToSqr(drop) <= 16
                        && new AABB(root).inflate(3).intersects(drop.getBoundingBox()) && p.hasLineOfSight(drop)) {
                    nearby = age;
                    break;
                }
            }
        }
        if (plan != null && current == null) {
            plantChecks += (int) field(Replant.class, plan, "index");
            if (plan.plantedAt() != null) planted = true;
            plan = null;
        }
    }

    /** Loot can spawn before the AFTER callback. Join by original cell and server tick, never by proximity. */
    private String fringeEvidence() {
        var candidates = EnumSet.noneOf(Source.class);
        int shakeSeeds = 0, incidentalSeeds = 0, shakeDrop = 0;
        for (var birth : births.entrySet()) {
            int tick = birth.getKey().tick();
            var source = cuts.getOrDefault(birth.getKey(), Source.DECAY);
            if (source == Source.SHAKE) {
                shakeSeeds += birth.getValue();
                if (shakeDrop == 0 || tick < shakeDrop) shakeDrop = tick;
            } else if (source == Source.INCIDENTAL) incidentalSeeds += birth.getValue();
            if (tick <= pickedAt) candidates.add(source);
        }
        // Merged stacks and concurrent drops make attribution ambiguous even when a pickup is real.
        String firstSource = candidates.isEmpty() ? "NONE" : candidates.size() == 1 ? candidates.iterator().next().name() : "MIXED";
        return " firstLogPickup=" + firstLog + " firstShake=" + firstShake + " shakeCuts=" + shakes
                + " incidentalCuts=" + (cuts.size() - shakes) + " decayedAtTurn=" + (goneAtTurn < 0 ? -1 : goneAtTurn - cutsAtTurn)
                + " shakeDrop=" + shakeDrop + " shakeSeeds=" + shakeSeeds + " incidentalSeeds=" + incidentalSeeds
                + " decaySeeds=" + (spawned - shakeSeeds - incidentalSeeds) + " firstPickupSource=" + firstSource;
    }

    private String evidence() {
        return " speed=" + speed + " leaves=" + crown.size() + " detached=" + detached + " extraTicks=" + accelerated
                + " interrupts=" + interruptions + " pausedTicks=" + pausedTicks + " interruptedSearch=" + interruptedSearch
                + " cut=" + firstCut + ".." + lastCut + " paid=" + paid + " attempts=" + attempts + " seek=" + seek
                + ".." + lastSeek + " firstDrop=" + firstDrop + " spawned=" + spawned + " nearby=" + nearby
                + " claim=" + claim + " pickedAt=" + pickedAt + " plantChecks=" + plantChecks + " planted=" + planted
                + " turn=" + turn + " turnSeeds=" + turnSeeds + " goneAtTurn=" + goneAtTurn
                + " dropsAtTurn=" + dropsAtTurn + " farthest=" + trip.farthest() + (low ? fringeEvidence() : "");
    }

    private boolean verify(EntityPlayerMPFake p, int age) {
        var stats = p.getStats();
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_SAPLING);
        int used = stats.getValue(Stats.ITEM_USED, Items.SPRUCE_SAPLING);
        int seeds = p.getInventory().countItem(Items.SPRUCE_SAPLING);
        int logs = p.getInventory().countItem(Items.SPRUCE_LOG);
        String result = seeds > 0 ? "RETURNED" : picked > 0 ? "LOST" : spawned == 0 ? "NO_DROP"
                : claim > 0 ? "CLAIM_MISSED" : firstDrop > lastSeek ? "LATE_DROP"
                : nearby > 0 ? "NEAR_UNCLAIMED" : "NO_NEAR_SIGHT";
        String details = evidence() + " age=" + age + " logs=" + logs + " picked=" + picked + " used=" + used
                + " held=" + seeds + " result=" + result + " end=" + end.status();
        check(end.id().equals(id) && end.agent().equals(scout) && end.status().equals("succeeded")
                && trip.farthest() > 64 && attached && firstCut > 0 && lastCut >= firstCut && paid >= lastCut
                && attempts > 0 && turn >= paid && p.onGround() && p.blockPosition().distSqr(HOME) <= 9
                && !tasks.claims().harvesting(p, root) && logs == HEIGHT
                && stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG) == logs
                && stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG) == logs, "Incomplete return" + details);
        int broken = stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LEAVES);
        if (low) {
            check(broken == cuts.size() && accelerated == 0 && detached > 0 && goneAtTurn >= cutsAtTurn
                    && firstLog >= firstCut && firstLog <= paid, "Unverified natural fringe" + details);
            // An early natural seed can finish the search before the first deliberate cut.
            check(shakes > 0 || pickedAt > 0 && pickedAt <= lastSeek + 1, "No paid shake or early pickup" + details);
        } else check(broken == 0 && detached > 0 && (!extraTicks || accelerated > 0), "Missing isolated leaf decay" + details);
        boolean earlyCut = low && births.keySet().stream().anyMatch(leaf -> leaf.tick() == firstDrop && cuts.containsKey(leaf));
        check((spawned == 0 || firstDrop >= firstCut || earlyCut) && picked <= spawned && picked == seeds + used
                && used == (planted ? 1 : 0)
                && (picked == 0 || seeds >= 1) && seeds >= turnSeeds, "Seed accounting failed" + details);
        check(picked > 0 || claim == 0 || interruptedSearch, "Claimed seed missed without interruption" + details);
        tasks.claims().releaseYard();
        Olympus.LOG.info("LAB_RESULT scene=naturalSpruceSeed case={}{}", scene, details);
        return true;
    }
}
