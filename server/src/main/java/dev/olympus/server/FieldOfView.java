package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.LinkedHashSet;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;

/** A short-lived view, per observer. Every entry is the first hit from a real eye ray.
 * Direct queries through Sight are available immediately, even between background samples. */
final class FieldOfView {
    final ForageMap forage = new ForageMap();
    final VillageFinds villages = new VillageFinds();
    final PyramidFinds pyramids = new PyramidFinds();
    final TreasureFinds treasure = new TreasureFinds();
    /** What the ground is like around the crew, out of the same rays. */
    final LandMap land = new LandMap();
    private record Seen(BlockState state, int tick) {}
    private final Map<UUID, View> observers = new LinkedHashMap<>();
    private final Map<BlockPos, UUID> incoming = new java.util.HashMap<>();
    private final LinkedHashMap<BlockPos,Integer> patrols = new LinkedHashMap<>();
    private static final int LIMIT = 12288;
    private static final int MEMORY = 1200;
    private static final int FRONTIER = 1536;
    private static final Direction[] SIDES = Direction.values();
    private Discoveries discoveries;
    void share(Discoveries discoveries) { this.discoveries = discoveries; }
    static Discoveries.Witness witness(net.minecraft.server.level.ServerPlayer viewer, BlockPos at) {
        // A visitor's sight counts too, and stays anonymous.
        var name = viewer instanceof EntityPlayerMPFake ? viewer.getGameProfile().name() : null;
        return new Discoveries.Witness(name != null && name.startsWith("AI.") ? name.substring(3) : null,
                new Discoveries.Spot(viewer.level().dimension().identifier().toString(), at.getX(), at.getY(), at.getZ()));
    }
    private static final int[] PITCH = {0, -5, 7, -13, 15, -22, 28, -37, 48, -65, 72, -2};
    private static final class View {
        final LinkedHashMap<BlockPos, Seen> cells = new LinkedHashMap<>();
        final Map<String, LinkedHashSet<BlockPos>> byBlock = new java.util.HashMap<>();
        final LinkedHashSet<BlockPos> edges = new LinkedHashSet<>();
        final LinkedHashSet<BlockPos> trunks = new LinkedHashSet<>();
        final LinkedHashSet<BlockPos> ores = new LinkedHashSet<>();
        final LinkedHashMap<BlockPos,Integer> checked = new LinkedHashMap<>();
        int pass;

        void forget(BlockPos pos) {
            var old = cells.remove(pos);
            if (old == null) return;
            var set = byBlock.get(id(old.state()));
            set.remove(pos);
            if (set.isEmpty()) byBlock.remove(id(old.state()));
            trunks.remove(pos);
            ores.remove(pos);
        }

        void remember(BlockPos pos, BlockState state, int tick) {
            var previous = cells.get(pos);
            if (previous == null || previous.state() != state) {
                if (previous != null) forget(pos);
                String block = id(state);
                byBlock.computeIfAbsent(block, ignored -> new LinkedHashSet<>()).add(pos);
                if (state.is(BlockTags.OVERWORLD_NATURAL_LOGS)
                        && state.getOptionalValue(BlockStateProperties.AXIS).orElse(null) == Direction.Axis.Y)
                    trunks.add(pos);
                if (Excavate.ore(state)) ores.add(pos);
                // Neighbours are directions to look, never reads of adjacent world data.
                for (var side : SIDES) {
                    var next = pos.relative(side);
                    if (!cells.containsKey(next) && edges.size() < FRONTIER) edges.add(next);
                }
            }
            cells.putLast(pos, new Seen(state, tick));
            if (cells.size() > LIMIT) forget(cells.firstEntry().getKey());
        }
    }

    static String id(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
    }

