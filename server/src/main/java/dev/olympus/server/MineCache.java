package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Make space without losing the return route. Use only witnessed treads
 * and deposit expendable rock only, never a miner's ore or equipment. */
final class MineCache extends JobSteps {
    private static final int PLACE = 16;
    private final Tasks tasks;
    private final MineTrail trail;
    private BlockPos start;
    private final BlockPos face;
    private int back;
    private boolean returning;
    private final Direction forward;
    private final String alias;
    private final boolean exit;
    private final MineSpace space = new MineSpace();
    private BlockPos chest;
    private BlockPos last;
    private BlockPos pickup;
    private Transfer transfer;
    private int stacks, steps;
    private int recounts;
    private boolean compressed, installed, makingChest, collecting;
    private final CarriedRock carried = new CarriedRock();

    private MineCache(String alias, Tasks tasks, MineTrail trail, BlockPos start, Direction forward, boolean exit) {
        this.alias = alias;
        this.exit = exit;
        this.tasks = tasks;
        this.trail = trail;
        this.start = start.immutable();
        this.face = this.start;
        this.forward = forward;
    }

    private static boolean safe(EntityPlayerMPFake p, Tasks tasks, MineTrail trail) {
        return trail.active() && !trail.returning() && p.onGround() && Farm.ready(p)
                && p.level() == p.level().getServer().overworld() && p.getHealth() > 12
                && p.getFoodData().getFoodLevel() > 11 && !p.isInLiquid() && !p.isOnFire()
                && !trail.shouldBank(p) && FieldKit.reserve(p, trail).canWorkBranch()
                && !tasks.claims().inYard(p.blockPosition()) && Protection.permits(p, p.blockPosition());
    }

