package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/** One visit to the storage of one finished building: there, in, one stack after the other, and out again. */
final class HouseTrip extends JobSteps implements StoreTrip {
    /** Stacks in one visit, a full pack and a few split ones, and boxes looked into that a receipt names. */
    static final int SPARE = 4;
    private static final int STACKS = 44, LOOKS = 4, MISSES = 4, TURNS = 15, APPROACHES = 3, STEPS = 220;
    /** Places of the pack that one fills for a building site, see {@link VisitLoad}. */
    static final int LOAD = 9;
    private enum Stage { GO, WORK, LEAVE, DONE }

    private final Tasks tasks;
    private final Agent agent;
    private final HomeStores.Building house;
    private final Function<EntityPlayerMPFake, HomeChest.Gift> cargo;
    private final HomeChest.Gift want;
    private final BlockPos from;
    /** What is still to be taken out, or null for any other visit. */
    private final Map<String, Integer> due;
    private final Map<String, Integer> moved = new HashMap<>();
    private VisitLoad load;
    private Stage stage = Stage.GO;
    private BlockPos target, placing;
    /** The box that could not be clicked, until another one was. */
    private BlockPos barred;
    private Transfer transfer;
    private HomeChest.Gift sending;
    private AdoptBox look;
    private int steps, stacks, misses, approaches, looks, inside;
    private boolean entered, spotted, left, full;
    private int turns;
    /** What went wrong last, for the log. */
    private String why;

    private HouseTrip(Tasks tasks, Agent agent, HomeStores.Building house, Function<EntityPlayerMPFake, HomeChest.Gift> cargo,
                      BlockPos from, HomeChest.Gift want, Map<String, Integer> due) {
        this.tasks = tasks;
        this.agent = agent;
        this.house = house;
        this.cargo = cargo;
        this.from = from;
        this.want = want;
        this.due = due;
    }

    /** @param cargo the next stack to put away, asked again after every move, or null when nothing is left */
    static HouseTrip unload(Tasks tasks, Agent agent, HomeStores.Building house, Function<EntityPlayerMPFake, HomeChest.Gift> cargo) {
        return new HouseTrip(tasks, agent, house, cargo, null, null, null);
    }

    static HouseTrip fetch(Tasks tasks, Agent agent, HomeStores.Building house, BlockPos from, HomeChest.Gift want) {
        return new HouseTrip(tasks, agent, house, null, from, want, null);
    }

    /** Several stacks from several boxes in one visit, as many as a pack takes. */
    static HouseTrip fetch(Tasks tasks, Agent agent, HomeStores.Building house, Map<String, Integer> due) {
        return new HouseTrip(tasks, agent, house, null, null, null, new HashMap<>(due));
    }

    /** Items the visit was for and found nothing more of, though there was room in the pack. */
    @Override public java.util.Set<String> lacking() { return due == null || full ? java.util.Set.of() : java.util.Set.copyOf(due.keySet()); }

    @Override public boolean empty() { return stage != Stage.GO && misses == 0; }

    @Override public Map<String, Integer> due() { return due == null ? Map.of() : java.util.Collections.unmodifiableMap(due); }

    @Override public Map<String, Integer> moved() { return moved; }

    /** Blocks that are left to the house on the way there, and none once it is reached. */
    double way(BlockPos at) { return stage == Stage.GO && due != null ? house.distance(at) : 0; }

    @Override String name() { return (due != null ? "Fetching blocks from " : want != null ? "Fetching " + want.item().replace('_', ' ') + " from " : "Storing supplies in ") + house.name() + " ·"; }

    private HomeStores homes() { return tasks.homes; }
    private int now(EntityPlayerMPFake p) { return p.level().getServer().getTickCount(); }

    @Override Skill next(EntityPlayerMPFake p) {
        if (++steps > STEPS) return fail("storage visit took too many steps");
        if (!p.onGround()) return new BuildRow.Settle();
        if (stage == Stage.GO) {
            // The plain walk opens no door. Come out of whatever house we stand in first.
            var out = left || house.covers(p.blockPosition()) ? null : homes().leave(p);
            left = true;
            if (out != null) return out;
            if (house.near(p.blockPosition())) stage = Stage.WORK;
            else if (++approaches > APPROACHES) return gone(p, "cannot get to " + house.name());
            else return approach(p);
        }
        if (stage == Stage.WORK) {
            var act = work(p);
            if (act != null) return act;
            stage = Stage.LEAVE;
        }
        if (stage == Stage.LEAVE) {
            stage = Stage.DONE;
            if (house.covers(p.blockPosition())) return HouseWalk.out(house, homes().sight(house), tasks.claims());
        }
        // A mate was here before. The house is as open as ever: the crew once went to the trees because the last log in one box was gone.
        if (stacks == 0 && due != null && misses == 0) return fail("nothing left of it");
        if (stacks == 0 && looks == 0) return gone(p, cargo != null ? "nothing stored" : "nothing fetched");
        return null;
    }

