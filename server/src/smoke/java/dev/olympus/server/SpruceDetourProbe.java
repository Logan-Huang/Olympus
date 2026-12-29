package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A report or a rejected approach alone earns no timber credit. */
public final class SpruceDetourProbe implements SiteLab {
    private static final BlockPos HOME = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final int DISTANCE = 88, HEIGHT = 4, ORDER = 45;
    private final String scene = System.getProperty("olympus.test.labCase", "open");
    private final boolean late = scene.equals("snowLate");
    private final boolean snow = late || scene.equals("snow");
    private final boolean guided = scene.equals("guided");
    private final boolean pair = guided || scene.equals("lowBoughPair");
    private final boolean bough = scene.equals("lowBoughPair") || scene.equals("lowBough");
    private final boolean tracked = snow || bough || guided;
    private final int lip = late ? 7 : 8;
    private final boolean sealed = switch (scene) {
        case "open", "snow", "snowLate", "lowBough", "lowBoughPair", "guided" -> false;
        case "sealed" -> true;
        default -> throw new IllegalArgumentException("Use -PlabCase=open, sealed, snow, snowLate, lowBough, lowBoughPair or guided");
    };
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private MaterialTrip trip;
    private Tasks.Completion end;
    private Gather gather;
    private BlockPos root, approach, violation;
    private Direction side;
    private int staged, speed, departed, children, failures, firstMiss, tread, firstCut, witnessed, returning;
    private boolean visible, recalled;
    private final Set<BlockPos> triggers = new HashSet<>();
    private ForageMap.Patch report;
    private Vec3 last;
    private double walked, closest = DISTANCE, backtrack;
    private int baseSeen, screened, lostSight, repeat, receipt;
    private record ClearRoot(Gather owner, int age, int stageTicks) {}
    private ClearRoot clear;
    private int firstApproach, seenAt, beforeApproach, duringApproach, afterApproach, lostOnApproach;
    private double lostAtRange, firstRejectRange;
    private int approaches, boughSeen;
    private BlockPos boughFeet;
    private double lateral;
    private BlockPos second;
    private final Set<BlockPos> pairCuts = new HashSet<>();
    private int secondSeen, secondCut, completedWalks;
    private record Sample(int tick, int picked, double walkedXZ, int scoutWalks, int trailSize) {}
    private Sample firstPickup, lastPickup, lastScan, childExit, turn;
    private final Set<BlockPos> farTree = new HashSet<>();
    private int bankSeen, firstHint, guidedWalk;

