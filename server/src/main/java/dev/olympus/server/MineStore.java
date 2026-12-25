package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Shared surface storage before the first room and when its shelves fill up.
 * Placement receipts and item credits belong to the ordinary stock ledger. */
final class MineStore {
    private static final int RANGE = 32;
    static final int MAX_STACKS = 27;
    private record Box(BlockPos pos, int room) {}
    private final Map<Visit, BlockPos> busy = new HashMap<>();
    private final Map<Agent, Integer> nextTimber = new HashMap<>();
    private final Map<Agent, Integer> retrySupply = new HashMap<>();
    // The closest known chest may be up a cliff. Only the walker who failed
    // the approach should skip it. Other miners may already be on that ledge.
    private final Map<java.util.UUID, Map<BlockPos, Integer>> blocked = new HashMap<>();
    private record Approach(long placement, BlockPos feet) {}
    private final java.util.LinkedHashMap<BlockPos, Approach> approaches = new java.util.LinkedHashMap<>();

    void missedApproach(EntityPlayerMPFake p, BlockPos pos) {
        blocked.computeIfAbsent(p.getUUID(), key -> new HashMap<>())
                .put(pos.immutable(), p.level().getServer().getTickCount() + 1800);
    }

    /** A failed walk belongs to that walker. A new position with a clear
     * view in reach immediately supersedes the failure. */
    java.util.Set<BlockPos> missed(EntityPlayerMPFake p) {
        var avoid = blocked.get(p.getUUID());
        if (avoid == null) return java.util.Set.of();
        int now = p.level().getServer().getTickCount();
        avoid.entrySet().removeIf(e -> e.getValue() <= now
                || p.isWithinBlockInteractionRange(e.getKey(), 0) && Sight.sees(p, e.getKey()));
        return avoid.keySet();
    }
    private record Deposit(BlockPos tread, int until) {}
    private final Map<java.util.UUID, Deposit> deposits = new HashMap<>();

    /** A successful transfer freed the miner's slots. Keep the witnessed
     * reason for seeking an uphill route only around that same landing. */
    void deposited(EntityPlayerMPFake p, BlockPos tread) {
        deposits.put(p.getUUID(), new Deposit(tread.immutable(), p.level().getServer().getTickCount() + 600));
    }

    boolean leavingCache(EntityPlayerMPFake p) {
        var last = deposits.get(p.getUUID());
        return last != null && p.level() == p.level().getServer().overworld()
                && p.level().getServer().getTickCount() <= last.until()
                && last.tread().distSqr(p.blockPosition()) <= 8 * 8;
    }

    Skill timber(Agent a, EntityPlayerMPFake p, Tasks tasks, int missing) {
        int tick = p.level().getServer().getTickCount();
        if (missing <= 0 || tick < nextTimber.getOrDefault(a, 0) || p.getBlockY() < 48
                || tasks.settlement.completed().isEmpty() || tasks.settlement.pending() != 0
                || !Civilization.miner(a) || tasks.claims().inYard(p.blockPosition())) return null;
        nextTimber.put(a, tick + 200);
        return tasks.furnishings.withdraw(a, p, tasks, new java.util.HashSet<>(),
                new StockRun.Need(Math.ceilDiv(missing, 4), missing, Map.of()));
    }

    Skill stash(Agent agent, EntityPlayerMPFake p, Tasks tasks, MineTrail trail) {
        return MineCache.plan(agent, p, tasks, trail);
    }

    /** A new rock type on the way up may need a slot miles from the next chest.
     * Merge a pair of partial stacks, or turn the last two boards into
     * handles when the sticks can join an existing stack. */
    static Skill makeRoom(EntityPlayerMPFake p, Tasks tasks) {
        return makeRoom(p, tasks, true);
    }

