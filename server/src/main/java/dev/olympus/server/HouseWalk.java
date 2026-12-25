package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Through the door of a finished house, up its stairs and to one box, or back out into the open. The ordinary walk
 * plans over the ground in view and never opens a door. This one goes by what the crew has seen of the house, looks
 * around where it does not know the way yet, and closes every door it opened behind itself.
 */
final class HouseWalk implements Skill {
    /** Places tried in one search, searches in one walk, places looked from, and ticks for the whole walk. */
    private static final int SEARCH = 2500, PLANS = 60, VIEWS = 24, LIMIT = 2400;
    /** Ticks for a full turn of the head at three glances a tick, for one step, and for a door somebody else holds. */
    private static final int LOOK = 26, STRIDE = 60, WAIT = 100;
    private static final double REACH = 3.8;

    private final HomeStores.Building house;
    private final SchematicSight sight;
    private final Claims claims;
    /** The box to reach, or null for the way into the rooms or out. */
    private final BlockPos box;
    private final boolean in;
    private final Set<Cell> refused = new HashSet<>();
    private final HouseSearch.Views viewed = new HouseSearch.Views();
    private HouseGround ground;
    private List<Step> steps;
    private boolean arrived;
    private int index, ticks, stride, plans, views, looking, waiting, still, opening;
    private StepLine line;
    private BlockPos opened;
    private String detail;

    private HouseWalk(HomeStores.Building house, SchematicSight sight, Claims claims, BlockPos box, boolean in) {
        this.house = house;
        this.sight = sight;
        this.claims = claims;
        this.box = box;
        this.in = in;
        detail = in ? "going into " + house.name() : box == null ? "leaving " + house.name() : "going to the storage in " + house.name();
    }

    static HouseWalk to(HomeStores.Building house, SchematicSight sight, Claims claims, BlockPos box) {
        return new HouseWalk(house, sight, claims, box.immutable(), false);
    }

    static HouseWalk out(HomeStores.Building house, SchematicSight sight, Claims claims) {
        return new HouseWalk(house, sight, claims, null, false);
    }

    /** To a place under the roof, well away from the outer walls. */
    static HouseWalk in(HomeStores.Building house, SchematicSight sight, Claims claims) {
        return new HouseWalk(house, sight, claims, null, true);
    }

    static boolean within(EntityPlayerMPFake p, BlockPos box) {
        return p.isWithinBlockInteractionRange(box, 0) && p.getEyePosition().distanceTo(Vec3.atCenterOf(box)) <= 4.3 && Sight.sees(p, box);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > LIMIT) return fail("took too long");
        if (!fit(p)) return fail("unfit to keep walking");
        if (ground == null) ground = new HouseGround(p.level(), sight);
        for (int i = 0; i < 3; i++) sight.look(p);
        shut(p);
        if (box != null && p.onGround() && looking == 0 && (steps == null || arrived && index >= steps.size() - 1) && within(p, box)) {
            rest(p);
            return ++still >= 3 ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        if (looking > 0) {
            looking--;
            rest(p);
            return Outcome.RUNNING;
        }
        if (steps == null) return plan(p);
        return follow(p);
    }