    private Skill gone(EntityPlayerMPFake p, String reason) {
        if (!entered) homes().shut(house, now(p));
        return fail(why == null ? reason : reason + ", " + why);
    }

    /** To the side of the house that faces us, on the ground as last seen there. */
    private Skill approach(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        int x = Math.clamp(here.getX(), house.min().getX() - 3, house.max().getX() + 3);
        int z = Math.clamp(here.getZ(), house.min().getZ() - 3, house.max().getZ() + 3);
        return over(tasks, p, house, new BlockPos(x, 0, z), OUT + approaches);
    }

    /** Blocks to a place outside of a house from which somebody goes on. */
    private static final double OUT = 2.5;

    /** To a place beside the house, on the ground as last seen there. */
    static Skill over(Tasks tasks, EntityPlayerMPFake p, HomeStores.Building house, BlockPos beside, double near) {
        var ground = tasks.seen(beside.getX(), beside.getZ());
        int y = ground != null && Math.abs(ground.y() + 1 - house.min().getY()) <= 6 ? ground.y() + 1 : house.min().getY() + 1;
        var point = beside.atY(y);
        return to(tasks, p, point, near);
    }

    /** To a place where somebody has stood. */
    static Skill to(Tasks tasks, EntityPlayerMPFake p, BlockPos point, double near) {
        var here = p.blockPosition();
        return here.distSqr(point) > 32 * 32 ? ForestReturn.homeward(tasks, p, point, near) : new Walk(point, near).surveyTrip(here);
    }

    /**
     * Round the house to a place of which nobody may have seen the ground. It can lie blocks below the floor of the house, and a tree can stand on it. Ends outside as soon as it is
     * this close, on whatever ground that is.
     */
    static Skill round(Tasks tasks, EntityPlayerMPFake p, HomeStores.Building house, BlockPos beside, double near) {
        var way = over(tasks, p, house, beside, OUT);
        return way instanceof Walk walk ? walk.until(who -> house.distance(who.blockPosition()) > 0
                && Math.hypot(who.getBlockX() - beside.getX(), who.getBlockZ() - beside.getZ()) <= near) : way;
    }

    private Skill work(EntityPlayerMPFake p) {
        if (misses >= MISSES || stacks >= STACKS) return null;
        if (want != null) return stacks > 0 ? null : from.equals(target) || target == null ? use(p, from, want) : null;
        if (due != null) {
            int free = (int) p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count();
            if (load == null) load = new VisitLoad(free);
            full = load.full(free);
            var pick = full ? null : homes().pick(p, house, due, barred);
            if (pick == null) return null;
            // A teammate has the lid open. Everybody else in the house waits for a turn, though not all day.
            if (tasks.claims().inUse(p, pick.box()) && HouseWalk.within(p, pick.box()) && turns++ < TURNS) return new Turn(pick.box());
            return use(p, pick.box(), pick.gift());
        }
        var gift = cargo.apply(p);
        if (gift != null) {
            var shelf = homes().shelf(p, house, gift.item());
            if (shelf != null) return use(p, shelf, gift);
        }
        var unseen = looks < LOOKS ? homes().unseen(p, house) : null;
        if (unseen != null) {
            target = unseen;
            if (!HouseWalk.within(p, unseen)) return walk(p, unseen);
            entered = true;
            homes().entered(house);
            looks++;
            return look = new AdoptBox(homes(), tasks.storage(), unseen);
        }
        return gift == null ? null : extend(p);
    }

    /** Beside a box that somebody else has open, until it is free or two seconds have passed. */
    private final class Turn implements Skill {
        private final BlockPos box;
        private int ticks;
        Turn(BlockPos box) { this.box = box; }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            return ++ticks > 40 || !tasks.claims().inUse(p, box) ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
        @Override public void stop(EntityPlayerMPFake p) {}
        @Override public String detail() { return "waiting for a turn at the box"; }
    }

    private Skill walk(EntityPlayerMPFake p, BlockPos box) {
        target = box;
        return HouseWalk.to(house, homes().sight(house), tasks.claims(), box);
    }