    static Skill makeRoom(EntityPlayerMPFake p, Tasks tasks, boolean handles) {
        var inv = p.getInventory();
        if (inv.getFreeSlot() >= 0 || !MenuActions.canUseMenu(p) || p.containerMenu != p.inventoryMenu) return null;
        var stock = MenuActions.inventory(p);
        int boards = 0, sticks = 0;
        var smallest = new HashMap<String, Integer>();
        for (int i = 0; i < stock.size(); i++) {
            var stack = stock.get(i);
            if (stack.id().startsWith("reserved:")) continue;
            if (stack.id().equals("stick")) sticks += stack.count();
            if (inv.getItem(i).is(ItemTags.PLANKS)) boards += stack.count();
            if (stack.count() <= 0 || stack.count() >= inv.getItem(i).getMaxStackSize()) continue;
            var previous = smallest.get(stack.id());
            if (previous != null && stock.get(previous).count() + stack.count() <= inv.getItem(i).getMaxStackSize()) {
                int from = p.inventoryMenu.findSlot(inv, i).orElse(-1);
                int to = p.inventoryMenu.findSlot(inv, previous).orElse(-1);
                if (from >= 0 && to >= 0 && MenuActions.move(p, p.inventoryMenu.getSlot(from),
                        p.inventoryMenu.getSlot(to), stack.count())) return new BuildRow.Settle();
                return null;
            }
            if (previous == null || stack.count() < stock.get(previous).count()) smallest.put(stack.id(), i);
        }
        if (handles && boards == 2 && sticks >= 1 && sticks <= 60 && inv.countItem(Items.CRAFTING_TABLE) > 0
                && CraftPlan.prepare("sticks", 1, 2, stock).isPresent()) return tasks.craft("sticks", 1);
        return null;
    }

    static boolean needsBoards(EntityPlayerMPFake p, Tasks tasks) {
        return tasks.settlement.completed().isEmpty() && p.getInventory().countItem(Items.CHEST) == 0
                && tasks.mineStore.nearby(p, tasks, p.blockPosition(), "cobblestone") == null;
    }

    Skill unload(Agent agent, EntityPlayerMPFake p, Tasks tasks, MineTrail trail) {
        return unload(agent, p, tasks, trail, null);
    }

    /** Without a materials list, keep decorative stock for the next build. */
    Skill construction(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        return construction(agent, p, tasks, BuildCargo.RESERVED);
    }

    Skill construction(Agent agent, EntityPlayerMPFake p, Tasks tasks, Set<String> needed) {
        var visit = unload(agent, p, tasks, new MineTrail(), needed);
        return visit == null ? makeRoom(p, tasks, false) : visit;
    }

    private static BuildCargo cargo(EntityPlayerMPFake p, Set<String> needed) {
        if (needed != null) return BuildCargo.next(MenuActions.inventory(p), needed);
        var rock = stack(p);
        return rock == null ? null : new BuildCargo(rock, load(p, rock));
    }

