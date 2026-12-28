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
 *
 * <p>On level floor it goes with the feet of {@link Course}, at a run and in straight lines, and opens a door in passing. A step up or down is taken cell by
 * cell, and nobody jumps in a room for anything else. Two who come to a doorway from both sides pass one after the other, see {@link DoorTurns}.
 */
final class HouseWalk implements Skill {
    /** Places tried in one search, searches in one walk, places looked from, and ticks for the whole walk. */
    private static final int SEARCH = 2500, PLANS = 60, VIEWS = 24, LIMIT = 2400;
    /** Ticks for a full turn of the head at three glances a tick, for one step, and for a door somebody else holds. */
    private static final int LOOK = 26, STRIDE = 60, WAIT = 100;
    private static final double REACH = 3.8;
    /** Steps ahead whose footing is looked at in every tick, and ticks between two searches while the way is not known to its end. */
    private static final int AHEAD = 8, AGAIN = 8;
    /** Higher or lower than this the feet take a step for itself. */
    private static final double LEVEL = 0.6;
    /** Somebody this near takes over the open door of the one in front, and for somebody that near it is kept open. Both from where a click still reaches it. */
    private static final double HANDS = 5, KEEPS = 8, LETS = 3;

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
    private int index, ticks, stride, plans, views, looking, waiting, opening;
    private StepLine line;
    private BlockPos opened;
    /** The level stretch ahead as one walk, up to the step {@code stretch}. Up to {@code later} it goes from cell to cell. */
    private YardCourse course;
    private int stretch, later, stall;
    private Vec3 anchor;
    /** Not even a place right beside a door is left out, or one where somebody stands or is about to. */
    private boolean anywhere;
    private final Set<Cell> taken = new HashSet<>();
    /** The doors on the way, and how many of them lie behind. */
    private List<Gate> gates = List.of();
    private int through, waited;
    private EntityPlayerMPFake body;
    private int seen;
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
        body = p;
        seen = p.level().getServer().getTickCount();
        WALKS.add(this);
        shut(p, false);
        var here = HouseGround.cell(p.blockPosition());
        if (box != null && p.onGround() && looking == 0 && (steps == null || arrived && index >= steps.size() - 1 && stays(here)) && within(p, box)) {
            rest(p);
            return p.getDeltaMovement().horizontalDistance() < 0.1 ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        if (box == null && !in && steps != null && arrived && p.onGround() && opened == null && outside(here) && !doorstep(here)) return Outcome.SUCCESS;
        if (looking > 0) {
            looking--;
            rest(p);
            if (looking % AGAIN == 0 && p.onGround()) known(p, here);
            return Outcome.RUNNING;
        }
        if (steps == null) return plan(p);
        if (!arrived && p.onGround() && ticks % AGAIN == 0) known(p, here);
        return steps == null ? Outcome.RUNNING : follow(p);
    }

    /** Nobody stops in a doorway or right before it, where others want to go, but for a box that is reached from nowhere else. */
    private boolean stays(Cell here) { return here.equals(steps.getLast().feet()) || !ground.door(here) && !beside(here, ground::door); }

    /** Next to a door, or diagonally behind it, where the body is still in the way when the door is to be shut. */
    static boolean beside(Cell c, Predicate<Cell> door) {
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (door.test(c.offset(x, 0, z))) return true;
        return false;
    }

    private boolean doorstep(Cell c) {
        return ground.door(c.offset(1, 0, 0)) || ground.door(c.offset(-1, 0, 0)) || ground.door(c.offset(0, 0, 1)) || ground.door(c.offset(0, 0, -1));
    }

    /** What the eyes met on the way may show the rest of it already. */
    private void known(EntityPlayerMPFake p, Cell here) {
        var way = search(p, here);
        if (way == null || !way.arrived()) return;
        looking = 0;
        take(way);
        if (steps.size() < 2) arrive(p, here);
    }

    private HouseSearch.Way search(EntityPlayerMPFake p, Cell here) {
        // Whoever stops right before a door stands in the way of the next one, and keeps the door from closing.
        Predicate<Cell> goal = in ? this::indoors : box == null ? c -> outside(c) && clear(c) && !doorstep(c) : this::serves;
        taken.clear();
        if (box != null && !anywhere) {
            for (var other : p.level().players()) if (other != p && house.covers(other.blockPosition())) taken.add(HouseGround.cell(other.blockPosition()));
            for (var walk : WALKS) if (walk != this && seen - walk.seen <= 2 && walk.arrived && walk.box != null && walk.steps != null) taken.add(walk.steps.getLast().feet());
        }
        return HouseSearch.toward(ground, here, p.getY(), target(here), goal, ground::door, viewed.seen, house.low(), house.high(), SEARCH);
    }

