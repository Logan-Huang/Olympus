package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.HolePlan.Act;
import dev.olympus.server.HolePlan.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Get out of a small hole, pocket or pen the way anybody would, whatever the job: by a free step, on a block from the
 * pack, through the wall or by a few steps cut into it, or through a door that is closed again behind. {@link HolePlan}
 * finds the quickest of these over what {@link HoleSight} has seen, and it is worked out afresh after every move.
 *
 * <p>{@link HoleWatch} starts it for every ordinary job. A job with ground of its own runs it as a step with rules of its
 * own: {@code new HoleExit(claims, rules, goal)}. SUCCESS once the body stands outside.
 */
final class HoleExit implements Skill {
    /**
     * What may be spent on getting out. Protected ground, containers, doors, and a wall with water or lava seen behind it
     * are never touched, whatever these say.
     */
    interface Rules {
        boolean mayCut(EntityPlayerMPFake p, BlockPos pos, BlockState state);
        boolean mayPlace(EntityPlayerMPFake p, BlockPos pos);
        /** Whether a block of this stack may be left behind. Only plain earth, stone, boards and logs are ever asked about. */
        default boolean maySpend(ItemStack stack) { return true; }
        default void cut(BlockPos pos, BlockState was) {}
        default void placed(BlockPos pos) {}
    }

    /** For anybody passing: natural blocks only, and nothing in a building or in a yard, except where they build themselves. A block under the feet does no harm in the path round a house. */
    static Rules ordinary(Claims claims) {
        return new Rules() {
            @Override public void placed(BlockPos pos) { claims.stepped(pos); }
            @Override public boolean mayCut(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
                return (HoleSight.natural(p, pos, state) || claims.plugged(pos) && HoleSight.sound(state)) && !claims.foreignYard(pos, p.getUUID()) && !claims.building(pos);
            }
            @Override public boolean mayPlace(EntityPlayerMPFake p, BlockPos pos) { return !claims.foreignPlot(pos, p.getUUID()) && !claims.building(pos); }
        };
    }

    /**
     * For the second try of somebody held in a yard of others, after the first found nothing it may open: the bare ground of
     * the path round the house, too. The ground plan stays closed. Its crew looks at each place there once and would not
     * notice what has changed since.
     */
    static Rules pressed(Claims claims) {
        var strict = ordinary(claims);
        return new Rules() {
            @Override public void placed(BlockPos pos) { strict.placed(pos); }
            @Override public boolean mayCut(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
                return strict.mayCut(p, pos, state) || claims.foreignPath(pos, p.getUUID()) && !claims.building(pos)
                        && HoleSight.natural(p, pos, state) && HoleSight.earth(p, pos, state);
            }
            @Override public boolean mayPlace(EntityPlayerMPFake p, BlockPos pos) { return strict.mayPlace(p, pos); }
        };
    }

    static final String SHUT = "no way out of here that is mine to open";
    private static final String NO_STEP = "nowhere to step to";

    /** Long enough for a few blocks of stone with bare hands. */
    private static final int LIMIT = 6000, MISTAKES = 10, CLIMB = 24;
    private final Claims claims;
    private final Vec3 toward;
    private final Rules rules;
    private Map<BlockPos, Integer> disliked = Map.of();
    private HolePlan.At repeatedLanding;
    private HolePlan.At tread, trenchEnd;
    private HolePlan.Side extension;
    private boolean doors = true, stroll, strolled, wide, shore;
    private int bankTop = Integer.MIN_VALUE;

    /** A terrace can enclose a wide chamber that still looks walkable.
     * Rise through visible soil until clear of the bank, then find the lip. */
    HoleExit underBank(int floor) {
        bankTop = floor;
        return this;
    }
    private int room = HolePlan.ROOM;