    private Skill unload(Agent agent, EntityPlayerMPFake p, Tasks tasks, MineTrail trail, Set<String> needed) {
        boolean builder = needed != null;
        if (trail.active() || !p.onGround() || !Farm.ready(p) || !Prospect.packHeavy(p)
                || p.level() != p.level().getServer().overworld()
                || !builder && tasks.claims().inYard(p.blockPosition())) return null;
        var load = cargo(p, needed);
        if (load == null) return null;
        var rock = load.item();
        // Home storage first. What follows is for a crew without a building that can take the load.
        var home = tasks.homes.unload(agent, p, tasks, actor -> {
            if (builder && actor.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count() >= BuildCargo.SLOTS)
                return null;
            var next = cargo(actor, needed);
            return next == null ? null : new HomeChest.Gift(next.item(), next.count());
        });
        if (home != null) return home;
        if (!builder && !tasks.settlement.completed().isEmpty() && (!overflow(p,tasks,rock)
                || nearby(p,tasks,p.blockPosition(),rock)==null && spot(p,tasks,trail,p.blockPosition())==null)) return null;
        var start = p.blockPosition().immutable();
        var visit = new Visit(agent, tasks, trail, start);
        visit.builder = builder;
        if (builder) visit.needed = Set.copyOf(needed);
        if (nearby(p, tasks, start, rock, builder ? load.count() : 0) != null) return visit;
        if (builder && (tasks.claims().inYard(start) || !clearing(p) || spot(p, tasks, trail, start) == null))
            return TransferPlan.allowed(rock) ? tasks.furnishings.donate(agent, p, tasks,
                    new HomeChest.Gift(rock, load.count()), new java.util.HashSet<>()) : null;
        // One chest in the open is enough for a place, also when it is full.
        if (tasks.homes.dropped(p.level(), start, RANGE)) return null;
        if (p.getInventory().countItem(Items.CHEST) > 0) return visit;
        var reserve = FieldKit.reserve(p, trail);
        if (reserve.timber() >= (reserve.bench() ? 8 : 12) && p.getInventory().getFreeSlot() >= 0) return visit;
        if (p.getBlockY() < 48 || p.level().getServer().getTickCount() < retrySupply.getOrDefault(agent, 0)
                || !clearing(p) || spot(p, tasks, trail, start) == null) return null;
        return new Supply(visit);
    }

    private static boolean clearing(EntityPlayerMPFake p) {
        var sky = Sight.throughLeaves(p, p.getEyePosition().add(0, 12, 0));
        return sky != null && sky.getType() == HitResult.Type.MISS;
    }

    /** Fetch only the shortfall. Don't hold a mine lock while away, and
     * return to the clearing before rechecking for another miner's chest. */
    private final class Supply extends JobSteps {
        private final Visit visit;
        private final CarriedRock hand = new CarriedRock();
        private int trips, steps, drops;
        private boolean checked, sent;

        Supply(Visit visit) { this.visit = visit; }
        @Override String name() { return "Supplying mine storage"; }

        @Override Skill next(EntityPlayerMPFake p) {
            if (sent) return null;
            if (++steps > 12 || visit.trail.active() || !Farm.ready(p)) return fail("mine supply interrupted");
            if (p.blockPosition().distSqr(visit.start) > 2)
                return ForestReturn.homeward(visit.tasks, p, visit.start, .9);
            var load = cargo(p, visit.needed);
            if (load == null) return fail("load changed");
            var rock = load.item();
            var bag = p.getInventory();
            if (bag.countItem(Items.CHEST) == 0
                    && nearby(p, visit.tasks, visit.start, rock, visit.builder ? load.count() : 0) == null) {
                var reserve = FieldKit.reserve(p, visit.trail);
                int cost = reserve.bench() ? 8 : 12;
                int missing = cost - reserve.timber();
                if (missing > 0 && trips >= 2) return fail("no timber after two trips");
                if (!p.onGround() || !clearing(p) || spot(p, visit.tasks, visit.trail, p.blockPosition()) == null)
                    return fail("lost the storage clearing");
                if (bag.getFreeSlot() < 0 && (missing > 0 || !reserve.bench() || needsPlankSlot(p))) {
                    var merge = makeRoom(p, visit.tasks, false);
                    if (merge != null) return merge;
                    if (!hand.hold(p, rock)) {
                        if (visit.builder || drops >= 2 || !visit.space.clear(p, visit.tasks)) return fail("no safe spare slot");
                        drops++;
                    } else visit.reservedSlot = 1;
                    return new BuildRow.Settle();
                }
                if (missing > 0) {
                    if (!checked) {
                        checked = true;
                        var stock = timber(visit.agent, p, visit.tasks, missing);
                        if (stock != null) return stock;
                    }
                    return visit.tasks.forage(visit.agent, p, Math.ceilDiv(missing, 4), trips++);
                }
            }
            sent = true;
            return visit;
        }