    static Skill plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, MineTrail trail) {
        var here = p.blockPosition();
        var heading = trail.heading(here);
        if (heading == null || here.getY() >= 48 || !safe(p, tasks, trail)) return null;
        var inv = p.getInventory();
        if (inv.countItem(Items.COAL_BLOCK) > 0 && inv.countItem(Items.COAL) < 8 && inv.getFreeSlot() >= 0)
            return tasks.craft("unpack_coal", 1);
        if (!Prospect.packHeavy(p)) return null;
        var job = new MineCache(agent.alias(), tasks, trail, here, heading, false);
        String rock = MineStore.stack(p);
        if (rock != null) {
            job.chest = job.nearby(p, rock);
            if (job.chest != null || job.affordable(p)) return job;
        }
        return job.compression(p) == null ? null : job;
    }

    /** A returning miner may have no active trail. Require the occupied
     * tread and its natural roof, then verify each side from that tread. */
    static Skill exit(Tasks tasks, EntityPlayerMPFake p, Direction forward) {
        var here = p.blockPosition();
        if (!Prospect.packHeavy(p) || !safeExit(p, tasks) || !CaveAscent.rockAbove(p)
                || !Sight.sees(p, here.below()) || !Protection.permits(p, here.below())
                || !CaveAscent.passageWall(p.level().getBlockState(here.below()))) return null;
        var rock = MineStore.stack(p);
        if (rock == null) return null;
        var job = new MineCache(p.getScoreboardName(), tasks, new MineTrail(), here, forward, true);
        job.chest = job.nearby(p, rock);
        if (job.chest != null) return job;
        if (!job.affordable(p)) return null;
        // It can be a turn. Never put a chest on the open approach.
        var across = forward.getClockWise();
        int sides = walls(p, here, across);
        int ends = sides == 2 ? 0 : walls(p, here, forward);
        if (Math.max(sides, ends) == 0) return null;
        return sides >= ends ? job : new MineCache(p.getScoreboardName(), tasks, job.trail, here, across, true);
    }

    private static boolean safeExit(EntityPlayerMPFake p, Tasks tasks) {
        return p.onGround() && Farm.ready(p) && p.level() == p.level().getServer().overworld()
                && p.getHealth() > 12 && p.getFoodData().getFoodLevel() > 11
                && !tasks.claims().building(p.blockPosition()) && !tasks.claims().inYard(p.blockPosition())
                && Protection.permits(p, p.blockPosition());
    }

    private static int walls(EntityPlayerMPFake p, BlockPos here, Direction side) {
        int count = 0;
        for (var cell : List.of(here.relative(side), here.relative(side.getOpposite()))) {
            for (var pos : List.of(cell.above(), cell)) {
                if (Protection.permits(p, pos) && Sight.sees(p, pos)
                        && Excavate.stairRock(p.level().getBlockState(pos))) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    private BlockPos nearby(EntityPlayerMPFake p, String rock) {
        for (var entry : tasks.storage().entries()) {
            var at = entry.at();
            if (!entry.crew() || !entry.kind().equals("chest")
                    || !at.dimension().equals(p.level().dimension().identifier().toString())) continue;
            var pos = new BlockPos(at.x(), at.y(), at.z());
            if (pos.distSqr(start) > 20 || !p.isWithinBlockInteractionRange(pos, 0)
                    || tasks.claims().inYard(pos) || tasks.claims().building(pos) || !Sight.sees(p, pos)) continue;
            var room = tasks.storage().space(entry);
            if ((room == null || room.capacity(rock) > 0) && tasks.storage().owns(p, pos)) return pos;
        }
        return null;
    }

    private boolean affordable(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        // One side chest in this stretch of the mine is enough. A miner with more than that walks home.
        if (chest == null && tasks.homes.dropped(p.level(), start, PLACE)) return false;
        if (inv.countItem(Items.CHEST) > 0) return true;
        var held = StorageLedger.totals(MenuActions.inventory(p));
        int stone = held.getOrDefault("cobblestone", 0) + held.getOrDefault("cobbled_deepslate", 0);
        int dirt = held.getOrDefault("dirt", 0);
        int surplus = Math.max(0, stone / 64 - 1) + Math.max(0, dirt / 64 - 1);
        for (var id : TransferPlan.QUARRY) surplus += Math.ceilDiv(held.getOrDefault(id, 0), 64);
        boolean packedBench = exit && inv.countItem(Items.CRAFTING_TABLE) == 1
                && CraftPlan.prepare("chest", 1, 3, MenuActions.inventory(p)).isPresent();
        return (surplus >= 2 || !carried.isEmpty()) && (inv.getFreeSlot() >= 0 || packedBench)
                && FieldKit.reserve(p, trail).canSpend(8, 0);
    }

    /** Preserve at least 16 loose fuel or ingredients. A block batch must
     * actually save a slot, including its own output stack. */
    private Skill compression(EntityPlayerMPFake p) {
        var reserve = FieldKit.reserve(p, trail);
        if (compressed || p.getInventory().getFreeSlot() < 0 || !reserve.bench() && !reserve.canSpend(0, 0)) return null;
        var held = StorageLedger.totals(MenuActions.inventory(p));
        for (String id : List.of("coal", "redstone", "lapis_lazuli")) {
            int amount = held.getOrDefault(id, 0);
            int batches = Math.min(32, (amount - 16) / 9);
            if (batches < 1 || 1 + Math.ceilDiv(amount - 9 * batches, 64) >= Math.ceilDiv(amount, 64)) continue;
            String recipe = id.equals("lapis_lazuli") ? "lapis_block" : id + "_block";
            return Workshop.craft(tasks, p, forward, recipe, batches, trail);
        }
        return null;
    }

    @Override String name() { return "Storing mine rock off the return path"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!(exit ? safeExit(p, tasks) : safe(p, tasks, trail)) || ++steps > MineStore.MAX_STACKS + 24)
            return fail("mine cache no longer safe");
        if (returning) return returnToFace(p);
        if (pickup != null) {
            var cell = pickup;
            pickup = null;
            collecting = true;
            return new Walk(cell, 0.20, true);
        }
        collecting = false;
        // Picking the bench up can leave the worker's shoulder in the opening.
        if (!(exit && installed && p.blockPosition().equals(start))
                && p.position().distanceToSqr(Vec3.atBottomCenterOf(start)) > 0.18 * 0.18)
            return p.blockPosition().distSqr(start) <= 4 ? new Walk(start, 0.14, true) : fail("lost the work tread");
        if (installed && !carried.isEmpty()) {
            if (!carried.restore(p)) return fail("cannot put the carried rock back");
            return new BuildRow.Settle();
        }
        String rock = MineStore.stack(p);
        if (rock != null && stacks < MineStore.MAX_STACKS) {
            if (chest == null) chest = nearby(p, rock);
            if (chest != null) {
                var entry = tasks.storage().remembered(p, chest);
                var room = entry == null ? null : tasks.storage().space(entry);
                if (entry != null && (room == null || room.capacity(rock) > 0)) {
                    int count = Math.min(MineStore.load(p, rock), room == null ? 64 : room.capacity(rock));
                    transfer = new Transfer(rock, count, true, chest, tasks.storage()).shared();
                    return new AtBlock(tasks.claims(), chest, transfer);
                }
                chest = null;
            }
            if (!installed && stacks == 0 && affordable(p)) {
                // Excavate while the pack still has slots for the drops. The
                // workbench can use this same recess, then be packed and reused.
                var step = sideBay(p, null);
                if (step == null) return previousTread(p);
                if (step instanceof Excavate) return step;
                if (p.getInventory().countItem(Items.CHEST) == 0) {
                    var prepared = chest;
                    chest = null;
                    var reserve = FieldKit.reserve(p, trail);
                    int required = reserve.bench() ? 8 : 12;
                    int boards = p.getInventory().getNonEquipmentItems().stream().filter(s -> s.is(ItemTags.PLANKS))
                            .mapToInt(s -> s.getCount()).sum();
                    if (boards < required) return tasks.craft("planks", Math.ceilDiv(required - boards, 4));
                    if (exit || p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty())
                            .limit(2).count() < (reserve.bench() ? 1 : 2)) {
                        var pack = compression(p);
                        if (pack != null) { compressed = true; return pack; }
                        if (!exit && carried.hold(p, rock)) return new BuildRow.Settle();
                        var other = sideBay(p, prepared);
                        if (other == null) return fail("no room to recover the workbench");
                        if (other instanceof Excavate) return other;
                        var table = chest;
                        chest = prepared;
                        makingChest = true;
                        return Workshop.BenchJob.cache(tasks, start, forward, trail, table, chest, exit ? space : null);
                    }
                    makingChest = true;
                    return Workshop.craft(tasks, p, forward, "chest", 1, trail);
                }
                return step;
            }
        }
        var retrieve = space.retrieve(p, tasks);
        if (retrieve != null) {
            collecting = true;
            return retrieve;
        }
        if (last != null) {
            var sort = MineStore.organize(p, tasks, last);
            last = null;
            if (sort != null) return sort;
        }
        var pack = compression(p);
        if (pack != null) { compressed = true; return pack; }
        Olympus.LOG.info("event=mine_cache agent={} stacks={} compressed={} at={} recounts={}",
                alias, stacks, compressed, start.toShortString(), recounts);
        returning = back > 0;
        return returning ? returnToFace(p) : null;
    }

    /** A seam, a crossing or a wall open to a cave can rule out both sides
     * of the last tread. Walk back a few steps on this same straight run.
     * The miner sees each wall only from the new stance. Don't retire the
     * branch or pop the saved return route while doing the storage errand. */
    private Skill previousTread(EntityPlayerMPFake p) {
        var line = trail.witnessedSteps();
        int index = line.size() - 2 - back;
        if (back >= 4 || index < 0 || !start.equals(p.blockPosition())
                || !line.get(index + 1).equals(start)
                || !line.get(index).equals(start.relative(forward.getOpposite())))
            return fail("no safe side bay for storage");
        start = line.get(index);
        back++;
        return new Walk(start, 0.18, true);
    }

    private Skill returnToFace(EntityPlayerMPFake p) {
        if (!p.blockPosition().equals(start)) return fail("lost the work tread");
        if (start.equals(face)) return null;
        start = start.relative(forward);
        return new Walk(start, 0.28, true);
    }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (!safe(p, tasks, trail)) return false;
        // A late pickup can change a pack between opening the chest and the
        // first click. Recount from scratch, never replay a partially paid trip.
        if (failed instanceof AtBlock && transfer != null && transfer.verified() == 0 && recounts < 2) {
            var receipt = tasks.storage().remembered(p, chest);
            if (receipt == null || !tasks.storage().fresh(receipt)) return false;
            recounts++;
            transfer = null;
            return true;
        }
        if (failed instanceof Walk && collecting) return true;
        if (!(failed instanceof Workshop.BenchJob bench) || !makingChest) return false;
        if (chest != null && tasks.storage().owns(p, chest)) installed = true;
        else if (p.getInventory().countItem(Items.CHEST) == 0) return false;
        else chest = null;
        // The chest is paid for even if gathering the portable table failed.
        // Check the actual spot once more. Never claim a pickup by assumption.
        makingChest = false;
        var cell = bench.left();
        if (cell != null && cell.distSqr(start) == 1 && p.getInventory().getFreeSlot() >= 0
                && Protection.permits(p, cell) && Place.support(p, cell, true) != null) {
            var ray = Sight.soil(p, Vec3.atCenterOf(cell));
            if (ray != null && ray.getType() == HitResult.Type.MISS) pickup = cell;
        }
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        if (!carried.isEmpty()) carried.restore(p);
    }

    /** Cut at most the visible natural rock beside this tread. Never widen
     * into a known stair, a claimed lot, ore, a player's build or a liquid. */
    private Skill sideBay(EntityPlayerMPFake p, BlockPos reserved) {
        Skill cut = null;
        net.minecraft.world.level.block.state.BlockState cutting = null;
        for (var side : List.of(forward.getClockWise(), forward.getCounterClockWise())) {
            var cell = start.relative(side);
            if (cell.equals(reserved)) continue;
            if (trail.tread(cell.below(2)) || trail.tread(cell.below()) || trail.tread(cell) || trail.tread(cell.above())
                    || tasks.claims().building(cell) || tasks.claims().building(cell.above())
                    || tasks.claims().inYard(cell) || tasks.claims().inYard(cell.above())
                    || !Protection.permits(p, cell) || !Protection.permits(p, cell.above())
                    || Place.occupied(p, cell) || Place.occupied(p, cell.above())) continue;
            boolean clear = true;
            for (var pos : List.of(cell.above(), cell)) {
                var point = Vec3.atCenterOf(pos);
                var hit = Sight.soil(p, point);
                if (hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(pos).isAir()) continue;
                clear = false;
                if (Sight.hits(hit, pos) && Sight.sees(p, pos)) {
                    var state = p.level().getBlockState(pos);
                    if (Excavate.stairRock(state) && Excavate.pick(p, state) >= 0) {
                        cutting = state;
                        cut = exit ? Excavate.cacheBay(tasks.claims(), start, pos, state, point)
                                : new Excavate(tasks.claims(), pos, state, point);
                    }
                }
                break;
            }
            // An open cross-passage has no back wall and must stay walkable.
            var back = cell.relative(side).above();
            if (!clear || !Sight.sees(p, back) || !Excavate.stairRock(p.level().getBlockState(back))
                    || Place.support(p, cell, true) == null || !Sight.sees(p, cell.below())
                    || !p.level().getBlockState(cell.below()).isFaceSturdy(p.level(), cell.below(), Direction.UP)) continue;
            chest = cell;
            return tasks.place("chest", cell);
        }
        if (exit && cutting != null) space.cutting(p, cutting);
        return cut;
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Place || child instanceof Workshop.BenchJob && makingChest && chest != null) {
            installed = true;
            if (!tasks.storage().owns(p, chest)) fail("unverified side chest");
        }
        if (child instanceof AtBlock && transfer != null || child instanceof Workshop.BenchJob job && job.banked()) {
            last = chest;
            transfer = null;
            stacks++;
            if (exit) tasks.mineStore.deposited(p, start);
        }
        if (child instanceof Workshop.BenchJob) makingChest = false;
    }
}