    void fieldSource(BlockState state, BlockPos pos, int tick) {
        var item = id(state);
        if (item.equals("grass_block") || item.equals("short_grass")
                || state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(false)) return;
        if (item.equals("clay")) item = "clay_ball";
        if (!WildSource.at(item).isEmpty() || FieldMaterials.source(item) || item.equals("moss_carpet")
                || item.equals("muddy_mangrove_roots") || item.endsWith("_log") && HouseEnvelope.log(item)
                && state.getOptionalValue(BlockStateProperties.AXIS).orElse(null) == Direction.Axis.Y)
            forage.remember(item, pos.getX(), pos.getY(), pos.getZ(), tick);
    }

    /** An expedition ray may be the only glimpse of a trunk between two
     * background sweeps. Keep the actual hit for Gather's normal recheck. */
    void fieldHit(EntityPlayerMPFake p, BlockState state, BlockPos pos, String block) {
        if (p.level() != p.level().getServer().overworld()) return;
        int tick = p.level().getServer().getTickCount();
        fieldSource(state, pos, tick);
        if (Survey.trunk(state) || state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true))
            observers.computeIfAbsent(p.getUUID(), ignored -> new View()).remember(pos.immutable(), state, tick);
        else if (!block.endsWith("mangrove_roots")) return;
        if (discoveries != null) discoveries.seen(block, () -> witness(p, pos));
    }

    void observe(EntityPlayerMPFake p) {
        if (p.level() != p.level().getServer().overworld()) {
            observers.remove(p.getUUID());
            if (discoveries != null) glimpse(p);
            return;
        }
        var view = observers.computeIfAbsent(p.getUUID(), ignored -> new View());
        var eye = p.getEyePosition();
        var finishes = FinishReceipt.archive(p.level());
        finishes.revisit(p);
        int now = p.level().getServer().getTickCount();
        int turn = view.pass++;
        boolean checkedShore = false;
        // Interleave all quadrants while walking. Do not rotate the player's head.
        for (int i = 0; i < 24; i++) {
            Vec3 end;
            BlockPos probe = null;
            if (i >= 16 && !view.edges.isEmpty()) {
                probe = view.edges.removeFirst();
                end = Vec3.atCenterOf(probe);
                if (eye.distanceToSqr(end) > Sight.VIEW * Sight.VIEW) continue;
            } else {
                // Four quarter-turns sweep distant vertical faces at eye height.
                // Stagger subsequent rotations to catch narrow gaps between leaves.
                float yaw = (turn * 37L % 360 + i * 30) % 360 + (turn / 360 % 4) * 0.25f;
                int pitch = PITCH[(i + turn / 30) % PITCH.length];
                if (i >= 12) {
                    yaw = (turn * 17L % 90 + i * 90) % 360 + (turn / 90 % 4) * .25f;
                    pitch = 0;
                }
                end = eye.add(Vec3.directionFromRotation(pitch, yaw).normalize().scale(Sight.VIEW));
            }
            var hit = Sight.ray(p, end, Sight.VIEW, ClipContext.Fluid.ANY);
            if (hit == null || hit.isInside()) continue;
            if (hit.getType() != HitResult.Type.BLOCK) {
                if (probe != null) view.forget(probe);
                continue;
            }
            var pos = hit.getBlockPos().immutable();
            if (!Protection.permits(p, pos)) { view.forget(pos); continue; }
            var state = p.level().getBlockState(pos);
            finishes.seen(pos,state);
            fieldSource(state, pos, now);
            villages.seen(p, pos, state, now);
            pyramids.seen(p, pos, state, hit.getDirection(), now);
            treasure.seen(p, pos, state, now);
            if (!checkedShore && TreasureFinds.shore(state) && p.blockPosition().distSqr(pos) <= 12 * 12) {
                treasure.lookForWater(p, pos, turn, now);
                checkedShore = true;
            }
            view.remember(pos,state,now);
            if (hit.getDirection() == Direction.UP) land.seen(pos.getX(), pos.getY(), pos.getZ(), id(state));
            if (discoveries != null) discoveries.seen(id(state), () -> witness(p, pos));
            KnownSpawners.seen(p, pos, state);
        }
        for (int i = 0; i < 32 && !view.cells.isEmpty() && now - view.cells.firstEntry().getValue().tick() > MEMORY; i++)
            view.forget(view.cells.firstEntry().getKey());
    }

    /** In the Nether and the End a few of the same rays teach the crew what is there. No place is remembered. */
    private void glimpse(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isSpectator() || p.isSleeping()) return;
        int turn = p.level().getServer().getTickCount();
        var eye = p.getEyePosition();
        for (int i = 0; i < 8; i++) {
            float yaw = (turn * 37L + i * 45) % 360, pitch = PITCH[(i + turn / 30) % PITCH.length];
            var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(pitch, yaw).normalize().scale(Sight.VIEW)), Sight.VIEW, ClipContext.Fluid.ANY);
            if (hit == null || hit.isInside() || hit.getType() != HitResult.Type.BLOCK) continue;
            var pos = hit.getBlockPos().immutable();
            if (Protection.permits(p, pos)) discoveries.seen(id(p.level().getBlockState(pos)), () -> witness(p, pos));
        }
    }

    /** Blocks of these kinds in here that one of the crew has lately seen. Only those kinds are gone through. */
    java.util.List<BlockPos> made(net.minecraft.world.phys.AABB ground, java.util.function.Predicate<String> made) {
        var found = new java.util.ArrayList<BlockPos>();
        for (var view : observers.values()) for (var kind : view.byBlock.entrySet())
            if (made.test(kind.getKey())) for (var pos : kind.getValue()) if (ground.contains(Vec3.atCenterOf(pos))) found.add(pos);
        return found;
    }

    /** Answers refer to recent sightings, including reports from the rest of the crew. */
    BlockPos locate(EntityPlayerMPFake p, String wanted, Claims claims) { return locate(p, wanted, claims, pos -> false); }

    /** Rock that somebody can dig from the grass. What lies in the bank of a pond or down in a hole does not count, see {@link LandMap#sunken}. */
    BlockPos rock(EntityPlayerMPFake p, Claims claims) { return locate(p, "stone", claims, pos -> land.sunken(pos.getX(), pos.getY(), pos.getZ(), p.getBlockY())); }

    private BlockPos locate(EntityPlayerMPFake p, String wanted, Claims claims, java.util.function.Predicate<BlockPos> not) {
        if (p.level() != p.level().getServer().overworld()) return null;
        int now = p.level().getServer().getTickCount();
        BlockPos nearest = null;
        double best = Sight.VIEW * Sight.VIEW + .01;
        var names = wanted.endsWith("_ore") ? java.util.List.of(wanted, "deepslate_" + wanted) : java.util.List.of(wanted);
        for (var view : observers.values()) for (var name : names) {
            var matches = view.byBlock.get(name);
            if (matches == null) continue;
            int budget = 128;
            for (var pos : matches.reversed()) {
                if (budget-- == 0) break;
                double d = pos.distSqr(p.blockPosition());
                if (d >= best || now - view.cells.get(pos).tick() > MEMORY || !Protection.permits(p,pos)
                        || name.endsWith("_log") && (claims.building(pos) || claims.inYard(pos)) || not.test(pos)) continue;
                nearest = pos;
                best = d;
            }
        }
        return nearest;
    }

    /** Heads of the beds anyone on the crew has seen lately within {@code radius}, nearest first.
     * Uses only the remembered first hits of real eye rays. A bed seen occupied stays out of the list. */
    java.util.List<BlockPos> beds(EntityPlayerMPFake p, int radius) {
        if (p.level() != p.level().getServer().overworld()) return java.util.List.of();
        int now = p.level().getServer().getTickCount();
        var heads = new LinkedHashSet<BlockPos>();
        for (var view : observers.values()) for (var entry : view.byBlock.entrySet()) {
            if (!entry.getKey().endsWith("_bed")) continue;
            for (var pos : entry.getValue()) {
                var seen = view.cells.get(pos);
                if (seen == null || now - seen.tick() > MEMORY || !(seen.state().getBlock() instanceof net.minecraft.world.level.block.BedBlock)
                        || seen.state().getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED)
                        || pos.distSqr(p.blockPosition()) > (double) radius * radius || !Protection.permits(p, pos)) continue;
                heads.add(seen.state().getValue(net.minecraft.world.level.block.BedBlock.PART)
                        == net.minecraft.world.level.block.state.properties.BedPart.HEAD ? pos
                        : pos.relative(seen.state().getValue(net.minecraft.world.level.block.BedBlock.FACING)).immutable());
            }
        }
        return heads.stream().sorted(java.util.Comparator.comparingDouble(p.blockPosition()::distSqr)).toList();
    }

    /** The lower halves of wooden doors that anyone on the crew saw standing open lately, nearest first. */
    java.util.List<BlockPos> openDoors(EntityPlayerMPFake p, int radius) {
        if (p.level() != p.level().getServer().overworld()) return java.util.List.of();
        int now = p.level().getServer().getTickCount();
        var latest = new java.util.HashMap<BlockPos, Seen>();
        for (var view : observers.values()) for (var entry : view.byBlock.entrySet()) {
            if (!entry.getKey().endsWith("_door")) continue;
            for (var pos : entry.getValue()) {
                var seen = view.cells.get(pos);
                if (seen == null || now - seen.tick() > MEMORY || !seen.state().is(BlockTags.WOODEN_DOORS)
                        || pos.distSqr(p.blockPosition()) > (double) radius * radius || !Protection.permits(p, pos)) continue;
                var foot = seen.state().getValue(net.minecraft.world.level.block.DoorBlock.HALF)
                        == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER ? pos : pos.below();
                latest.merge(foot, seen, (one, two) -> one.tick() >= two.tick() ? one : two);
            }
        }
        latest.values().removeIf(seen -> !seen.state().getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
        return latest.keySet().stream().sorted(java.util.Comparator.comparingDouble(p.blockPosition()::distSqr)).toList();
    }

    /** Natural leaves and logs this worker saw overhead a moment ago, newest first. Directions to look, never terrain reads. */
    java.util.List<BlockPos> crowns(EntityPlayerMPFake p, int limit) {
        var view = observers.get(p.getUUID());
        if (view == null) return java.util.List.of();
        int now = p.level().getServer().getTickCount();
        var found = new java.util.ArrayList<BlockPos>();
        for (var entry : view.byBlock.entrySet()) {
            if (!entry.getKey().endsWith("_leaves") && !entry.getKey().endsWith("_log")) continue;
            int budget = limit;
            for (var pos : entry.getValue().reversed()) {
                if (budget-- == 0) break;
                int rise = pos.getY() - p.getBlockY();
                if (rise >= 2 && rise <= 40 && pos.distSqr(p.blockPosition()) <= 48 * 48
                        && now - view.cells.get(pos).tick() <= 200) found.add(pos);
            }
        }
        return found;
    }

    /** Small, recent set of candidate columns. No terrain reads, even when the report is stale. */
    java.util.List<BlockPos> reeds(EntityPlayerMPFake p) {
        var view = observers.get(p.getUUID());
        if (view == null) return java.util.List.of();
        var seen = view.byBlock.get("sugar_cane");
        if (seen == null) return java.util.List.of();
        int now = p.level().getServer().getTickCount();
        return seen.reversed().stream().limit(64)
                .filter(pos -> now - view.cells.get(pos).tick() <= 400 && pos.distSqr(p.blockPosition()) <= 24 * 24
                        && Math.abs(pos.getY() - p.getBlockY()) <= 4)
                .sorted(java.util.Comparator.comparingDouble(p.blockPosition()::distSqr)).limit(8).toList();
    }

    /** A direct, visible ledge takes precedence over wandering in search of a quarry.
     * The approach is only a waypoint. Mining still needs a fresh view, tool and safe pickup. */
    Skill ledge(EntityPlayerMPFake p, Claims claims) {
        return ledge(p, claims, false);
    }

    Skill ledge(EntityPlayerMPFake p, Claims claims, boolean miningTrip) {
        var view = observers.get(p.getUUID());
        if (view == null || p.level() != p.level().getServer().overworld() || p.getInventory().getFreeSlot() < 0) return null;
        int tick = p.level().getServer().getTickCount();
        BlockPos best = null;
        int budget = 48;
        double distance = Sight.VIEW * Sight.VIEW;
        for (var pos : view.ores.reversed()) {
            if (budget-- == 0) break;
            double d = pos.distSqr(p.blockPosition());
            if (d < 9 || d > distance || Math.abs(pos.getY() - p.getBlockY()) > 4 || incoming.containsKey(pos)
                    || view.checked.getOrDefault(pos, 0) > tick || claims.inYard(pos) || claims.building(pos)) continue;
            var seen = view.cells.get(pos);
            if (seen == null || tick - seen.tick() > 400 || !Excavate.ore(seen.state())
                    || !Protection.permits(p,pos) || Excavate.pick(p,seen.state()) < 0) continue;
            if (miningTrip) {
                var item = ExposedOre.product(seen.state());
                if (item != Items.DIAMOND && item != Items.RAW_IRON && item != Items.COAL) continue;
            }
            distance = d;
            best = pos;
        }
        if (best == null) return null;
        BlockPos goal = best;
        view.checked.putLast(goal, tick + 400);
        if (view.checked.size() > 64) view.checked.pollFirstEntry();
        var state = view.cells.get(goal).state();
        if (!Sight.sees(p, goal) || p.level().getBlockState(goal) != state) return null;
        var owner = p.getUUID();
        incoming.put(goal,owner);
        return new JobSteps() {
            int stage;
            @Override String name() { return "checking exposed " + id(state).replace('_',' '); }
            @Override Skill next(EntityPlayerMPFake player) {
                if (stage == 0) {
                    stage++;
                    if (!player.isWithinBlockInteractionRange(goal, 0))
                        return new Walk(goal, 2.1).surfaceTrip(player.blockPosition());
                }
                if (stage++ == 1) {
                    var cut = ExposedOre.at(player,claims,goal);
                    return cut == null ? fail("ledge out of reach or unsafe") : cut;
                }
                view.forget(goal);
                return null;
            }
            @Override public void stop(EntityPlayerMPFake player) {
                super.stop(player);
                incoming.remove(goal,owner);
            }
        };
    }

    /** A recovering player can inspect the ground around witnessed oak crowns or berry bushes.
     * The report is a place to look. It says nothing about whether fruit has dropped. */
    BlockPos forageSpot(EntityPlayerMPFake p, Claims claims, ForageCircuit circuit, BlockPos yard) {
        var view = observers.get(p.getUUID());
        if (view == null) return null;
        int tick = p.level().getServer().getTickCount();
        BlockPos best = null;
        double closest = Double.MAX_VALUE;
        for (var kind : java.util.List.of("sweet_berry_bush","oak_leaves","dark_oak_leaves")) {
            var hits = view.byBlock.get(kind);
            if (hits == null) continue;
            int remaining = 48;
            for (var cell : hits.reversed()) {
                if (--remaining < 0) break;
                if (tick - view.cells.get(cell).tick() > 200 || claims.inYard(cell) || claims.building(cell)
                        || !circuit.fresh(cell.getX(), cell.getZ())) continue;
                var target = new BlockPos(cell.getX(),p.getBlockY(),cell.getZ());
                var d = target.distSqr(p.blockPosition());
                if (d < 16 || d > 20*20 || d >= closest || Math.abs(cell.getY()-target.getY()) > 9
                        || !Protection.permits(p,target) || claims.inYard(target) || claims.building(target)) continue;
                best = target;
                closest = d;
            }
            if (best != null && kind.equals("sweet_berry_bush")) break;
        }
        if (best != null && claims.salvage.safePath(p, Vec3.atBottomCenterOf(best))) return best;
        // In a cleared yard there may be no canopy in view. Check fresh grass
        // just outside the entrance for food and regain sight of the tree line.
        int budget = 192;
        var grass = new GrassChoice(p.blockPosition(), yard);
        java.util.function.Predicate<BlockPos> safe = at -> claims.salvage.safePath(p, Vec3.atBottomCenterOf(at));
        for (var seen : view.cells.reversed().entrySet()) {
            if (--budget < 0 || tick - seen.getValue().tick() > 100) break;
            if (!seen.getValue().state().is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)) continue;
            var at = seen.getKey().above();
            int drop = p.getBlockY() - at.getY();
            double d = at.atY(p.getBlockY()).distSqr(p.blockPosition());
            if (d < 36 || d > 144 || drop < -1 || drop > 5
                    || !circuit.fresh(at.getX(), at.getZ())
                    || claims.building(at) || claims.inYard(at) || !Protection.permits(p,at)) continue;
            if (grass.consider(at, safe)) break;
        }
        return grass.choice();
    }

    /** Keep the ordinary hillside exit unless a safe patch loses less height
     * and brings the patient back toward the crew. Neither bearing promises food. */
    static final class GrassChoice {
        private final BlockPos here, yard;
        private BlockPos usual, toward;

        GrassChoice(BlockPos here, BlockPos yard) {
            this.here = here;
            this.yard = yard != null && yard.getY() > here.getY() ? yard : null;
        }

        boolean consider(BlockPos at, java.util.function.Predicate<BlockPos> safe) {
            // The first gentle step wins normally. Otherwise keep the deepest exit.
            int gentle = here.getY() - 1;
            boolean normal = usual == null || usual.getY() < gentle
                    && (at.getY() >= gentle || at.getY() < usual.getY());
            boolean closer = yard != null && (toward == null || at.getY() > toward.getY())
                    && at.atY(here.getY()).distSqr(yard) < here.distSqr(yard);
            if ((!normal && !closer) || !safe.test(at)) return false;
            if (normal) usual = at;
            if (closer) toward = at;
            return usual.getY() >= gentle && (!drifting() || better());
        }

        private boolean drifting() {
            return yard != null && usual != null && usual.getY() < here.getY()
                    && usual.atY(here.getY()).distSqr(yard) > here.distSqr(yard);
        }

        private boolean better() {
            return toward != null && toward.getY() > usual.getY();
        }

        BlockPos choice() {
            return drifting() && better() ? toward : usual;
        }
    }

    /** After finishing the material list, spread out across witnessed high ground.
     * Revisit a sector only after a minute. A new work order may recall the scout. */
    SurveyTrip patrol(EntityPlayerMPFake p, BlockPos center, Claims claims) { return patrol(p, center, claims, 2); }

    /** @param down how far below the feet a viewpoint may lie. High ground shows more, but everything around a hilltop is lower. */
    SurveyTrip patrol(EntityPlayerMPFake p, BlockPos center, Claims claims, int down) {
        var view = observers.get(p.getUUID());
        if (view == null || p.level() != p.level().getServer().overworld()) return null;
        int now = p.level().getServer().getTickCount();
        BlockPos best = null;
        double score = 0;
        int budget = 512;
        for (var entry : view.cells.reversed().entrySet()) {
            if (budget-- == 0 || now - entry.getValue().tick() > 200) break;
            var state = entry.getValue().state();
            if (!state.is(BlockTags.DIRT) && !state.is(BlockTags.SAND)
                    && !state.is(net.minecraft.world.level.block.Blocks.STONE)) continue;
            var pos = entry.getKey().above();
            double d = pos.distSqr(p.blockPosition());
            int dy = pos.getY() - p.getBlockY();
            if (d < 49 || d > 26 * 26 || dy < -down || dy > 5 || pos.distSqr(center) > 40 * 40
                    || pos.getY() < center.getY() - down - 2 || claims.inYard(pos) || claims.building(pos)
                    || patrols.getOrDefault(sector(pos),0) > now) continue;
            double value = 100 + 4 * dy - Math.abs(16 - Math.sqrt(d));
            if (value <= score || !Protection.permits(p,pos)) continue;
            best = pos;
            score = value;
        }
        if (best == null) return null;
        patrols.putLast(sector(best), now + 1200);
        if (patrols.size() > 256) patrols.pollFirstEntry();
        return new SurveyTrip(p.blockPosition(),best);
    }

    private static BlockPos sector(BlockPos pos) {
        return new BlockPos(pos.getX() >> 3, 0, pos.getZ() >> 3);
    }

    /** Recent, nearby first hits only. The collector verifies the remembered plant again on arrival. */
    BlockPos sprig(EntityPlayerMPFake p, boolean leaves, boolean flowers, java.util.function.Predicate<BlockPos> wild) {
        var view = observers.get(p.getUUID());
        if (view == null) return null;
        int now = p.level().getServer().getTickCount(), budget = 288;
        double distance = 100;
        BlockPos nearest = null;
        for (var entry : view.cells.reversed().entrySet()) {
            if (--budget < 0 || now - entry.getValue().tick() > 200) break;
            var pos = entry.getKey();
            int height = pos.getY() - p.getBlockY();
            if (height < -1 || height > 2 || pos.distSqr(p.blockPosition()) >= distance) continue;
            var state = entry.getValue().state();
            if (!(state.is(BlockTags.LEAVES) ? leaves : flowers) || !GardenStock.natural(state) || !wild.test(pos)) continue;
            nearest = pos;
            distance = pos.distSqr(p.blockPosition());
        }
        return nearest;
    }

    /** Trees somebody could not cut lately. The next one does not have to find that out again. */
    final GivenUpTrees givenUp = new GivenUpTrees();
    /** Reported places somebody could not get to lately. One of them can stand for the whole wood around it, a single tree cannot.
     * For half a day: a trip there and back for nothing takes longer than the note about a tree lasts. */
    final GivenUpTrees unreached = new GivenUpTrees(12_000);

    /** The nearest wild trunk this worker has seen lately that may be cut, or null. A lead as below. */
    BlockPos tree(EntityPlayerMPFake p, int reach, Claims claims) {
        var view = observers.get(p.getUUID());
        if (view == null || p.level() != p.level().getServer().overworld()) return null;
        int now = p.level().getServer().getTickCount(), budget = 128;
        double best = reach * reach + 0.01;
        BlockPos nearest = null;
        for (var pos : view.trunks.reversed()) {
            if (budget-- == 0) break;
            var seen = view.cells.get(pos);
            double distance = pos.distSqr(p.blockPosition());
            if (seen == null || now - seen.tick() > MEMORY || distance >= best || !Protection.permits(p, pos)
                    || !Protection.permits(p, pos.above()) || claims.building(pos) || claims.inYard(pos) || givenUp.times(pos, now) > 0) continue;
            nearest = pos;
            best = distance;
        }
        return nearest;
    }

    /** The bearing is a lead, not permission to swing. Survey and Gather still check the tree up close. */
    void contribute(EntityPlayerMPFake p, Map<BlockPos, Boolean> leads, String wood) {
        var view = observers.get(p.getUUID());
        if (view == null || p.level() != p.level().getServer().overworld()) return;
        int tick = p.level().getServer().getTickCount();
        int trees = 128;
        for (var pos : view.trunks.reversed()) {
            if (trees-- == 0 || leads.size() >= 896) break;
            var seen = view.cells.get(pos);
            if (tick - seen.tick() <= MEMORY && (wood == null || id(seen.state()).equals(StudioTimber.log(wood))))
                leads.put(pos, true);
        }
        int budget = 720;
        for (var entry : view.cells.reversed().entrySet()) {
            if (--budget < 0 || leads.size() >= 896 || tick - entry.getValue().tick() > 200) break;
            var state = entry.getValue().state();
            boolean log = state.is(BlockTags.OVERWORLD_NATURAL_LOGS)
                    && state.getOptionalValue(BlockStateProperties.AXIS).orElse(null) == net.minecraft.core.Direction.Axis.Y;
            if (!log && (!state.is(BlockTags.LEAVES)
                    || state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true))) continue;
            if (wood == null || id(state).equals(wood + (log ? "_log" : "_leaves")))
                leads.putIfAbsent(entry.getKey(), log);
        }
    }
}