    private final Map<BlockPos, BlockState> remembered = new HashMap<>();
    private final Set<BlockPos> refused = new HashSet<>(), hole = new HashSet<>(), dug = new HashSet<>();
    private record Move(Act act, BlockPos from, BlockPos to, List<BlockPos> cuts) {}
    private Move step;
    /** Moves settled beforehand: a small stair of carried blocks, so that the hole holds nobody after this. */
    private final java.util.ArrayDeque<Move> script = new java.util.ArrayDeque<>();
    /** What is left of the last plan, for the last yards where nothing is in the way any more. */
    private final java.util.ArrayDeque<HolePlan.Step> rest = new java.util.ArrayDeque<>();
    private boolean floating, soaked;
    private Skill work;
    private BlockPos working, start, exit, firstSoil;
    private int ticks, moving, waiting, mistakes, stock, afloat, aimless;
    private int cuts, placed;
    private final HolePlan.Headway headway = new HolePlan.Headway();
    private boolean through, open;
    /** The next cell, or the one it is in, has a deep side. */
    private boolean careful, over;
    private Vec3 before = Vec3.ZERO;
    private String detail = "getting out of a hole";

    /** @param toward where the job lies, or null when any side will do */
    HoleExit(Claims claims, Vec3 toward) { this(claims, ordinary(claims), toward); }

    HoleExit(Claims claims, Rules rules, Vec3 toward) {
        this.claims = claims;
        this.rules = rules;
        this.toward = toward;
    }

    /** Leave by another side than these when there is one. */
    HoleExit avoiding(Map<BlockPos, Integer> exits, HolePlan.At repeatedLanding) {
        disliked = exits;
        this.repeatedLanding = repeatedLanding;
        return this;
    }

    /** How many columns still count as a hole. A trench between a wall and a bank has more than most. */
    HoleExit room(int columns) {
        room = columns;
        return this;
    }

    /** For somebody with no errand outside: a closed door is no hole. */
    HoleExit indoors() {
        doors = false;
        return this;
    }

    /** Nothing holds the body and still it gets nowhere: a few steps away, for a fresh start from there. */
    HoleExit stroll() {
        stroll = true;
        return this;
    }

    /** The same on the floor of a wide pit: up the nearest wall, which leaves a step for all others. Without one a few steps on. */
    HoleExit climb() {
        wide = true;
        return room(HolePlan.WIDE);
    }

    /** Up out of a wide pit. That leaves a step, so nobody has to keep out of it afterwards. */
    boolean climbed() { return wide; }

    /** Whether the feet are in a pit under the open sky, too wide for a hole. Call it seldom. */
    static boolean sunk(EntityPlayerMPFake p) {
        if (!p.level().canSeeSky(p.blockPosition())) return false;
        var sight = new HoleSight(p);
        var feet = HoleSight.at(HoleSight.feet(p));
        return HolePlan.sunk(sight, feet, HolePlan.pocket(sight, feet, HolePlan.WIDE));
    }

    /** Whether the ground in view leaves the feet nowhere to go. Call it seldom: it takes a few hundred looks. */
    static boolean trapped(EntityPlayerMPFake p) { return look(p).hole(); }

    static HolePlan.Pocket look(EntityPlayerMPFake p) { return look(p, HolePlan.ROOM); }
    static HolePlan.Pocket look(EntityPlayerMPFake p, int room) { return HolePlan.pocket(new HoleSight(p), HoleSight.at(HoleSight.feet(p)), room); }

    int cuts() { return cuts; }
    int placed() { return placed; }
    BlockPos start() { return start; }
    /** Every cell the feet could get to on the way. */
    Set<BlockPos> hole() { return Set.copyOf(hole); }
    /** The first cell of open ground it came out on, or null. */
    BlockPos exit() { return exit; }
    /** First soil opened for a step, when the exit itself was a cut at the same level. */
    BlockPos openedTread() {
        return placed == 0 && exit != null && firstSoil != null && firstSoil.getY() == exit.getY()
                && dug.contains(exit) ? firstSoil : null;
    }

    void trench(HolePlan.At tread, HolePlan.At end, HolePlan.Side extension) {
        this.tread = tread;
        trenchEnd = end;
        this.extension = extension;
    }