        private boolean needsPlankSlot(EntityPlayerMPFake p) {
            var stock = MenuActions.inventory(p);
            if (CraftPlan.prepare("chest", 1, 3, stock).isPresent()) return false;
            var plan = CraftPlan.prepare("planks", 1, 2, stock);
            if (plan.isEmpty()) return false;
            var first = plan.get().getFirst();
            return stock.get(first.transfers().getFirst().inventorySlot()).count() > 1
                    && stock.stream().noneMatch(s -> s.id().equals(first.output()) && s.count() <= 64 - first.amount());
        }

        @Override public void stop(EntityPlayerMPFake p) {
            super.stop(p);
            if (!hand.isEmpty()) hand.restore(p);
            if (!done()) retrySupply.put(visit.agent, p.level().getServer().getTickCount() + 400);
        }
    }

    /** Never infer fullness from totals. A room lock, an unloaded chest or a
     * forgotten slot layout calls for an inspection, not another chest. */
    private static boolean overflow(EntityPlayerMPFake p, Tasks tasks, String rock) {
        var ledger = tasks.storage();
        boolean full = false;
        for (var entry : ledger.entries()) {
            var at = entry.at();
            if (!entry.crew() || !at.dimension().equals(p.level().dimension().identifier().toString())) continue;
            var pos = new BlockPos(at.x(),at.y(),at.z());
            if (pos.distSqr(p.blockPosition()) > RANGE * RANGE || !tasks.claims().building(pos)) continue;
            var space = ledger.space(entry);
            if (space == null || space.capacity(rock) > 0) return false;
            if (Math.abs(at.y()-p.getBlockY()) <= 5) full = true;
        }
        return full;
    }

    static String stack(EntityPlayerMPFake p) {
        var held = StorageLedger.totals(MenuActions.inventory(p));
        int stone = held.getOrDefault("cobblestone", 0), deep = held.getOrDefault("cobbled_deepslate", 0);
        if (stone + deep >= 128) return stone >= deep ? "cobblestone" : "cobbled_deepslate";
        if (held.getOrDefault("dirt", 0) >= 128) return "dirt";
        for (var id : TransferPlan.QUARRY) if (held.getOrDefault(id, 0) > 0) return id;
        return null;
    }

    static int load(EntityPlayerMPFake p, String rock) {
        return TransferPlan.QUARRY.contains(rock)
                ? Math.min(64, StorageLedger.totals(MenuActions.inventory(p)).getOrDefault(rock, 0)) : 64;
    }