    @Override public int limit() { return 9500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, scout);
        if (p == null && staged == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Lost survival scout");
        int now = server.getTickCount();
        if (staged == 0) {
            if (!p.onGround()) return false;
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty() && p.getInventory().isEmpty(), "Expected a fresh empty SiteLab");
            server.tickRateManager().setTickRate(180);
            SiteStage.put(p, HOME);
            staged = now;
            return false;
        }
        if (trip == null) {
            if (now - staged >= 30 && p.onGround()) depart(p, now);
            return false;
        }
        int age = now - departed;
        var feet = p.blockPosition();
        check(violation == null, "Invalid spruce break at " + violation);
        Skill child = field(MaterialTrip.class, trip, "child");
        if (tracked) traceTravel(p, age, child);
        if (!visible && feet.closerThan(root, 32)) visible = Sight.spots(p, root) || Sight.spots(p, root.above(2));
        if (!tracked && tread == 0 && p.onGround() && feet.getY() == root.getY() - 1) {
            var delta = feet.subtract(root);
            int across = Math.abs(delta.getX() * side.getStepX() + delta.getZ() * side.getStepZ());
            if (across >= 6 && across <= 8 && feet.closerThan(root, 12)) {
                check(!sealed, "Unexpected intermediate landing in sealed case");
                tread = age;
                Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour sideStep={} offset={}", age, delta);
            }
        }
        if (child != gather && gather != null) detached(p, age);
        if (child instanceof Gather cutting) observe(p, cutting, age);
        if (bough || guided) measure(p, age);
        if (returning == 0 && trip.homebound() && child instanceof Walk && feet.distSqr(HOME) > 9)
            returning = age;
        if (end == null) {
            if (age >= 9000 || !tasks.current(scout, id) || !tasks.assigned(scout, trip))
                throw new AssertionError((age >= 9000 ? "Expedition timeout" : "Lost assignment") + " at " + feet + " age=" + age + " children=" + children
                        + " firstMiss=" + firstMiss + " tread=" + tread + " firstCut=" + firstCut
                        + " held=" + p.getInventory().countItem(Items.SPRUCE_LOG) + " action=" + trip.detail() + travelEvidence());
            return false;
        }
        return verify(p, age);
    }

    private void depart(EntityPlayerMPFake p, int now) {
        var level = p.level();
        check(p.blockPosition().equals(HOME) && p.getInventory().isEmpty(), "Expected bare scout at departure");
        // Let production choose first. The bough scene uses a fixed oblique skyline instead.
        trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", ORDER, HOME.offset(-2, 0, -2), HOME.offset(2, 3, 2), 0);
        var ahead = trip.heading();
        side = ahead.getClockWise();
        root = guided ? HOME.south(DISTANCE) : bough ? HOME.offset(-79, 0, -39) : HOME.relative(ahead, DISTANCE).above(snow ? 0 : 2);
        speed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, level.getServer());
        if (guided) {
            // Straight approach from the north. A short turf bluff screens the far tree
            // from the clearing and the first eastward look. Both ends are open.
            for (int d = 0; d <= Sight.VIEW; d += 16) level.getChunkAt(HOME.south(d));
            for (int x = -6; x <= 6; x++) for (int z = 11; z <= 13; z++) {
                int top = HEIGHT - Math.abs(z - 12);
                for (int y = 0; y <= top; y++)
                    level.setBlockAndUpdate(root.offset(x, y, z), (y == top ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
            }
            last = p.position();
        } else if (bough) {
            // Load just the disposable skyline rectangle for the diagonal sight line.
            for (int x = (HOME.getX() - 80) >> 4; x <= HOME.getX() >> 4; x++)
                for (int z = (HOME.getZ() - 40) >> 4; z <= HOME.getZ() >> 4; z++) level.getChunk(x, z);
            // A low bank hides the basal faces from the southeast. Both flanks remain open.
            level.setBlockAndUpdate(root.east(), Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(root.south(), Blocks.GRASS_BLOCK.defaultBlockState());
        } else if (snow) snowBank(p, ahead);
        else crest(p, ahead);
        for (int y = 0; y < HEIGHT; y++) level.setBlockAndUpdate(root.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
        var leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) level.setBlockAndUpdate(root.offset(x, HEIGHT, z), leaves);
        if (bough) {
            level.setBlockAndUpdate(root.above().east(), leaves);
            level.setBlockAndUpdate(root.offset(3, HEIGHT, 1), leaves.setValue(BlockStateProperties.DISTANCE, 5));
        }
        if (pair) {
            // Off the first approach, across open grass. No report or hint for this tree.
            second = guided ? root.offset(4, 0, 28) : root.north(13);
            for (int y = 0; y < HEIGHT; y++) level.setBlockAndUpdate(second.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                level.setBlockAndUpdate(second.offset(x, HEIGHT, z), leaves);
            if (guided) {
                // A low skirt visible to ordinary horizon samples, clear at walking height.
                for (int y = 2; y < HEIGHT; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                    if (x != 0 || z != 0) level.setBlockAndUpdate(second.offset(x, y, z), leaves);
                for (int y = 0; y <= HEIGHT; y++) {
                    int radius = y == HEIGHT ? 2 : y < 2 ? 0 : 1;
                    for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++)
                        farTree.add(second.offset(x, y, z));
                }
            }
        }
        if (late) {
            // A low spruce skirt. Its tip lets the ordinary ten-block canopy approach
            // hand off on top of the ridge. Every leaf has a path of at most six to wood.
            for (int d = 1; d <= 6; d++) {
                int width = Math.min(2, 6 - d);
                for (int z = -width; z <= width; z++)
                    level.setBlockAndUpdate(root.above(3).relative(ahead, -d).relative(side, z),
                            leaves.setValue(BlockStateProperties.DISTANCE, d + Math.abs(z)));
            }
        }
        if (snow || bough) {
            // One skyline look. Only the actual first hit can reach the shared map.
            last = p.position();
            var end = p.getEyePosition().add(bough ? new Vec3(-80, 3, -40)
                    : Vec3.directionFromRotation(late ? -1.35f : -2, ahead.toYRot()).scale(DISTANCE + 2));
            var seen = new OutcropSight(tasks.claims(), "spruce_log", null, null).inspect(p, Sight.ray(p, end));
            check(seen != null && seen.state().is(Blocks.SPRUCE_LEAVES), "No real skyline sighting from " + last);
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour {}={} canopy={}", bough ? "boughEye" : "snowEye", p.getEyePosition(), seen.pos());
        }
        // Read the actual pre-break ray without aiming or changing the event outcome.
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, entity) -> {
            if (player != p || end != null || !state.is(Blocks.SPRUCE_LOG)) return true;
            var to = p.getEyePosition().add(p.getViewVector(1).scale(Math.min(4.5, p.blockInteractionRange())));
            boolean other = pair && inColumn(pos, second);
            if (sealed || (!inColumn(pos) && !other) || !p.onGround() || !Protection.permits(p, pos)
                    || !p.isWithinBlockInteractionRange(pos, 0) || !Sight.hits(Sight.ray(p, to, Sight.RANGE), pos)
                    || !tasks.claims().harvesting(p, pos)) violation = pos.immutable();
            if (firstCut == 0) firstCut = level.getServer().getTickCount() - departed;
            if (pair) {
                pairCuts.add(pos.immutable());
                if (other && secondCut == 0) secondCut = level.getServer().getTickCount() - departed;
            }
            witnessed++;
            return true;
        });
        departed = now;
        tasks.start(scout, p, id, trip, result -> end = result);
    }

    private void crest(EntityPlayerMPFake p, Direction ahead) {
        var level = p.level();
        // A sheer two-block face across the entire short path search. The open case has
        // supported one-high treads to either side. No direct walk can step up the middle.
        for (int along = -7; along <= 5; along++) for (int across = -8; across <= 8; across++) {
            var at = root.relative(ahead, along).relative(side, across);
            boolean crest = along >= -5 && Math.abs(across) <= 5;
            if (crest) {
                level.setBlockAndUpdate(at.below(2), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(at.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            } else if (!sealed && Math.abs(across) >= 6)
                level.setBlockAndUpdate(at.below(2), Blocks.GRASS_BLOCK.defaultBlockState());
        }
    }

    /** Disposable flat-world setup. A stepped ridge gives a view over the snowy lip,
     * then descends behind it. The original walkable floor continues around both ends. */
    private void snowBank(EntityPlayerMPFake p, Direction ahead) {
        var level = p.level();
        for (int d = 16; d <= DISTANCE; d += 16) level.getChunkAt(HOME.relative(ahead, d));
        level.getChunkAt(HOME.relative(ahead, DISTANCE + 2));
        int descent = late ? 14 : 16;
        for (int d = descent; d <= 21; d++) for (int across = -5; across <= 5; across++) {
            var at = root.relative(ahead, -d).relative(side, across);
            level.setBlockAndUpdate(at, Blocks.GRASS_BLOCK.defaultBlockState());
            if (d > descent && d < 21) level.setBlockAndUpdate(at.above(), Blocks.GRASS_BLOCK.defaultBlockState());
        }
        for (int across = -2; across <= 2; across++) {
            var at = root.relative(ahead, -lip).relative(side, across);
            level.setBlockAndUpdate(at, Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(at.above(), Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, late ? 6 : 5));
        }
    }

    private void traceTravel(EntityPlayerMPFake p, int age, Skill child) {
        walked += p.position().subtract(last).horizontalDistance();
        last = p.position();
        if (report == null) {
            report = field(MaterialTrip.class, trip, "lead");
            if (report != null) Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour report={} tick={}", report, age);
        }
        if (receipt == 0 && p.getInventory().countItem(Items.SPRUCE_LOG) > 0) {
            receipt = age;
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour received={} feet={} walked={}", age, p.blockPosition(), walked);
        }
        if (firstCut != 0 || trip.homebound()) return;
        var delta = last.subtract(Vec3.atBottomCenterOf(root));
        double distance = delta.horizontalDistance();
        closest = Math.min(closest, distance);
        backtrack = Math.max(backtrack, distance - closest);
        if (distance > 24) {
            clear = null;
            return;
        }
        if (guided) return;
        if (bough) {
            // Cross-track distance from the nominal (+10,+5) line before any cut.
            lateral = Math.max(lateral, Math.abs(delta.x - 2 * delta.z) / Math.sqrt(5));
            return;
        }
        var hit = late ? Sight.ray(p, Vec3.atCenterOf(root), Sight.VIEW, ClipContext.Fluid.ANY)
                : Sight.ray(p, Vec3.atCenterOf(root));
        boolean blocked = snowHit(p, hit);
        if (late) traceApproach(p, child, hit, blocked, distance, age);
        if (baseSeen == 0 && Sight.hits(hit, root)) baseSeen = age;
        if (lostSight == 0 && blocked) {
            if (baseSeen > 0) lostSight = age;
            if (screened == 0 || lostSight > 0)
                Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour snowRay={} rootSeen={} feet={} hit={}",
                        age, baseSeen, p.blockPosition().subtract(root), hit.getBlockPos().subtract(root));
            if (screened == 0) screened = age;
        }
        if (tread == 0 && p.onGround() && Math.abs(delta.dot(trip.heading().getUnitVec3()) + lip) < .6) {
            tread = age;
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour lipCrossing={} feet={} lateral={}",
                    age, p.blockPosition().subtract(root), delta.dot(side.getUnitVec3()));
        }
    }

    private static boolean snowHit(EntityPlayerMPFake p, BlockHitResult hit) {
        return hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.isInside()
                && p.level().getBlockState(hit.getBlockPos()).is(Blocks.SNOW);
    }

    /** Require consecutive samples of one uninterrupted, claimed first-log approach. */
    private void traceApproach(EntityPlayerMPFake p, Skill child, BlockHitResult base, boolean blocked,
                               double distance, int age) {
        var previous = clear;
        clear = null;
        if (!(child instanceof Gather cutting)
                || !((Enum<?>) field(Gather.class, cutting, "stage")).name().equals("APPROACH")
                || !root.equals(field(Gather.class, cutting, "target"))
                || !root.equals(field(Gather.class, cutting, "column"))) {
            if (blocked && firstApproach == 0 && beforeApproach == 0) beforeApproach = age;
            if (blocked && firstApproach > 0 && afterApproach == 0) afterApproach = age;
            return;
        }
        if (firstApproach == 0) firstApproach = age;
        if (blocked && duringApproach == 0) duringApproach = age;
        if (lostOnApproach != 0 || !firstLog(p, cutting)) return;
        int ticks = field(Gather.class, cutting, "stageTicks");
        if (Sight.hits(base, root)) {
            // Check wood only on a clear ray. On the next tick only the screen may be visible.
            var wood = p.level().getBlockState(root);
            if (wood.is(Blocks.SPRUCE_LOG) && wood.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y)
                clear = new ClearRoot(cutting, age, ticks);
            return;
        }
        if (!blocked || previous == null || previous.owner() != cutting || previous.age() + 1 != age
                || previous.stageTicks() + 1 != ticks || ticks < 1 || ticks >= 120) return;
        var screen = base.getBlockPos();
        var offset = screen.subtract(root.above().relative(trip.heading(), -lip));
        if (offset.getY() != 0 || offset.getX() * trip.heading().getStepX() + offset.getZ() * trip.heading().getStepZ() != 0
                || offset.distSqr(BlockPos.ZERO) > 4 || !Protection.permits(p, screen)
                || tasks.claims().building(screen) || tasks.claims().inYard(screen)) return;
        seenAt = previous.age();
        lostOnApproach = age;
        lostAtRange = distance;
        Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour snowLate approachSeen={} loss={} target={} feet={} snow={} rangeXZ={} stageTicks={}",
                seenAt, age, root, p.position(), screen, distance, ticks);
    }

    private boolean firstLog(EntityPlayerMPFake p, Gather owner) {
        var claims = tasks.claims();
        // Read the exact lease without acquiring it. harvesting() also accepts nearby columns.
        Map<GlobalPos, Skill> holders = field(Claims.class, claims, "holders");
        return holders.get(GlobalPos.of(p.level().dimension(), root)) == owner
                && Protection.permits(p, root) && !claims.building(root) && !claims.inYard(root)
                && Farm.ready(p) && !p.isInPowderSnow && p.getY() >= root.getY()
                && (p.onGround() || (boolean) field(Gather.class, owner, "striding"))
                && owner.collected() == 0 && (int) field(Gather.class, owner, "outstanding") == 0
                && field(Gather.class, owner, "stump") == null && field(Gather.class, owner, "tree") == null
                && field(Gather.class, owner, "temporary") == null && !(boolean) field(Gather.class, owner, "lowering");
    }

    private boolean covered() {
        return firstApproach > 0 && seenAt >= firstApproach && lostOnApproach == seenAt + 1
                && lostAtRange >= 12 && lostAtRange <= 18;
    }

    // Count the local Scout's walk starts across child replacements, separately from actual travel.
    private Sample sample(EntityPlayerMPFake p, int age) {
        int walks = completedWalks;
        if (gather != null) {
            Scout local = field(Gather.class, gather, "scout");
            walks += (int) field(Scout.class, local, "walks");
        }
        List<BlockPos> trail = field(MaterialTrip.class, trip, "path");
        return new Sample(age, p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG), walked, walks, trail.size());
    }

    private boolean witnessedFarTree(Survey survey) {
        if (survey == null) return false;
        Map<BlockPos, Boolean> leads = field(Survey.class, survey, "leads");
        return farTree.stream().anyMatch(leads::containsKey);
    }

    /** Observe only. Include the travelling sweep and expedition memory so an old
     * sighting rediscovered on a later scan cannot stand in for a new lead. */
    private void traceGuide(EntityPlayerMPFake p, int age) {
        // The trip may look for the second tree itself, on a leg of its own. Both trees have to be paid for all the same, see verify.
        if (childExit != null) return;
        if (trip.homebound() || secondCut != 0)
            throw new AssertionError("Left first gather or cut before guided walk at " + age + travelEvidence());
        Survey survey = gather == null ? null : field(Gather.class, gather, "survey");
        Scout local = gather == null ? null : field(Gather.class, gather, "scout");
        Scout.Recheck paid = local == null ? null : field(Scout.class, local, "recheck");
        int starts = paid == null ? -1 : (int) field(Scout.class, local, "walks") - paid.paidAt();
        if (firstHint == 0) {
            Map<UUID, ?> views = field(FieldOfView.class, tasks.claims().vision, "observers");
            var view = views.get(p.getUUID());
            Map<BlockPos, ?> cells = view == null ? Map.of() : field(view.getClass(), view, "cells");
            if (farTree.stream().anyMatch(cells::containsKey) || witnessedFarTree(survey)
                    || gather != null && witnessedFarTree(field(Gather.class, gather, "ahead"))) {
                firstHint = age;
                Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour firstHint={} starts={} feet={}", age, starts, p.position());
                check(starts == 2 && bankSeen > 0, "Far spruce previously visible or missed on last look" + travelEvidence());
            }
        }
        if (starts < 2) return;
        if (starts == 2 && bankSeen == 0 && local.travelling()) {
            var hit = Sight.throughLeaves(p, Vec3.atCenterOf(second.above()));
            check(hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.isInside()
                    && p.level().getBlockState(hit.getBlockPos()).is(Blocks.DIRT)
                    && Math.abs(hit.getBlockPos().getZ() - root.getZ() - 12) <= 1, "Missing bluff at first lookout " + p.position());
            bankSeen = age;
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour bankSeen={} hit={} feet={}", age, hit.getBlockPos(), p.position());
        }
        // A travelling glimpse counts only if the survey still sees a permitted lead at the second stop.
        if (starts == 2 && firstHint > 0 && secondSeen == 0 && !local.travelling()
                && ((Enum<?>) field(Gather.class, gather, "stage")).name().equals("SCOUT")) {
            var seen = farHit(p, survey, p.position(), null);
            if (seen != null) {
                secondSeen = age;
                Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour secondSeen={} surveyHit={} feet={}", age, seen, p.position());
            }
        }
        if (starts != 3 || !local.travelling()) return;
        Vec3 origin = field(Scout.class, local, "walkStart");
        Vec3 direction = field(Scout.class, local, "direction");
        check(secondSeen > 0 && lastScan != null && lastScan.picked() == HEIGHT && paid.paidAt() == lastScan.scoutWalks()
                && paid.log() == Items.SPRUCE_LOG && p.getInventory().countItem(Items.SPRUCE_LOG) == HEIGHT
                && field(Scout.class, local, "mapped") == null && origin.distanceTo(Vec3.atBottomCenterOf(second)) > Sight.RANGE,
                "Expected a fresh lead beyond direct gathering range at " + origin + travelEvidence());
        // Match the actual third bearing to a permitted, currently visible survey hit.
        var hit = farHit(p, survey, origin, direction);
        check(hit != null, "Third walk lacked a witnessed spruce bearing at " + origin + travelEvidence());
        guidedWalk = age;
        Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour guidedWalk={} starts={} surveyHit={} log={} feet={} paidScan={}",
                age, starts, hit, survey.directTrunk(hit), origin, lastScan);
    }

    private BlockPos farHit(EntityPlayerMPFake p, Survey survey, Vec3 origin, Vec3 direction) {
        Map<BlockPos, Boolean> leads = field(Survey.class, survey, "leads");
        for (var pos : farTree) {
            var log = leads.get(pos);
            if (log == null || direction != null && direction.dot(Vec3.atCenterOf(pos).subtract(origin).horizontal().normalize()) < .9999
                    || !Protection.permits(p, pos) || tasks.claims().building(pos) || tasks.claims().inYard(pos)
                    || !(log ? Sight.spots(p, pos) : Sight.sees(p, pos))) continue;
            var state = p.level().getBlockState(pos);
            if (log ? !state.is(Blocks.SPRUCE_LOG) || !Survey.trunk(state)
                    : !state.is(Blocks.SPRUCE_LEAVES) || state.getValue(BlockStateProperties.PERSISTENT)) continue;
            return pos;
        }
        return null;
    }

    private void measure(EntityPlayerMPFake p, int age) {
        if (guided && guidedWalk == 0) traceGuide(p, age);
        if (!guided && pair && gather != null && secondSeen == 0 && secondCut == 0 && p.blockPosition().closerThan(root, 7)) {
            // A real survey hit with a fresh line of sight from the first tree, before any second cut.
            Survey survey = field(Gather.class, gather, "survey");
            for (int y = 0; y < HEIGHT; y++) {
                var pos = second.above(y);
                if (!survey.directTrunk(pos) || !Protection.permits(p, pos) || !Sight.spots(p, pos)) continue;
                var wood = p.level().getBlockState(pos);
                if (!wood.is(Blocks.SPRUCE_LOG) || !Survey.trunk(wood)) continue;
                secondSeen = age;
                Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour secondSeen={} trunk={} feet={} child={}",
                        age, pos, p.blockPosition(), children);
                break;
            }
        }
        int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
        if (picked > (lastPickup == null ? 0 : lastPickup.picked())) {
            lastPickup = sample(p, age);
            if (firstPickup == null) firstPickup = lastPickup;
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour pickup={} feet={}", lastPickup, p.blockPosition());
        }
        if (gather != null && picked > 0 && (lastScan == null || picked > lastScan.picked())
                && p.onGround() && gather.canReceiveWood() && gather.collected() > 0
                && ((Enum<?>) field(Gather.class, gather, "stage")).name().equals("SCAN")) {
            lastScan = sample(p, age);
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour paidScan={} feet={}", lastScan, p.blockPosition());
        }
        if (turn == null && trip.homebound()) {
            turn = sample(p, age);
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour turn={} feet={}", turn, p.blockPosition());
        }
    }

    private String travelEvidence() {
        if (bough || guided) return (guided ? " guided=true bankSeen=" + bankSeen + " firstHint=" + firstHint + " guidedWalk=" + guidedWalk
                : " lowBough=true") + " report=" + report + " approaches=" + approaches + " boughSeen=" + boughSeen
                + " offset=" + boughFeet + " repeatTriggers=" + repeat + " closestXZ=" + closest
                + " lateralXZ=" + lateral + " backtrackXZ=" + backtrack + " walkedXZ=" + walked + " receipt=" + receipt
                + " firstPickup=" + firstPickup + " lastPickup=" + lastPickup + " lastPaidScan=" + lastScan
                + " childExit=" + childExit + " turn=" + turn
                + (pair ? " secondSeen=" + secondSeen + " secondCut=" + secondCut + " distinctCuts=" + pairCuts.size() : "");
        return snow ? " snow=true report=" + report + " baseSeen=" + baseSeen + " screened=" + screened
                + " lostSight=" + lostSight + " repeatTriggers=" + repeat + " closestXZ=" + closest
                + " backtrackXZ=" + backtrack + " walkedXZ=" + walked + " receipt=" + receipt
                + (late ? " snowLate=true firstApproach=" + firstApproach + " baseSnowBefore=" + beforeApproach
                + " targetSnowDuring=" + duringApproach + " baseSnowAfter=" + afterApproach
                + " lostOnApproach=" + lostOnApproach + " lostAtRangeXZ=" + lostAtRange
                + " approachSeen=" + seenAt + " firstRejectRangeXZ=" + firstRejectRange
                + " covered=" + covered() : "") : "";
    }

    private boolean inColumn(BlockPos pos) {
        return inColumn(pos, root);
    }

    private static boolean inColumn(BlockPos pos, BlockPos base) {
        return pos != null && pos.getX() == base.getX() && pos.getZ() == base.getZ()
                && pos.getY() >= base.getY() && pos.getY() < base.getY() + HEIGHT;
    }

    private void observe(EntityPlayerMPFake p, Gather cutting, int age) {
        if (gather == null) {
            gather = cutting;
            failures = field(MaterialTrip.class, trip, "failures");
            TimberCut order = field(Gather.class, gather, "cut");
            check(children > 0 || order.minimum() == ORDER, "Wrong first timber order");
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour child={} tick={} feet={} requested={} visible={}",
                    ++children, age, p.blockPosition(), order.minimum(), visible);
            if (tracked) {
                OutcropSight.Find trigger = field(MaterialTrip.class, trip, "target");
                ForageMap.Patch active = field(MaterialTrip.class, trip, "lead");
                boolean reused = trigger != null && !triggers.add(trigger.pos());
                if (reused) repeat++;
                Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour child={} trigger={} reused={} lead={} original={} walkedXZ={}",
                        children, trigger == null ? null : trigger.pos(), reused, active, report != null && report.equals(active), walked);
            }
        }
        if (bough && firstCut == 0) traceBough(p, cutting, age);
        if (firstMiss != 0 || firstCut != 0) return;
        Enum<?> stage = field(Gather.class, gather, "stage");
        if (inColumn(approach) && stage.name().equals("SCAN")) {
            Set<BlockPos> skipped = field(Gather.class, gather, "skipped");
            BankSides banks = field(Gather.class, gather, "banks");
            // The first miss at a bank leaves the tree open for a try from another side.
            if ((skipped.contains(approach) || banks.same(approach, p.blockPosition())) && (int) field(Gather.class, gather, "attempts") > 0) {
                firstMiss = age;
                if (late) {
                    firstRejectRange = p.position().subtract(Vec3.atCenterOf(approach)).horizontalDistance();
                    Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour snowLate rejected={} rangeXZ={}", age, firstRejectRange);
                }
                Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour rejected={} log={} feet={} outOfReach={} held={}",
                        age, approach.subtract(root), p.blockPosition().subtract(root), tasks.claims().vision.givenUp.times(approach, p.level().getServer().getTickCount()) > 0,
                        p.getInventory().countItem(Items.SPRUCE_LOG));
            }
        }
        approach = stage.name().equals("APPROACH") ? field(Gather.class, gather, "target") : null;
    }

    /** Sample the same claimed approach and same eye for both rays. Neither ray aims the player. */
    private void traceBough(EntityPlayerMPFake p, Gather cutting, int age) {
        if (!((Enum<?>) field(Gather.class, cutting, "stage")).name().equals("APPROACH")) return;
        BlockPos target = field(Gather.class, cutting, "target");
        if (!inColumn(target)) return;
        int ticks = field(Gather.class, cutting, "stageTicks");
        var offset = p.blockPosition().subtract(target);
        if (ticks == 0) {
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour approach={} child={} tick={} log={} feet={}",
                    ++approaches, children, age, target.subtract(root), offset);
            return;
        }
        if (boughSeen != 0 || !target.equals(root.above()) || !p.onGround() || offset.getY() != -1
                || Math.abs(offset.getX() - 10) > 1 || Math.abs(offset.getZ() - 5) > 1) return;
        Map<GlobalPos, Skill> holders = field(Claims.class, tasks.claims(), "holders");
        if (holders.get(GlobalPos.of(p.level().dimension(), target)) != cutting
                || !Protection.permits(p, target) || !Protection.permits(p, target.east())) return;
        var center = Vec3.atCenterOf(target);
        var front = Sight.ray(p, center, Sight.RANGE);
        if (!Sight.hits(front, target.east()) || !Sight.hits(Sight.throughLeaves(p, center), target)) return;
        var leaf = p.level().getBlockState(front.getBlockPos());
        var wood = p.level().getBlockState(target);
        if (!leaf.is(Blocks.SPRUCE_LEAVES) || leaf.getValue(BlockStateProperties.PERSISTENT)
                || leaf.getValue(BlockStateProperties.DISTANCE) != 1 || !wood.is(Blocks.SPRUCE_LOG) || !Survey.trunk(wood)) return;
        visible = true;
        boughSeen = age;
        boughFeet = offset;
        Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour lowBough={} child={} stageTicks={} spotted={} firstHit={} feet={} rangeXZ={}",
                age, children, ticks, target, front.getBlockPos(), offset, p.position().subtract(center).horizontalDistance());
    }

    private void detached(EntityPlayerMPFake p, int age) {
        if (bough || guided) {
            childExit = sample(p, age);
            completedWalks = childExit.scoutWalks();
            Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour child={} exit={} feet={}", children, childExit, p.blockPosition());
        }
        // Only Gather.fail writes reason. A trip interrupt alone is not a failed gather.
        String reason = field(Gather.class, gather, "reason");
        int misses = (int) field(MaterialTrip.class, trip, "failures") - failures;
        int held = p.getInventory().countItem(Items.SPRUCE_LOG);
        Enum<?> stage = field(Gather.class, gather, "stage");
        int stageTicks = field(Gather.class, gather, "stageTicks");
        Olympus.LOG.info("LAB_PROGRESS scene=spruceDetour childEnd={} tick={} stage={} stageTicks={} failed={} "
                        + "reason={} bare={} credited={} held={} failuresAdded={}", children, age, stage, stageTicks,
                !reason.isEmpty(), reason.isEmpty() ? "detached" : reason, gather.bare(), gather.collected(), held, misses);
        if (sealed && !recalled && !reason.isEmpty() && misses > 0 && firstMiss > 0) {
            check(held == 0 && gather.collected() == 0 && end == null, "Invalid sealed rejection");
            // Test-only bound on further exploration. The normal return must still walk all the way home.
            trip.recall();
            recalled = true;
        }
        gather = null;
        approach = null;
    }

    private boolean verify(EntityPlayerMPFake p, int age) {
        int mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
        int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
        int held = p.getInventory().countItem(Items.SPRUCE_LOG);
        String evidence = " age=" + age + " feet=" + p.blockPosition() + " visible=" + visible + " firstMiss=" + firstMiss
                + " tread=" + tread + " firstCut=" + firstCut + " mined=" + mined + " picked=" + picked
                + " held=" + held + " return=" + returning + " end=" + end + travelEvidence();
        check(end.id().equals(id) && end.agent().equals(scout) && visible && trip.farthest() > 64
                && (tracked ? children > 0 && (bough || guided || report != null) && returning > 0 : firstMiss > 0 && returning > firstMiss)
                && p.onGround() && p.blockPosition().distSqr(HOME) <= 9
                && !tasks.claims().harvesting(p, root) && end.status().equals("succeeded"), "Incomplete return" + evidence);
        if (late) check(covered() && firstCut > lostOnApproach, "Missing claimed snow transition at 12–18 blocks" + evidence);
        if (bough) check(boughSeen > 0 && firstCut > boughSeen, "Missing claimed second log behind east bough" + evidence);
        if (pair) check((guided && children > 1 && secondCut > 0 || secondSeen > 0 && secondCut > secondSeen) && pairCuts.size() == 2 * HEIGHT
                && held == 2 * HEIGHT && !tasks.claims().harvesting(p, second), "Missing witnessed second harvest" + evidence);
        if (guided) check((children > 1 || bankSeen > 0 && firstHint > bankSeen && firstHint <= secondSeen && secondSeen < guidedWalk
                && guidedWalk < secondCut)
                && turn != null && lastPickup != null && lastPickup.tick() < turn.tick() && turn.picked() == held,
                "Expected guided third walk and both paid trees before turn" + evidence);
        if (sealed)
            check(recalled && firstCut == 0 && witnessed == 0 && mined == 0 && picked == 0 && held == 0
                    && end.detail().contains("called back"), "Expected empty recall" + evidence);
        else
            check(!recalled && (tracked ? firstCut > 0 && receipt >= firstCut && returning >= receipt
                            : tread > firstMiss && firstCut > tread) && witnessed == mined && mined <= (pair ? 2 * HEIGHT : HEIGHT)
                    && held > 0 && held == picked && picked <= mined && end.detail().contains("returned with"),
                    "Expected paid partial return" + evidence);
        if (bough || guided) {
            // These clearings have no further tree once the final column is paid.
            check(picked == (pair ? 2 : 1) * HEIGHT && lastPickup != null && lastScan != null && turn != null
                    && lastScan.picked() == picked && turn.picked() == picked
                    && lastPickup.tick() <= lastScan.tick() && lastScan.tick() <= turn.tick(),
                    "Missing final paid scan before return" + evidence);
            // A leftover leaf from the second tree must not start a fresh Gather. The second tree itself may, once the crew knows of it.
            if (guided) check(children <= 2 && childExit != null && childExit.picked() == picked
                    && lastPickup.picked() == picked && childExit.scoutWalks() == turn.scoutWalks(),
                    "Expected at most one gather for each paid tree, got " + children + " children" + evidence);
            int starts = turn.scoutWalks() - (guided ? lastPickup : lastScan).scoutWalks();
            check(starts >= 0 && starts <= 2, "Expected at most two walks after final payment, got " + starts + evidence);
        }
        p.level().getGameRules().set(GameRules.RANDOM_TICK_SPEED, speed, p.level().getServer());
        Olympus.LOG.info("LAB_RESULT scene=spruceDetour sealed={} testRecall={} children={} farthest={}{}",
                sealed, recalled, children, trip.farthest(), evidence);
        return true;
    }
}