    private void take(HouseSearch.Way way) {
        arrived = way.arrived();
        steps = way.steps();
        index = 1;
        stride = later = stall = through = 0;
        course = null;
        anchor = null;
        var doors = new java.util.ArrayList<Gate>();
        for (int i = 0; i < steps.size() && steps.size() > 1; i++) {
            if (!ground.door(steps.get(i).feet())) continue;
            var from = steps.get(Math.max(0, i - 1)).feet();
            var to = steps.get(Math.max(1, i)).feet();
            doors.add(new Gate(HouseGround.at(steps.get(i).feet()), i, to.x() - from.x(), to.z() - from.z()));
        }
        gates = doors;
    }

    private Outcome plan(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        var here = HouseGround.cell(p.blockPosition());
        if (in && indoors(here)) return Outcome.SUCCESS;
        boolean free = box == null && !in && outside(here), out = free && !doorstep(here);
        if (out && opened == null) return Outcome.SUCCESS;
        if (out && clear(here)) {
            // The door closes as soon as nobody stands in it. Nobody waits for that all day.
            rest(p);
            return ++waiting > WAIT ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        if (++plans > PLANS || views > VIEWS) return fail(lost());
        anywhere = false;
        var way = search(p, here);
        if (box != null && (way == null || !way.arrived())) {
            anywhere = true;
            var other = search(p, here);
            if (anywhere = other != null && other.arrived()) way = other;
        }
        // No room to step aside. Out is out.
        if (free && (way == null || !way.arrived())) return Outcome.SUCCESS;
        if (way == null) {
            if (viewed.again()) return Outcome.RUNNING;
            // Nothing known leads on. Take a full look around once from every place before giving up.
            if (viewed.seen.contains(here)) return fail(lost());
            viewed.looked(here, cell -> false);
            looking = LOOK;
            return Outcome.RUNNING;
        }
        take(way);
        if (steps.size() < 2) {
            arrive(p, here);
            return Outcome.RUNNING;
        }
        return follow(p);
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
        if (refused.contains(c) || Math.abs(c.x() - box.getX()) > 4 || Math.abs(c.z() - box.getZ()) > 4 || ground.door(c) || !anywhere && (taken.contains(c) || beside(c, ground::door))) return false;
        double y = ground.stand(c);
        if (Double.isNaN(y)) return false;
        var eye = new Vec3(c.x() + 0.5, y + SchematicPlace.EYE, c.z() + 0.5);
        return eye.distanceTo(Vec3.atCenterOf(box)) <= REACH && ground.shows(eye, box);
    }

    private Outcome follow(EntityPlayerMPFake p) {
        for (int i = index; i < Math.min(index + AHEAD, steps.size()); i++) {
            var feet = HouseGround.at(steps.get(i).feet());
            if (Protection.canWalk(p, feet) && Protection.canWalk(p, feet.above()) && SchematicRoute.intact(ground, steps.get(i - 1), steps.get(i))) continue;
            rest(p);
            steps = null;
            return Outcome.RUNNING;
        }
        var gate = gate(p);
        if (gate != null) {
            double along = gate.along(p);
            if (opened == null && along > -DoorTurns.NEAR && AJAR.contains(gate.at)) opened = gate.at;
            if (isShut(p, gate.at)) {
                if (!open(p, gate.at, along)) return fail("the door stays shut");
            } else {
                waiting = 0;
                if (waits(p, gate)) {
                    waited++;
                    aside(p, gate);
                    return Outcome.RUNNING;
                }
            }
        }
        return run(p) || step(p) ? Outcome.RUNNING : Outcome.FAILED;
    }

    /**
     * Along the level stretch ahead with the feet of {@link Course}, which brake for a shut door, for the last cell and for nothing else.
     *
     * @return whether they had a way. Otherwise the next two cells are taken one by one.
     */
    private boolean run(EntityPlayerMPFake p) {
        if (index < later || !YardPace.plain(p) || !level(index) || p.onGround() && Math.abs(steps.get(index).y() - p.getY()) > LEVEL) {
            course = null;
            return false;
        }
        if (course == null) {
            stretch = index + 1;
            while (stretch < steps.size() && level(stretch)) stretch++;
            course = new YardCourse(steps.subList(0, stretch), index);
        }
        var end = steps.get(stretch - 1);
        double far = Math.hypot(end.feet().x() + 0.5 - p.getX(), end.feet().z() + 0.5 - p.getZ());
        if (p.onGround() && Math.abs(end.y() - p.getY()) < 0.3 && index == stretch - 1) {
            if (stretch < steps.size()) {
                if (far < 0.35) {
                    index = stretch;
                    stride = 0;
                    course = null;
                    return false;
                }
            } else if (far < 0.2 && p.getDeltaMovement().horizontalDistance() < 0.03) {
                rest(p);
                arrive(p, end.feet());
                return true;
            }
        }
        var v = p.getDeltaMovement();
        var order = course.tick(new Course.Body(p.getX(), p.getY(), p.getZ(), v.x, v.z, v.y, p.getYRot(), p.onGround(), p.isSprinting()), ground, YardPace.mayRun(p));
        if (order == null && !p.onGround()) return true;
        index = course.index();
        if (anchor == null || p.position().distanceToSqr(anchor) > 0.0025) {
            anchor = p.position();
            stall = 0;
        } else if (waiting == 0) stall++;
        if (order == null && waiting > 0) {
            rest(p);
            return true;
        }
        if (order == null || order.jump() || stall > 10) {
            later = index + 2;
            stall = stride = 0;
            course = null;
            return false;
        }
        YardPace.follow(p, order);
        return true;
    }

    private boolean level(int i) { return steps.get(i).ladder() == null && Math.abs(steps.get(i).y() - steps.get(i - 1).y()) <= LEVEL; }

    /** To the middle of the next cell, and on from there. A step of a whole block takes a jump. */
    private boolean step(EntityPlayerMPFake p) {
        var step = steps.get(index);
        var feet = HouseGround.at(step.feet());
        boolean last = index == steps.size() - 1;
        if (isShut(p, feet)) {
            rest(p);
            return true;
        }
        var goal = new Vec3(step.feet().x() + 0.5, step.y(), step.feet().z() + 0.5);
        var gap = goal.subtract(p.position());
        if (stride == 0) line = StepLine.to(p, feet);
        if (!line.holds(p)) {
            // Pushed off the way. From here the keys may lead anywhere.
            rest(p);
            steps = null;
            return true;
        }
        if (++stride > STRIDE) {
            // An open door can stand across the way. Swing it once, else look for another way.
            var door = nearDoor(steps.get(index - 1), step);
            stride = 0;
            if (door != null && ++opening <= 4 && swing(p, door)) return true;
            steps = null;
            return true;
        }
        if (p.onGround() && gap.horizontalDistance() < (last ? 0.2 : 0.35) && Math.abs(gap.y) < 0.3) {
            if (!last) {
                index++;
                stride = 0;
                return true;
            }
            Navigator.steer(p, gap, false);
            if (p.getDeltaMovement().horizontalDistance() < 0.03) arrive(p, step.feet());
            return true;
        }
        Survival.inputs(p).setSneaking(false);
        Navigator.steer(p, gap, gap.horizontalDistance() > 0.12);
        if (goal.y - p.getY() > 0.6 && p.onGround() && gap.horizontalDistance() < 1.3)
            Survival.inputs(p).start(ActionType.JUMP, Action.once());
        return true;
    }

    /** A door on the way, which step it is, and the direction it is passed in. */
    private record Gate(BlockPos at, int step, int dx, int dz) {
        double along(EntityPlayerMPFake p) { return (p.getX() - at.getX() - 0.5) * dx + (p.getZ() - at.getZ() - 0.5) * dz; }
        double across(EntityPlayerMPFake p) { return (p.getZ() - at.getZ() - 0.5) * dx - (p.getX() - at.getX() - 0.5) * dz; }
    }

    /** The next door that the body is not through yet, if it is near. */
    private Gate gate(EntityPlayerMPFake p) {
        while (through < gates.size() && index > gates.get(through).step && gates.get(through).along(p) >= DoorTurns.IN) {
            through++;
            waited = 0;
        }
        return through < gates.size() && gates.get(through).at.distToCenterSqr(p.position()) < KEEPS * KEEPS ? gates.get(through) : null;
    }

    private static boolean isShut(EntityPlayerMPFake p, BlockPos at) {
        var state = p.level().getBlockState(at);
        return HouseGround.gate(state) && !state.getValue(BlockStateProperties.OPEN);
    }

    /** Everybody on such a walk, for who goes first through a door and who closes it. Server thread only. */
    private static final Set<HouseWalk> WALKS = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /** The others that this door lies ahead of. There are as many walks as residents at most. */
    private List<HouseWalk> others(BlockPos door) {
        var out = new java.util.ArrayList<HouseWalk>();
        for (var walk : WALKS) {
            if (walk == this || seen - walk.seen > 2 || walk.body == null || walk.body.level() != body.level() || walk.steps == null || !walk.body.isAlive()) continue;
            var gate = walk.gate(walk.body);
            if (gate != null && gate.at.equals(door)) out.add(walk);
        }
        return out;
    }

    private DoorTurns.Pass pass(Gate gate) { return new DoorTurns.Pass(gate.along(body), gate.across(body), waited, body.getId()); }

    private boolean waits(EntityPlayerMPFake p, Gate gate) {
        var own = pass(gate);
        if (own.along() < -DoorTurns.NEAR || !p.onGround()) return false;
        var against = new java.util.ArrayList<DoorTurns.Pass>();
        for (var walk : others(gate.at)) {
            var theirs = walk.gate(walk.body);
            if (theirs.dx == -gate.dx && theirs.dz == -gate.dz) against.add(walk.pass(theirs));
        }
        return DoorTurns.waits(own, against);
    }

    /** Clear of the way that others come out by: stands where it is, or goes over to the free side when it stands in line with the door. */
    private void aside(EntityPlayerMPFake p, Gate gate) {
        double along = gate.along(p), across = gate.across(p);
        course = null;
        if (along < -2.2) {
            // Still on the way there. It goes on at a walk and stops in time.
            if (!run(p)) rest(p);
            return;
        }
        if (Math.abs(across) >= 0.95) {
            rest(p);
            return;
        }
        var v = p.getDeltaMovement();
        var now = new Course.Body(p.getX(), p.getY(), p.getZ(), v.x, v.z, v.y, p.getYRot(), true, p.isSprinting());
        var cells = new java.util.HashMap<NavigationRoute.Cell, NavigationRoute.Surface>();
        java.util.function.Function<NavigationRoute.Cell, NavigationRoute.Surface> view = c -> cells.computeIfAbsent(c, at -> YardCourse.surface(ground, at, p.getY()));
        for (int side : across < 0 ? new int[]{-1, 1} : new int[]{1, -1}) {
            double over = side * 1.05 - across, dx = -over * gate.dz, dz = over * gate.dx, gap = Math.abs(over);
            if (Lane.along(view, p.getX(), p.getZ(), dx / gap, dz / gap, gap, 0.3, p.getY()).clear() < gap) continue;
            YardPace.follow(p, Course.level(now, view, dx, 0, dz, true, false, gap));
            return;
        }
        rest(p);
    }

    private BlockPos nearDoor(Step from, Step to) {
        for (var step : List.of(to, from)) {
            var pos = HouseGround.at(step.feet());
            if (ground.door(step.feet())) return pos;
        }
        return null;
    }

    /**
     * Opens a door from as far off as a hand reaches it, while the feet go on. The one before it is closed first.
     *
     * @return false when it stayed shut for too long
     */
    private boolean open(EntityPlayerMPFake p, BlockPos door, double along) {
        boolean before = along > -1.4;
        if (before && opened != null && !opened.equals(door) && waiting > 20) ajar(p);
        if ((opened == null || opened.equals(door)) && p.onGround() && swing(p, door)) {
            waiting = 0;
            opened = door;
            return true;
        }
        if (!before || ++waiting <= WAIT) return true;
        waiting = 0;
        viewed.looked(HouseGround.cell(door), cell -> false);
        return false;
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

    /**
     * Close the door behind us as soon as nobody is in it, or leave it to somebody who comes through next.
     *
     * @param leaves whether the walk ends now, so that nobody would close it later
     */
    private void shut(EntityPlayerMPFake p, boolean leaves) {
        if (opened == null) return;
        if (!HouseGround.gate(p.level().getBlockState(opened)) || isShut(p, opened)) {
            AJAR.remove(opened);
            opened = null;
            return;
        }
        double far = p.position().distanceTo(Vec3.atBottomCenterOf(opened));
        // Not through it yet.
        var gate = steps == null ? null : gate(p);
        if (gate != null && gate.at.equals(opened) && far <= HANDS + 1) return;
        boolean comes = false;
        for (var walk : others(opened)) {
            double away = walk.body.position().distanceTo(Vec3.atBottomCenterOf(opened));
            if (walk.opened == null && away <= HANDS) {
                walk.opened = opened;
                opened = null;
                return;
            }
            comes |= walk.opened == null;
        }
        if (far > 4) {
            ajar(p);
            return;
        }
        if (comes && !leaves && far <= LETS) return;
        var door = new AABB(opened).expandTowards(0, 1, 0);
        var way = door.inflate(0.3, 0, 0.3);
        if (!p.onGround() || p.getBoundingBox().intersects(way)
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

    private static void rest(EntityPlayerMPFake p) {
        var inputs = Survival.inputs(p).setForward(0).setStrafing(0);
        if (p.isSprinting() && p.onGround()) inputs.setSprinting(false);
    }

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
        steps = null;
        WALKS.remove(this);
        body = p;
        shut(p, true);
        if (opened != null) ajar(p);
        claims.release(this);
    }
}