    static Skill organize(EntityPlayerMPFake p, Tasks tasks, BlockPos pos) {
        var entry = tasks.storage().remembered(p, pos);
        var room = entry == null ? null : tasks.storage().space(entry);
        return room != null && room.needsSort() && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos)
                ? new AtBlock(tasks.claims(), pos, SortItems.household(pos, tasks.storage())) : null;
    }

    /** Critical recovery can pay for a nearby box, without a trip to
     * gather wood, mining work or leaving the current dry landing. */
    Skill rationSpace(EntityPlayerMPFake p, Tasks tasks) {
        var start = p.blockPosition().immutable();
        if (!Farm.ready(p, true) || !p.onGround() || p.getInventory().getFreeSlot() >= 0
                || p.getBlockY() < 48 || tasks.claims().inYard(start) || tasks.claims().building(start)
                || !Protection.permits(p, start) || !clearing(p)) return null;
        var stock = MenuActions.inventory(p);
        var load = BuildCargo.next(stock, BuildCargo.RESERVED);
        if (load == null) return null;
        var known = nearby(p, tasks, start, load.item(), load.count());
        if (known != null && start.distSqr(known.pos()) <= 15 * 15
                && Math.abs(start.getY() - known.pos().getY()) <= 2 && Sight.sees(p, known.pos())) return null;
        var trail = new MineTrail();
        boolean chest = p.getInventory().countItem(Items.CHEST) > 0;
        if (!chest && (p.getInventory().countItem(Items.CRAFTING_TABLE) == 0
                || CraftPlan.prepare("chest", 1, 3, stock).isEmpty())) return null;
        var table = chest ? null : spot(p, tasks, trail, start, null, true);
        if (!chest && table == null) return null;
        var box = spot(p, tasks, trail, start, table);
        if (box == null) return null;
        return new RecoveryPantry.Cache(tasks, start, table, box);
    }

    private Box nearby(EntityPlayerMPFake p, Tasks tasks, BlockPos start, String rock) {
        return nearby(p, tasks, start, rock, 0);
    }

    private Box nearby(EntityPlayerMPFake p, Tasks tasks, BlockPos start, String rock, int whole) {
        var ledger = tasks.storage();
        var avoid = missed(p);
        var dimension = p.level().dimension().identifier().toString();
        double best = Double.POSITIVE_INFINITY;
        Box selected = null;
        for (var entry : ledger.entries()) {
            var at = entry.at();
            if (!entry.crew() || !at.dimension().equals(dimension)) continue;
            var pos = new BlockPos(at.x(), at.y(), at.z());
            if (pos.distSqr(start) > RANGE * RANGE || Math.abs(pos.getY() - start.getY()) > 6 || tasks.claims().inYard(pos)
                    || !entry.home().isEmpty()) continue;
            var space = ledger.space(entry);
            int room = space == null ? 64 : space.capacity(rock);
            if (room <= 0 || room < whole) continue;
            boolean reachable = p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos);
            if (tasks.claims().building(pos) && (whole == 0 || !reachable)) continue;
            if (!reachable && avoid.contains(pos)) continue;
            // A visible box in hand beats a long consolidation trip.
            double score = pos.distSqr(p.blockPosition()) + (entry.items().containsKey(rock) ? 0 : RANGE * RANGE)
                    - (reachable ? 2 * RANGE * RANGE : 0);
            if (score < best) { best = score; selected = new Box(pos, room); }
        }
        return selected;
    }

    private static BlockPos spot(EntityPlayerMPFake p, Tasks tasks, MineTrail trail, BlockPos here) {
        return spot(p, tasks, trail, here, null);
    }

    private static BlockPos spot(EntityPlayerMPFake p, Tasks tasks, MineTrail trail, BlockPos here, BlockPos other) {
        return spot(p, tasks, trail, here, other, false);
    }

    private static BlockPos spot(EntityPlayerMPFake p, Tasks tasks, MineTrail trail, BlockPos here, BlockPos other,
                                 boolean adjacent) {
        var view = new NavigationTerrain(p);
        // A temporary bench can take the straight approach. Both shoulders
        // of that approach are still in reach without stepping into the lane.
        for (int distance : new int[]{2, 1, 3}) for (int offset : new int[]{0,-1,1,-2,2})
                for (var side : Direction.Plane.HORIZONTAL) {
            if (Math.abs(offset) >= distance) continue;
            var cell = here.relative(side, distance).relative(side.getClockWise(),offset);
            if (adjacent && here.distSqr(cell) > 2) continue;
            if (other != null && cell.distSqr(other) <= 2) continue;
            if (!tasks.settlement.completed().isEmpty() && !tasks.claims().outsideFrontage(cell, 4)) continue;
            var floor = view.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
            if (!floor.level(here.getY()) || cell.equals(trail.tunnelSide())
                    || tasks.claims().inYard(cell) || tasks.claims().building(cell)
                    || !Protection.permits(p, cell) || Place.occupied(p, cell)) continue;
            var lid = Sight.ray(p, Vec3.atCenterOf(cell.above()));
            if (lid != null && lid.getType() == HitResult.Type.MISS && Place.support(p, cell, true) != null
                    && p.level().getBlockState(cell).isAir()) return cell;
        }
        return null;
    }

    /** Communal chests outside a house have no room door to route through.
     * A receipt can guide walking. Transfer rechecks the owner, menu and credits at the box. */
    Skill exchange(EntityPlayerMPFake p, Tasks tasks, java.util.Set<BlockPos> tried, StockRun.Need need,
                   HomeChest.Gift donation) {
        var ledger = tasks.storage();
        var avoid = missed(p);
        int diamonds = need == null ? 0 : need.materials().getOrDefault("diamond", 0);
        boolean surface = diamonds > 0 && p.getBlockY() >= 48 && clearing(p);
        var dimension = p.level().dimension().identifier().toString();
        double best = Double.MAX_VALUE;
        BlockPos target = null;
        HomeChest.Gift chosen = null;
        for (var entry : ledger.entries()) {
            var at = entry.at();
            if (!entry.crew() || !entry.kind().equals("chest") || !at.dimension().equals(dimension) || !entry.home().isEmpty()) continue;
            var pos = new BlockPos(at.x(), at.y(), at.z());
            boolean bank = surface && at.y() >= 48 && entry.credited().containsKey("diamond") && ledger.fresh(entry);
            if (tried.contains(pos) || avoid.contains(pos) || tasks.claims().inYard(pos) || tasks.claims().building(pos)
                    || Math.abs(at.y() - p.getBlockY()) > (bank ? 12 : 6) || Protection.blocked(p.level(), pos)) continue;
            double distance = pos.distSqr(p.blockPosition());
            if (distance > (bank ? 60 * 60 : RANGE * RANGE) || at.y() < 48
                    && (!p.isWithinBlockInteractionRange(pos, 0) || !Sight.sees(p, pos))) continue;
            HomeChest.Gift gift = donation == null ? need.match(entry) : donation;
            if (gift == null) continue;
            if (diamonds > 0 && gift.item().equals("diamond") && gift.count() < diamonds)
                distance += 60 * 60;
            if (donation != null) {
                var space = ledger.space(entry);
                if (space != null && space.capacity(gift.item()) == 0) continue;
                if (space != null) gift = new HomeChest.Gift(gift.item(), Math.min(gift.count(), space.capacity(gift.item())));
                if (!entry.credited().containsKey(gift.item())) distance += RANGE * RANGE;
            }
            if (distance < best) { best = distance; target = pos; chosen = gift; }
        }
        if (target == null) return null;
        var pos = target;
        var gift = chosen;
        var trip = new JobSteps() {
            int walks;
            boolean sent;
            @Override String name() { return (donation == null ? "collecting " : "contributing ") + gift.item(); }
            @Override boolean reposition(EntityPlayerMPFake actor, Walk failed) {
                missedApproach(actor, pos);
                return false;
            }
            @Override void completed(EntityPlayerMPFake actor, Skill child) {
                if (!(child instanceof AtBlock) || !gift.item().equals("diamond")) return;
                var entry = ledger.remembered(actor, pos);
                if (entry == null || !ledger.fresh(entry) || !actor.onGround() || actor.isInLiquid()) return;
                approaches.putLast(pos, new Approach(entry.placement(), actor.blockPosition().immutable()));
                if (approaches.size() > StorageLedger.LIMIT) approaches.pollFirstEntry();
            }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (sent) return null;
                if (tasks.claims().building(pos) || tasks.claims().inYard(pos)) return fail("storage site changed");
                if (!actor.isWithinBlockInteractionRange(pos, 0) || !Sight.sees(actor, pos)) {
                    if (++walks > 2) {
                        missedApproach(actor, pos);
                        return fail("chest not reachable");
                    }
                    // A chest may sit below a ledge. Start with the dry stance
                    // of the last verified exchange instead of aiming through it.
                    if (surface && pos.getY() >= 48 && walks == 1) {
                        var use = approaches.get(pos);
                        var entry = ledger.remembered(actor, pos);
                        if (use != null && entry != null && entry.placement() == use.placement()
                                && !tasks.claims().inYard(use.feet()) && !Protection.blocked(actor.level(), use.feet()))
                            return new Walk(use.feet(), 0.75).surveyTrip(actor.blockPosition());
                        return new Walk(pos, 3.2).surveyTrip(actor.blockPosition());
                    }
                    return new Walk(pos, walks == 1 ? 3.2 : 1.85);
                }
                sent = true;
                return new AtBlock(tasks.claims(), pos,
                        donation != null ? new Transfer(gift.item(), gift.count(), true, pos, ledger).shared()
                                : Transfer.take(gift.item(), gift.count(), pos, ledger));
            }
        };
        if (donation != null) return trip;
        tried.add(pos);
        return new StockRun(trip, pos);
    }

    static String recheckAfterRecovery(Skill work, EntityPlayerMPFake p, int away) {
        if (work instanceof Visit visit) return visit.recheck(p, away);
        // Once the supply trip has handed off to the same unload, its
        // child owns the landing and the pending deposit.
        if (work instanceof Supply supply && supply.sent) return supply.visit.recheck(p, away);
        return null;
    }

    private final class Visit extends JobSteps {
        private final Agent agent;
        private final Tasks tasks;
        private final MineTrail trail;
        private final BlockPos start;
        private int age, waits, stacks, prep, walks;
        private int remaining, sending;
        private String material;
        private Set<String> needed;
        private int reservedSlot;
        private boolean steppedAway, builder;
        private BlockPos placed, last, approaching;
        private Skill sorting;
        private final MineSpace space = new MineSpace();
        private Walk retrieval;

        Visit(Agent agent, Tasks tasks, MineTrail trail, BlockPos start) {
            this.agent = agent;
            this.tasks = tasks;
            this.trail = trail;
            this.start = start;
        }

        @Override String name() { return (builder ? "Making room for building supplies · " : "Unloading at the mine entrance · ") + stacks + (stacks == 1 ? " stack" : " stacks"); }

        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
            // Only reversible steps can pause. Do not hold the entire landing
            // during a rescue. tick() reacquires it before the child can run.
            if (!super.yieldForRetreat(p)) return false;
            busy.remove(this);
            waits = 0;
            return true;
        }

        String recheck(EntityPlayerMPFake p, int away) {
            // A ration may have displaced the planned rock deposit. Keep
            // normal cleanup steps after the last confirmed transfer.
            if (remaining == 0 && stacks > 0) return null;
            if (away > 800) return "recheck mine storage after extended recovery";
            if (remaining == 0) return null;
            if (builder) return new BuildCargo(material, remaining).equals(cargo(p, needed)) ? null
                    : "recheck build storage after load changed";
            var held = StorageLedger.totals(MenuActions.inventory(p));
            int supply = material.equals("dirt") ? held.getOrDefault("dirt", 0)
                    : held.getOrDefault("cobblestone", 0) + held.getOrDefault("cobbled_deepslate", 0);
            if (held.getOrDefault(material, 0) < remaining
                    || !TransferPlan.QUARRY.contains(material) && supply - remaining < 64)
                return "recheck mine storage after load changed";
            return null;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            // Acquire on the first actual tick. Waiting workers re-read the
            // ledger after their neighbour's payment, even on simultaneous orders.
            if (!busy.containsKey(this)) {
                for (var site : busy.values()) if (site.distSqr(start) <= RANGE * RANGE) {
                    if (++waits <= 1200) return Outcome.RUNNING;
                    fail("shared chest busy");
                    return Outcome.FAILED;
                }
                busy.put(this, start);
            }
            if (++age > 1200) { fail("storage trip timed out"); return Outcome.FAILED; }
            return super.tick(p);
        }

        @Override Skill next(EntityPlayerMPFake p) {
            if (remaining == 0) {
                if (builder && p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count()
                        >= BuildCargo.SLOTS + reservedSlot) return leaveAisle(p);
                var load = cargo(p, needed);
                material = load == null ? null : load.item();
                if (material == null && stacks > 0 && age < 900) {
                    retrieval = space.retrieve(p, tasks);
                    if (retrieval != null) return retrieval;
                }
                if (stacks >= MAX_STACKS || material == null) return leaveAisle(p);
                remaining = load.count();
            }
            var box = nearby(p, tasks, start, material, builder ? remaining : 0);
            if (box != null) {
                var site = box.pos();
                if (!p.isWithinBlockInteractionRange(site, 0) || !Sight.sees(p, site)) {
                    approaching = site;
                    if (++walks > 2) {
                        avoidApproach(p);
                        return fail("cannot reach the shared chest");
                    }
                    return new Walk(site, walks == 1 ? 3.3 : 1.85);
                }
                approaching = null;
                sending = Math.min(remaining, box.room());
                last = site;
                return new AtBlock(tasks.claims(), site, Transfer.stow(material, sending, site, tasks.storage()));
            }
            if (stacks > 0) return leaveAisle(p);
            if (placed != null || ++prep > 6 || !builder && !tasks.settlement.completed().isEmpty() && !overflow(p,tasks,material)
                    || p.getBlockY() < 48 || p.blockPosition().distSqr(start) > 16 || tasks.homes.dropped(p.level(), start, RANGE))
                return fail("no surface storage site");
            if (!clearing(p)) return fail("underground");
            if (p.getInventory().countItem(Items.CHEST) == 0) {
                int cost = p.getInventory().countItem(Items.CRAFTING_TABLE) > 0 ? 8 : 12;
                int boards = p.getInventory().getNonEquipmentItems().stream()
                        .filter(s -> s.is(ItemTags.PLANKS)).mapToInt(s -> s.getCount()).sum();
                if (boards < cost) {
                    int logs = Math.ceilDiv(cost - boards, 4);
                    if (FieldKit.reserve(p, trail).timber() < cost) return fail("need timber for a shared chest");
                    return tasks.craft("planks", logs);
                }
                var heading = Civilization.heading(agent, 0);
                if (p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).limit(2).count()
                        < (cost == 8 ? 1 : 2)) {
                    var here = p.blockPosition().immutable();
                    placed = spot(p, tasks, trail, here);
                    var table = placed == null ? null : spot(p, tasks, trail, here, placed);
                    if (table == null) return fail("no clear bench beside storage");
                    return Workshop.BenchJob.cache(tasks, here, heading, trail, table, placed);
                }
                return Workshop.craft(tasks, p, heading, "chest", 1, trail);
            }
            // Picking the bench back up can move us a block toward the
            // doorway. Recheck the original clearing before looking elsewhere.
            placed = spot(p, tasks, trail, start);
            if (placed == null && !start.equals(p.blockPosition())) placed = spot(p,tasks,trail,p.blockPosition());
            if (placed == null && p.position().distanceToSqr(Vec3.atBottomCenterOf(start)) > .25 && walks++ == 0)
                return new Walk(start,.24).surfaceTrip(p.blockPosition());
            return placed == null ? fail("no clear site for a chest") : tasks.place("chest", placed);
        }

        private Skill leaveAisle(EntityPlayerMPFake p) {
            if (last != null && sorting == null) {
                sorting = organize(p, tasks, last);
                if (sorting != null) return sorting;
            }
            if (!steppedAway && walks > 0 && p.blockPosition().distSqr(start) > 4) {
                steppedAway = true;
                return new Walk(start, 0.9);
            }
            return null;
        }

        private void avoidApproach(EntityPlayerMPFake p) {
            missedApproach(p, approaching);
            approaching = null;
        }

        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
            if (approaching != null) avoidApproach(p);
            return (steppedAway || failed == retrieval) && stacks > 0;
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (placed != null && (child instanceof Place || child instanceof Workshop.BenchJob)
                    && !tasks.storage().owns(p, placed)) fail("missing placement receipt");
            if (child instanceof AtBlock && child != sorting) {
                remaining -= sending;
                if (remaining == 0) stacks++;
            }
        }

        @Override public void stop(EntityPlayerMPFake p) {
            busy.remove(this);
            super.stop(p);
        }
    }
}