    private Outcome plan(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        var here = HouseGround.cell(p.blockPosition());
        if (in && indoors(here)) return Outcome.SUCCESS;
        boolean out = box == null && !in && outside(here);
        if (out && opened == null) return Outcome.SUCCESS;
        if (out && clear(here)) {
            // The door closes as soon as nobody stands in it. Nobody waits for that all day.
            rest(p);
            return ++waiting > WAIT ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        if (++plans > PLANS || views > VIEWS) return fail(lost());
        Predicate<Cell> goal = in ? this::indoors : box == null ? c -> outside(c) && clear(c) : this::serves;
        var way = HouseSearch.toward(ground, here, p.getY(), target(here), goal, ground::door, viewed.seen, house.low(), house.high(), SEARCH);
        // No room to step aside. Out is out.
        if (out && (way == null || !way.arrived())) return Outcome.SUCCESS;
        if (way == null) {
            if (viewed.again()) return Outcome.RUNNING;
            // Nothing known leads on. Take a full look around once from every place before giving up.
            if (viewed.seen.contains(here)) return fail(lost());
            viewed.looked(here, cell -> false);
            looking = LOOK;
            return Outcome.RUNNING;
        }
        arrived = way.arrived();
        steps = way.steps();
        index = 1;
        stride = 0;
        if (steps.size() < 2) arrive(p, here);
        return Outcome.RUNNING;
    }

    private String lost() {
        return in ? "no way into " + house.name() + " found" : box == null ? "no way out of " + house.name() + " found" : "no way to the box found";
    }

    /** At the end of a known stretch: either the place itself, or a view that shows how it goes on. */
    private void arrive(EntityPlayerMPFake p, Cell at) {
        steps = null;
        if (arrived && box != null) {
            // From here the box is hidden after all, for example by a pane between the cells.
            if (!within(p, box)) refused.add(at);
        } else if (!arrived) {
            views++;
            viewed.looked(at, this::outside);
            looking = LOOK;
        }
    }

    private Cell target(Cell here) {
        if (box != null) return HouseGround.cell(box);
        if (in) return new Cell((house.min().getX() + house.max().getX()) / 2, house.min().getY() + 1, (house.min().getZ() + house.max().getZ()) / 2);
        int west = here.x() - house.min().getX(), east = house.max().getX() - here.x();
        int north = here.z() - house.min().getZ(), south = house.max().getZ() - here.z();
        int least = Math.min(Math.min(west, east), Math.min(north, south));
        int y = house.min().getY() + 1;
        return least == west ? new Cell(house.min().getX() - 2, y, here.z()) : least == east ? new Cell(house.max().getX() + 2, y, here.z())
                : least == north ? new Cell(here.x(), y, house.min().getZ() - 2) : new Cell(here.x(), y, house.max().getZ() + 2);
    }

    private boolean outside(Cell c) {
        return (c.x() < house.min().getX() || c.x() > house.max().getX() || c.z() < house.min().getZ() || c.z() > house.max().getZ())
                && !ground.door(c);
    }

    /** Off the threshold. From the cell right before a door it cannot always be closed. */
    private boolean clear(Cell c) {
        return opened == null || Math.max(Math.abs(c.x() - opened.getX()), Math.abs(c.z() - opened.getZ())) > 1;
    }

    private boolean indoors(Cell c) {
        int depth = Math.min(2, (Math.min(house.max().getX() - house.min().getX(), house.max().getZ() - house.min().getZ())) / 2);
        return c.x() - house.min().getX() >= depth && house.max().getX() - c.x() >= depth && c.z() - house.min().getZ() >= depth
                && house.max().getZ() - c.z() >= depth && c.y() >= house.min().getY() && c.y() <= house.max().getY()
                && !ground.door(c) && IndoorSpot.roofed(ground, c);
    }

    private boolean serves(Cell c) {
        if (refused.contains(c) || Math.abs(c.x() - box.getX()) > 4 || Math.abs(c.z() - box.getZ()) > 4 || ground.door(c)) return false;
        double y = ground.stand(c);
        if (Double.isNaN(y)) return false;
        var eye = new Vec3(c.x() + 0.5, y + SchematicPlace.EYE, c.z() + 0.5);
        return eye.distanceTo(Vec3.atCenterOf(box)) <= REACH && ground.shows(eye, box);
    }

    private Outcome follow(EntityPlayerMPFake p) {
        var step = steps.get(index);
        var feet = HouseGround.at(step.feet());
        boolean last = index == steps.size() - 1;
        if (!Protection.canWalk(p, feet) || !Protection.canWalk(p, feet.above())
                || !SchematicRoute.intact(ground, steps.get(index - 1), step)) {
            steps = null;
            return Outcome.RUNNING;
        }
        var state = p.level().getBlockState(feet);
        if (HouseGround.gate(state) && !state.getValue(BlockStateProperties.OPEN)) return open(p, feet);
        if (opened == null && AJAR.contains(feet)) opened = feet;
        var goal = new Vec3(step.feet().x() + 0.5, step.y(), step.feet().z() + 0.5);
        var gap = goal.subtract(p.position());
        if (stride == 0) line = StepLine.to(p, feet);
        if (!line.holds(p)) {
            // Pushed off the way. From here the keys may lead anywhere.
            rest(p);
            steps = null;
            return Outcome.RUNNING;
        }
        if (++stride > STRIDE) {
            // An open door can stand across the way. Swing it once, else look for another way.
            var door = nearDoor(steps.get(index - 1), step);
            stride = 0;
            if (door != null && ++opening <= 4 && swing(p, door)) return Outcome.RUNNING;
            steps = null;
            return Outcome.RUNNING;
        }
        if (p.onGround() && gap.horizontalDistance() < (last ? 0.2 : 0.35) && Math.abs(gap.y) < 0.3) {
            if (!last) {
                index++;
                stride = 0;
                return Outcome.RUNNING;
            }
            Navigator.steer(p, gap, false);
            if (p.getDeltaMovement().horizontalDistance() < 0.03) arrive(p, step.feet());
            return Outcome.RUNNING;
        }
        Survival.inputs(p).setSneaking(false);
        Navigator.steer(p, gap, gap.horizontalDistance() > 0.12);
        if (goal.y - p.getY() > 0.6 && p.onGround() && gap.horizontalDistance() < 1.3)
            Survival.inputs(p).start(ActionType.JUMP, Action.once());
        return Outcome.RUNNING;
    }

    private BlockPos nearDoor(Step from, Step to) {
        for (var step : List.of(to, from)) {
            var pos = HouseGround.at(step.feet());
            if (ground.door(step.feet())) return pos;
        }
        return null;
    }

    private Outcome open(EntityPlayerMPFake p, BlockPos door) {
        rest(p);
        if (!p.onGround()) return Outcome.RUNNING;
        if (++waiting > WAIT) {
            waiting = 0;
            viewed.looked(HouseGround.cell(door), cell -> false);
            return fail("the door stays shut");
        }
        // Somebody else may be in the doorway or about to use it.
        if (!swing(p, door)) return Outcome.RUNNING;
        waiting = 0;
        stride = 0;
        opened = door;
        return Outcome.RUNNING;
    }

    /** One ordinary click on a door or gate. */
    private boolean swing(EntityPlayerMPFake p, BlockPos door) {
        if (p.isShiftKeyDown() || !MenuActions.canUseMenu(p) || p.containerMenu != p.inventoryMenu
                || !Protection.permits(p, door) || !claims.acquire(p, door, this)) return false;
        try {
            var state = p.level().getBlockState(door);
            boolean open = state.getValue(BlockStateProperties.OPEN);
            if (state.is(BlockTags.WOODEN_DOORS)) return DoorCheck.toggle(p, door, open, null);
            var hit = Sight.aim(p, door, Vec3.atCenterOf(door));
            if (hit == null) return false;
            UseBlock.click(p, hit);
            var after = p.level().getBlockState(door);
            return after.is(state.getBlock()) && after.getValue(BlockStateProperties.OPEN) != open;
        } finally {
            claims.release(this);
        }
    }

    /** Close the door behind us as soon as nobody is in it. */
    private void shut(EntityPlayerMPFake p) {
        if (opened == null) return;
        var state = p.level().getBlockState(opened);
        double far = p.position().distanceTo(Vec3.atBottomCenterOf(opened));
        if (!HouseGround.gate(state) || !state.getValue(BlockStateProperties.OPEN)) {
            AJAR.remove(opened);
            opened = null;
            return;
        }
        if (far > 4) {
            ajar(p);
            return;
        }
        var door = new AABB(opened).expandTowards(0, 1, 0);
        var way = door.inflate(0.3, 0, 0.3);
        if (!p.onGround() || p.getBoundingBox().intersects(way) || steps != null && index < steps.size()
                && HouseGround.at(steps.get(index).feet()).equals(opened)
                // Somebody idle on the doorstep is no reason to leave it open. Only in the doorway itself it would hit them.
                || !p.level().getEntities(p, door, other -> other instanceof net.minecraft.world.entity.LivingEntity).isEmpty()) return;
        if (swing(p, opened)) {
            AJAR.remove(opened);
            opened = null;
        }
    }

    /** Doors that a resident opened and could not close. The next one who comes through closes them. Server thread only. */
    private static final Set<BlockPos> AJAR = new java.util.LinkedHashSet<>();

    private void ajar(EntityPlayerMPFake p) {
        if (AJAR.add(opened)) Olympus.LOG.info("event=house_door_ajar agent={} at={} from={}", p.getScoreboardName(), opened.toShortString(),
                p.blockPosition().toShortString());
        if (AJAR.size() > 64) AJAR.remove(AJAR.iterator().next());
        opened = null;
    }

    private static boolean fit(EntityPlayerMPFake p) {
        return p.isAlive() && !p.isPassenger() && !p.isSleeping() && !p.isOnFire() && !p.isInLiquid()
                && p.getHealth() > 6 && p.getFoodData().getFoodLevel() > 0 && p.containerMenu == p.inventoryMenu;
    }

    private static void rest(EntityPlayerMPFake p) { Survival.inputs(p).setForward(0).setStrafing(0); }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        rest(p);
        steps = null;
        return true;
    }

    /** After a retreat the way is simply searched again from wherever it ended, if that is still at the house. */
    @Override public boolean displaced(EntityPlayerMPFake p) { return house.near(p.blockPosition()); }

    @Override public void stop(EntityPlayerMPFake p) {
        rest(p);
        shut(p);
        if (opened != null) ajar(p);
        claims.release(this);
    }
}