    private Skill use(EntityPlayerMPFake p, BlockPos box, HomeChest.Gift gift) {
        if (!HouseWalk.within(p, box)) return walk(p, box);
        target = box;
        entered = true;
        homes().entered(house);
        var entry = tasks.storage().remembered(p, box);
        if (entry == null || !tasks.storage().owns(p, box)) {
            misses++;
            homes().missed(p, box);
            return new BuildRow.Settle();
        }
        if (cargo == null) {
            transfer = Transfer.take(gift.item(), Math.min(gift.count(), entry.credited().getOrDefault(gift.item(), gift.count())), box, tasks.storage());
            sending = gift;
        } else {
            sending = new HomeChest.Gift(gift.item(), Math.min(gift.count(), homes().room(entry, gift.item())));
            transfer = Transfer.stow(sending.item(), sending.count(), box, tasks.storage());
        }
        return new AtBlock(tasks.claims(), box, transfer);
    }

    /** Every box in here is full. One of the resident's own chests goes into a free corner, once a visit. */
    private Skill extend(EntityPlayerMPFake p) {
        if (spotted || p.getInventory().countItem(Items.CHEST) == 0) return null;
        var sight = homes().sight(house);
        // From outside nobody knows the rooms. A full box in there shows the way as well as an empty one.
        if (inside == 0) {
            inside++;
            target = homes().anyBox(p, house);
            if (target != null && !HouseWalk.within(p, target)) return walk(p, target);
        }
        if (inside == 1) {
            inside++;
            target = null;
            if (!house.covers(p.blockPosition())) return HouseWalk.in(house, sight, tasks.claims());
        }
        spotted = true;
        var ground = new HouseGround(p.level(), sight);
        entered = true;
        var reach = HouseSearch.flood(ground, HouseGround.cell(p.blockPosition()), p.getY(), house.low(), house.high(), 2500);
        placing = IndoorSpot.find(ground, house, reach, p.blockPosition(), pos -> !pos.equals(p.blockPosition())
                && Protection.permits(p, pos) && !Place.occupied(p, pos));
        if (placing == null) {
            homes().crowded(house, now(p));
            return null;
        }
        var spot = placing;
        return new JobSteps() {
            private int stage;
            @Override String name() { return "setting up another chest"; }
            @Override Skill next(EntityPlayerMPFake actor) {
                return switch (stage++) {
                    case 0 -> HouseWalk.to(house, sight, tasks.claims(), spot.below());
                    case 1 -> tasks.place("chest", spot);
                    default -> null;
                };
            }
        };
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (transfer != null && child instanceof AtBlock) {
            count(p);
            stacks++;
            if (load != null) load.grabbed();
            barred = null;
        } else if (placing != null && !(child instanceof HouseWalk)) {
            if (tasks.storage().laid(p, placing, house.name()))
                Olympus.LOG.info("event=home_chest agent={} at={} home={}", p.getScoreboardName(), placing.toShortString(), house.name());
            placing = null;
            spotted = false;
        }
        transfer = null;
        look = null;
    }

    private void count(EntityPlayerMPFake p) {
        if (transfer.verified() == 0) return;
        moved.merge(sending.item(), transfer.verified(), Integer::sum);
        if (due != null) due.computeIfPresent(sending.item(), (item, open) -> open > transfer.verified() ? open - transfer.verified() : null);
        Olympus.LOG.info("event={} agent={} item={} count={} chest={}", cargo != null ? "home_deposit" : "home_withdraw",
                p.getScoreboardName(), sending.item(), transfer.verified(), target.toShortString());
    }

    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) { return Farm.ready(p) && stage == Stage.GO; }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (!Farm.ready(p)) return false;
        if (stage == Stage.GO) return true;
        if (stage != Stage.WORK) return false;
        misses++;
        why = failed.detail();
        if (failed instanceof HouseWalk && target != null) homes().missed(p, target);
        else if (transfer != null) {
            // The first look into a full box ends here. Its slots are known now, so the next choice is a better one.
            count(p);
            if (transfer.verified() == 0) {
                barred = target;
                var eye = p.getEyePosition();
                var between = p.level().players().stream().filter(other -> other != p && other.getBoundingBox().clip(eye, Vec3.atCenterOf(target)).isPresent()).map(other -> other.getScoreboardName()).toList();
                Olympus.LOG.info("event=home_box_missed agent={} at={} chest={} item={} between={} detail=\"{}\"", p.getScoreboardName(), p.blockPosition().toShortString(), target.toShortString(),
                        sending.item(), between, why);
            }
            var entry = tasks.storage().remembered(p, target);
            if (entry == null || !tasks.storage().fresh(entry)) homes().missed(p, target);
            else if (cargo != null && homes().room(entry, sending.item()) == 0) misses--;
        } else if (placing != null) placing = null;
        transfer = null;
        look = null;
        return true;
    }

    @Override public boolean displaced(EntityPlayerMPFake p) { return house.near(p.blockPosition()); }
}