    /** Back on our own opened tread. Prefer replacing it once to chasing an unseen lip by
     * cutting the next walkable step out from under it. Keep the walk if we cannot step back down. */
    HolePlan.Step restore(HolePlan search, HolePlan.Ground sight, HolePlan.Pocket pocket, HolePlan.Plan plan) {
        var steps = plan.steps();
        if (extension == null || !plan.open() || steps.size() < 3 || steps.size() > HolePlan.RISE + 1
                || !plan.first().from().equals(tread) || !pocket.cells().contains(plan.first().to())) return null;
        var cap = trenchEnd.relative(extension);
        var climb = steps.getLast();
        if (climb.act() != Act.CLIMB || !climb.cuts().isEmpty() || !climb.from().equals(cap)
                || !climb.to().below().equals(cap.relative(extension)) || sight.kind(climb.to().below()) != Kind.UNKNOWN
                || !pocket.cells().contains(cap.above())) return null;
        for (int i = 0; i < steps.size() - 1; i++) {
            var walk = steps.get(i);
            if (walk.act() != Act.WALK || !walk.from().relative(extension).equals(walk.to())
                    || !walk.cuts().equals(i == steps.size() - 2 ? List.of(cap) : List.of())) return null;
        }
        if (sight.kind(tread.below()) != Kind.FIRM || sight.kind(plan.first().to().below()) != Kind.FIRM
                || sight.kind(tread.above(2)) != Kind.OPEN
                || sight.dislike(tread.above()) != 0 || !sight.place(tread.below())) return null;
        var rise = search.digUp(tread);
        if (rise == null || !rise.cuts().isEmpty() || !HolePlan.dryStep(sight, rise)) return null;
        var back = new HolePlan.Step(Act.DROP, rise.to(), plan.first().to(), List.of());
        return HolePlan.dryStep(sight, back) ? rise : null;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isPassenger() || p.isSleeping()) return fail(p, "cannot move here");
        HoleWatch.leaves(p);
        if (++ticks > LIMIT) return fail(p, "still in the hole after five minutes");
        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
        if (work != null) return work(p);
        if (step != null) return move(p);
        if (p.isInWater() && !p.onGround()) {
            // Afloat for good: look for the way on from here.
            swim(p);
            return ++afloat % 10 == 0 && !p.isUnderWater() ? think(p) : Outcome.RUNNING;
        }
        land(p);
        if (!p.onGround()) return Outcome.RUNNING;
        if (!script.isEmpty() && HoleSight.feet(p).equals(script.peek().from())) {
            take(script.remove());
            return move(p);
        }
        script.clear();
        return think(p);
    }

    private HoleSight sight(EntityPlayerMPFake p) { return new HoleSight(p, claims, rules, remembered, refused, disliked).inside(hole, dug).soaked(soaked); }

    /** What is seen at the feet, the head and one higher on each side, and how long cutting it takes. A minus: may not be cut. */
    private static String walls(HoleSight sight, BlockPos feet) {
        var text = new StringBuilder();
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            text.append(text.isEmpty() ? "" : " ").append(side.getName()).append(':');
            for (int up = 0; up < 3; up++) {
                var pos = feet.relative(side).above(up);
                int cut = sight.cut(pos);
                text.append(up == 0 ? "" : ",").append(sight.kind(pos)).append(cut == HolePlan.NEVER ? "-" : cut);
            }
        }
        return text.toString();
    }

    HolePlan planner(HolePlan.Ground sight, int supply, int worth, double dx, double dz, boolean atStart) {
        return new HolePlan(doors ? sight : new Shut(sight), supply, worth, dx, dz)
                .avoidingDrop(atStart ? repeatedLanding : null);
    }

    private Outcome think(EntityPlayerMPFake p) {
        var feet = HoleSight.feet(p);
        var sight = sight(p);
        // Standing on an edge with the middle of the body over the drop: that is where it stands.
        if (sight.kind(feet.below()) == Kind.OPEN) {
            var edge = support(p, sight, feet);
            if (edge != null) feet = edge;
        }
        if (start == null) start = feet;
        if (stroll) return onward(p, sight, HoleSight.at(feet));
        if (shore && !dry(p)) return fail(p, NO_STEP);
        boolean buried = feet.getY() < bankTop && feet.getY() - start.getY() < CLIMB && CaveAscent.underBank(p);
        if (buried) {
            var rise = new HolePlan(sight, HoleSight.supply(p, rules::maySpend), 0, 0, 0).digUp(HoleSight.at(feet));
            if (rise != null) {
                hole.add(feet.immutable());
                take(move(rise));
                return move(p);
            }
        }
        var pocket = HolePlan.pocket(sight, HoleSight.at(feet), room);
        if (shore && hole.isEmpty() && (!feet.equals(start) || !HolePlan.enclosedShore(sight, HoleSight.at(feet), pocket)))
            return fail(p, NO_STEP);
        // Not left in the pit or up on a fence, only because the rest is open.
        if (pocket.room() && !rest.isEmpty() && rest.peek().from().equals(HoleSight.at(feet)) && rest.peek().cuts().isEmpty()) {
            if (shore && !HolePlan.dryStep(sight, rest.peek())) return fail(p, NO_STEP);
            take(move(rest.remove()));
            return move(p);
        }
        int rim = start.getY() + 2;
        if (!buried && (pocket.room() && (!wide || pocket.reaches(rim))
                || !hole.isEmpty() && !hole.contains(feet) && !pocket.hole() && (!wide || feet.getY() >= rim))) {
            Survival.inputs(p).stopMovement();
            exit = feet;
            detail = "out of the hole";
            return Outcome.SUCCESS;
        }
        for (var cell : pocket.cells()) hole.add(HoleSight.pos(cell));
        if (feet.getY() - start.getY() > CLIMB) return fail(p, "too deep to dig out of");
        int slot = HoleSight.plain(p, rules::maySpend);
        double dx = toward == null ? 0 : toward.x - p.getX(), dz = toward == null ? 0 : toward.z - p.getZ();
        var search = planner(sight, HoleSight.supply(p, rules::maySpend), HoleSight.worth(p, slot), dx, dz, feet.equals(start))
                .above(buried ? feet.getY() + 1 : wide ? rim : Integer.MIN_VALUE);
        var plan = shore ? search.dryExit(HoleSight.at(feet), pocket) : search.find(HoleSight.at(feet), pocket);
        if (shore && plan == null) return fail(p, NO_STEP);
        if (wide && feet.equals(start) && (plan == null || !plan.open())) {
            wide = false;
            hole.clear();
            return stroll().onward(p, sight, HoleSight.at(feet));
        }
        if (plan == null || plan.steps().isEmpty()) {
            // Whoever stands in running water already loses nothing when more of it comes in.
            if (soaked || !p.isInWater() || p.isUnderWater()) {
                Olympus.LOG.info("event=hole_shut agent={} at={} cells={} doubt={} hand={} walls={}", p.getScoreboardName(), feet.toShortString(),
                        pocket.cells().size(), pocket.doubt(), HoleSight.supply(p, rules::maySpend), walls(sight, feet));
                return fail(p, SHUT);
            }
            soaked = true;
            return think(p);
        }
        var first = plan.first();
        if (!headway.made(HoleSight.at(feet), cuts + placed, ticks)) {
            String why = "to and fro in the hole";
            return ++aimless > 1 ? fail(p, why) : again(p, HoleSight.pos(first.to()), why);
        }
        stock = HoleSight.supply(p, rules::maySpend);
        if (extension != null && ticks == 1 && !wide && !shore && !buried && dry(p)
                && slot >= 0 && p.getInventory().getItem(slot).is(Items.DIRT) && canRestore(p, feet)
                && sight.state(feet) != null && sight.state(feet).isAir()) {
            var rise = restore(search, sight, pocket, plan);
            if (rise != null) {
                take(move(rise));
                var cell = step.from();
                return pillar(stack -> stack.is(Items.DIRT) && rules.maySpend(stack) && canRestore(p, cell));
            }
        }
        int rises = (int) plan.steps().stream().takeWhile(s -> s.act() == Act.PILLAR).count();
        if (!shore && rises > 0 && pocket.cells().size() > 1) stair(p, sight, feet, pocket, rises, slot);
        rest.clear();
        // The settled moves end where the first blocks under the feet would.
        if (plan.open()) rest.addAll(plan.steps().subList(script.isEmpty() ? 1 : rises, plan.steps().size()));
        take(script.isEmpty() ? move(first) : script.remove());
        return move(p);
    }

    private Outcome onward(EntityPlayerMPFake p, HoleSight sight, HolePlan.At feet) {
        if (!rest.isEmpty() && !rest.peek().from().equals(feet)) rest.clear();
        if (rest.isEmpty()) {
            if (strolled || !start.closerThan(HoleSight.pos(feet), 3)) {
                exit = HoleSight.pos(feet);
                detail = "a few steps on";
                return Outcome.SUCCESS;
            }
            if (beginStroll(sight, feet, toward == null ? 0 : toward.x - p.getX(), toward == null ? 0 : toward.z - p.getZ(),
                    ticks == 1 && dry(p))) return Outcome.RUNNING;
            if (rest.isEmpty()) return fail(p, NO_STEP);
        }
        take(move(rest.remove()));
        strolled = rest.isEmpty();
        return move(p);
    }

    private static boolean dry(EntityPlayerMPFake p) {
        return dry(p.onGround() && !p.isInLiquid() && !p.isUnderWater(), Swim.deliberate(p), p.getAirSupply());
    }

    static boolean dry(boolean onLand, boolean crossing, int air) {
        return onLand && !crossing && air >= SwimPlan.MAX_AIR;
    }

    /** Prefer the actual stroll. Defer one wider look to the next tick, on the same dry footing. */
    boolean beginStroll(HolePlan.Ground sight, HolePlan.At feet, double dx, double dz, boolean firstDry) {
        rest.addAll(HolePlan.away(sight, feet, dx, dz));
        if (!rest.isEmpty() || !firstDry || room != HolePlan.ROOM || !HolePlan.besideWater(sight, feet)) return false;
        stroll = false;
        shore = true;
        room = HolePlan.WIDE;
        return true;
    }

    private static Move move(HolePlan.Step step) {
        return new Move(step.act(), HoleSight.pos(step.from()), HoleSight.pos(step.to()), step.cuts().stream().map(HoleSight::pos).toList());
    }

    private void take(Move next) {
        step = next;
        moving = 0;
        waiting = 0;
        through = false;
        careful = over = false;
    }

    /**
     * Two blocks under the own feet leave the next cell as deep as before. One more block there first makes a stair of it.
     * With a deeper hole or too few blocks the crew is told to keep out.
     */
    private void stair(EntityPlayerMPFake p, HoleSight sight, BlockPos feet, HolePlan.Pocket pocket, int rises, int slot) {
        if (rises < 2) return;
        var beside = new java.util.ArrayList<BlockPos>();
        for (var side : Direction.Plane.HORIZONTAL) if (pocket.cells().contains(HoleSight.at(feet.relative(side)))) beside.add(feet.relative(side));
        boolean level = pocket.cells().stream().allMatch(cell -> cell.y() == feet.getY());
        if (rises == 2 && level && beside.size() <= 2 && pocket.cells().size() <= 4 && stock >= rises + beside.size()
                && HoleSight.worth(p, slot) == 0 && p.getHealth() > 10 && beside.stream().allMatch(sight::place)) {
            for (var next : beside) {
                script.add(new Move(Act.WALK, feet, next, List.of()));
                script.add(new Move(Act.PILLAR, next, next.above(), List.of()));
                script.add(new Move(Act.DROP, next.above(), feet, List.of()));
            }
            for (int i = 0; i < rises; i++) script.add(new Move(Act.PILLAR, feet.above(i), feet.above(i + 1), List.of()));
            return;
        }
        for (var cell : pocket.cells()) if (cell.x() != feet.getX() || cell.z() != feet.getZ()) HoleWatch.remember(p, HoleSight.pos(cell));
    }

    /** Out of the water: let go of the jump key. */
    private void land(EntityPlayerMPFake p) {
        if (!floating) return;
        floating = false;
        Survival.inputs(p).start(ActionType.JUMP, null);
    }

    /** The cell of the block that holds the body up when its middle is over a gap. */
    private static BlockPos support(EntityPlayerMPFake p, HoleSight sight, BlockPos feet) {
        BlockPos best = null;
        double nearest = 0.81 * 0.81;
        for (var side : Direction.Plane.HORIZONTAL) for (var cell : new BlockPos[]{feet.relative(side), feet.relative(side).relative(side.getClockWise())}) {
            double distance = Vec3.atBottomCenterOf(cell).subtract(p.position()).horizontalDistanceSqr();
            if (distance > nearest || sight.kind(cell.below()) != Kind.FIRM || sight.kind(cell) != Kind.OPEN) continue;
            nearest = distance;
            best = cell;
        }
        return best;
    }

    /** One move of the plan: first what is in its way, then the move. */
    private Outcome move(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        if (moving == 0) {
            if (step.act() == Act.DOOR) return door(p);
            var view = step.cuts().isEmpty() ? null : sight(p);
            for (var pos : step.cuts()) {
                var state = view.state(pos);
                // Out of view until the block before it is gone.
                if (state == null) return cut(p, pos);
                if (state.getCollisionShape(p.level(), pos).isEmpty()) {
                    if (!state.getFluidState().isEmpty()) return again(p, pos, "water or lava came in");
                    continue;
                }
                return cut(p, pos);
            }
            if (step.act() == Act.GATHER) return pick(p);
            if (step.act() == Act.PILLAR) {
                var plant = p.level().getBlockState(step.from());
                if (!plant.isAir() && plant.getFluidState().isEmpty() && HoleSight.plant(plant)) return cut(p, step.from());
                return pillar(rules::maySpend);
            }
            detail = "climbing out";
            var sight = sight(p);
            if (!HolePlan.floor(sight, HoleSight.at(step.to()))) return again(p, step.to(), "no floor in sight there");
            careful = HolePlan.edges(sight, HoleSight.at(step.to())) + HolePlan.edges(sight, HoleSight.at(step.from())) > 0;
        }
        if (p.isInWater() && !p.onGround()) {
            swim(p);
        } else {
            land(p);
            var goal = Vec3.atBottomCenterOf(step.to());
            var delta = goal.subtract(p.position());
            double away = delta.horizontalDistance();
            boolean there = p.onGround() && HoleSight.feet(p).equals(step.to());
            if (there && away < 0.3) {
                input.stopMovement();
                step = null;
                return Outcome.RUNNING;
            }
            boolean level = step.to().getY() == step.from().getY();
            // Down from a narrow ledge onto another: to the very edge first, then over it without a run.
            // Whoever sneaks against an edge keeps the speed of a walk and does not get on. Go by the place.
            over |= moving >= 4 && p.position().subtract(before).horizontalDistance() < 0.01;
            before = p.position();
            boolean edging = careful && p.onGround() && (level || step.act() == Act.DROP && !over && HoleSight.feet(p).getY() == step.from().getY());
            input.stopMovement().setSneaking(edging).setSprinting(false);
            // In the air the body drifts on. Steer against that.
            if (!p.onGround() && careful) delta = delta.subtract(p.getDeltaMovement().scale(6)).horizontal();
            boolean steer = delta.horizontalDistance() >= 0.05;
            Navigator.steer(p, steer ? delta : p.getLookAngle(), steer);
            if (p.onGround() && step.to().getY() > HoleSight.feet(p).getY() && (p.horizontalCollision || away < 1.25)) input.start(ActionType.JUMP, Action.once());
        }
        if (++moving > (careful ? 80 : 40)) {
            input.stopMovement();
            return again(p, step.to(), "could not get to " + step.to().toShortString());
        }
        return Outcome.RUNNING;
    }

    private boolean canRestore(EntityPlayerMPFake p, BlockPos pos) {
        var under = pos.below();
        return !claims.inUse(p, pos) && !claims.inUse(p, under) && Protection.permits(p, pos) && Protection.permits(p, under)
                && rules.mayPlace(p, pos) && rules.mayPlace(p, under);
    }

    private Outcome pillar(java.util.function.Predicate<ItemStack> spend) {
        detail = "stepping up on a block";
        working = step.from();
        work = Pillar.plain(working, 1, spend);
        return Outcome.RUNNING;
    }

    private Outcome cut(EntityPlayerMPFake p, BlockPos pos) {
        var veil = HoleSight.before(p, pos);
        var target = veil == null ? pos : veil;
        var point = HoleSight.aim(p, target);
        if (point == null) return again(p, pos, "cannot reach " + pos.toShortString());
        detail = step.act() == Act.GATHER ? "digging a block to stand on" : "cutting a way out";
        Survival.inputs(p).stopMovement();
        working = target;
        work = BlockCut.bare(target, point, (at, state) -> Protection.permits(p, at) && HoleSight.sound(state)
                && (rules.mayCut(p, at, state) || HoleSight.plant(state)));
        return Outcome.RUNNING;
    }

    private Outcome work(EntityPlayerMPFake p) {
        var result = work.tick(p);
        if (result == Outcome.RUNNING) return result;
        String why = work.detail();
        boolean cut = work instanceof BlockCut, plug = work instanceof Place;
        raised();
        work.stop(p);
        work = null;
        if (plug) return Outcome.RUNNING;
        if (result == Outcome.FAILED) return again(p, working, why);
        if (!cut) {
            step = null;
            return Outcome.RUNNING;
        }
        cuts++;
        dug.add(working.immutable());
        var was = remembered.get(working);
        if (firstSoil == null && working.equals(step.to()) && was != null && (was.is(Blocks.DIRT) || was.is(Blocks.GRASS_BLOCK)))
            firstSoil = working.immutable();
        if (was != null && !HoleSight.plant(was)) rules.cut(working, was);
        remembered.put(working, p.level().getBlockState(working));
        boolean lava = LavaWatch.exposed(p, working) != null;
        if (lava || !p.isInWater() && sight(p).leaks(working)) {
            // It has not run in yet. Stop the gap and go another way.
            String stone = new HoleSight(p, claims, rules, remembered, refused, disliked).plug();
            var gap = working;
            var next = again(p, gap, lava ? "lava behind it" : "water behind it");
            if (stone != null && next == Outcome.RUNNING) work = new Place(claims, stone, gap);
            return next;
        }
        return Outcome.RUNNING;
    }

    /** The block cut for the pack falls beside the feet. Wait for it, or go and stand where it lies. */
    private Outcome pick(EntityPlayerMPFake p) {
        if (HoleSight.supply(p, rules::maySpend) > stock) {
            step = null;
            return Outcome.RUNNING;
        }
        var gap = step.cuts().getFirst();
        if (++waiting == 13) {
            var sight = sight(p);
            var beside = HoleSight.at(gap.atY(p.getBlockY()));
            // It fell where nobody should go after it.
            if (!HolePlan.floor(sight, beside) && !(gap.getY() < beside.y() && HolePlan.floor(sight, HoleSight.at(gap)))) waiting = 50;
        }
        if (waiting > 12 && waiting < 40) {
            var delta = Vec3.atBottomCenterOf(gap).subtract(p.position());
            Survival.inputs(p).stopMovement();
            if (delta.horizontalDistance() > 0.2) Navigator.steer(p, delta, true);
        }
        if (waiting <= 50) return Outcome.RUNNING;
        Survival.inputs(p).stopMovement();
        step = null;
        return ++mistakes > MISTAKES ? fail(p, "no way out found") : Outcome.RUNNING;
    }

    /** Open it, walk through and shut it again. */
    private Outcome door(EntityPlayerMPFake p) {
        var door = step.cuts().getFirst();
        var state = p.level().getBlockState(door);
        boolean gate = state.is(BlockTags.FENCE_GATES);
        detail = "going through a door";
        var input = Survival.inputs(p);
        if (++waiting > 80) {
            input.stopMovement();
            return again(p, door, "the door does not open");
        }
        if (!open) {
            input.stopMovement().setSneaking(false);
            if (waiting < 4) return Outcome.RUNNING;
            if (!swing(p, door, gate, false)) return again(p, door, "the door does not open");
            open = true;
            return Outcome.RUNNING;
        }
        var delta = Vec3.atBottomCenterOf(step.to()).subtract(p.position());
        if (!through && delta.horizontalDistance() > 0.3) {
            input.stopMovement();
            Navigator.steer(p, delta, true);
            return Outcome.RUNNING;
        }
        input.stopMovement();
        through = true;
        if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(door))) return Outcome.RUNNING;
        swing(p, door, gate, true);
        open = false;
        exit = step.to();
        detail = "out through the door";
        return Outcome.SUCCESS;
    }

    private boolean swing(EntityPlayerMPFake p, BlockPos door, boolean gate, boolean opened) {
        if (!gate) return DoorCheck.toggle(p, door, opened, null);
        var point = HoleSight.aim(p, door);
        var hit = point == null ? null : Sight.aim(p, door, point);
        if (hit == null) return false;
        UseBlock.click(p, hit);
        var after = p.level().getBlockState(door);
        return after.is(BlockTags.FENCE_GATES) && after.getValue(FenceGateBlock.OPEN) != opened;
    }

    /** Afloat: hold the jump key and make for the wall that is to be climbed. */
    private Outcome swim(EntityPlayerMPFake p) {
        var input = Survival.inputs(p).stopMovement();
        floating = true;
        input.start(ActionType.JUMP, Action.continuous());
        if (step != null) Navigator.steer(p, Vec3.atBottomCenterOf(step.to()).subtract(p.position()), true);
        return Outcome.RUNNING;
    }

    /** That did not work. Never try the same block twice. */
    private Outcome again(EntityPlayerMPFake p, BlockPos pos, String why) {
        refused.add(pos.immutable());
        script.clear();
        rest.clear();
        strolled = false;
        step = null;
        open = false;
        detail = why;
        return ++mistakes > MISTAKES ? fail(p, why) : Outcome.RUNNING;
    }

    private Outcome fail(EntityPlayerMPFake p, String why) {
        Survival.inputs(p).stopMovement();
        detail = why;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "hole_exit"; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    /** A block under the feet stands. It counts from then on, also when the climb is called off as soon as the body lands:
     * whoever owns the ground has to know what to clear away. */
    private void raised() {
        if (!(work instanceof Pillar pillar) || pillar.placed() == 0) return;
        placed++;
        // Taking it up again for another step would go round for ever.
        refused.add(working.immutable());
        rules.placed(working);
    }

    @Override public void stop(EntityPlayerMPFake p) {
        raised();
        if (work != null) work.stop(p);
        work = null;
        step = null;
        script.clear();
        open = false;
        land(p);
        Survival.inputs(p).stopMovement();
        Survival.inputs(p).setSneaking(false);
    }

    /** The same ground with every door for a wall. */
    private record Shut(HolePlan.Ground ground) implements HolePlan.Ground {
        @Override public Kind kind(HolePlan.At pos) { return ground.kind(pos) == Kind.DOOR ? Kind.BAD : ground.kind(pos); }
        @Override public int cut(HolePlan.At pos) { return ground.cut(pos); }
        @Override public boolean gift(HolePlan.At pos) { return ground.gift(pos); }
        @Override public boolean loose(HolePlan.At pos) { return ground.loose(pos); }
        @Override public boolean place(HolePlan.At pos) { return ground.place(pos); }
        @Override public int dislike(HolePlan.At feet) { return ground.dislike(feet); }
        @Override public boolean inside(HolePlan.At feet) { return ground.inside(feet); }
    }
}
