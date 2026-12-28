package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Search along one bearing, mine a visible outcrop and follow actual footfalls home with the batch. */
final class MaterialTrip implements Skill {
    static final int RANGE = 4096;
    /** How far a crew goes for something that one of them has seen. */
    static final int KNOWN = 768;
    private enum Step { OUT, APPROACH, CUT, TIMBER, ANIMAL, GROW, EAT, ASIDE, BACK }
    private final Claims claims;
    private final Settlement town;
    private final WildSource wild;
    private final boolean animal, timber;
    private final boolean anyTimber;
    /** For a building site, where others can go instead. */
    private final boolean crew;
    /** Ticks within which a trip for a site has to be sixteen blocks away from where it began. */
    private static final int SHUT = 1200;
    /** Ticks without a single piece after which a trip for a site turns round, on the first round of the country. */
    static final int PATIENCE = 1200;
    /** From this far a site gets its people home itself. */
    private static final int CALL = 96;
    private final WayHome wayHome = new WayHome();
    /** The longest stop for something beside the way. */
    private static final int STOP = 400;
    private int vain;
    /** How many of those went on a way that did not go on. */
    private int lost;
    private boolean spent;
    /** What else the site needs, and the stop for it. Such a stop is a trip of its own that never leaves the place. */
    private Wayside wayside;
    private Wayside.Stop along;
    private int taken;
    private boolean aside;
    private boolean localSand;
    private final OutcropSight sight;
    private final BlockPos from, to;
    private BlockPos home;
    /** The trip began in a tunnel or a shaft. Nobody carries logs back into that. */
    private boolean buried;
    private final Direction bearing;
    private float yaw;
    private Vec3 axis;
    private final String item;
    private final int start;
    private int due;
    private final int previousMisses;
    /** How far from home this trip looks without a report to follow. */
    private int reach;
    /** For what only dresses the house. Nobody goes far for that, not even to a place that somebody has seen. */
    private boolean dressing;
    private final List<BlockPos> path = new ArrayList<>();
    /** Where it has dug, by squares of the notebook. */
    private final java.util.Set<BlockPos> dug = new java.util.LinkedHashSet<>();
    private int ticks, stalls, distance, failures, settle, nearby, cuts, eatAfter, settleWait, looks;
    /** Ticks for one look all round, and how far from here more of a found material may lie. */
    private static final int ROUND = 16, MORE = 24;
    /** Trees within so many blocks of a place that nobody could get to are no better. */
    private static final int WOOD = 24;
    /** Groves felled for one load, and what was in the pack before the last of them. */
    private int groves, before, spills;
    /** Places it has gone on to with a part of its load, and whether it is on the way to the last of them. */
    private int places;
    private boolean further;
    /** The last job at the trees found no free trunk any more. */
    private boolean bare;
    /** How far down the legs over land may go. */
    private Downhill slope = new Downhill();
    /** For a site only: what to walk round. */
    private final SiteRing ring;
    private final Headway headway = new Headway();
    private final TripTimes times = new TripTimes();
    /** The tick at which it began to work at a place, and blocks to the first one that somebody had seen. */
    private int there = -1, way = -1;
    private boolean returning, departed, fertilized, recalled, fed;
    private boolean explored;
    private OutcropSight.Find seed;
    private ForageMap.Patch lead;
    /** It has walked past a large tree already. */
    private boolean passed;
    private GroveChart.Crown grove;
    private int reports, nextReport;
    /** It has got away from where it started. Until then a report it cannot follow says nothing about the place reported. */
    private boolean outside;
    private double lastRange;
    private OutcropSight.Find target;
    private Skill child;
    private Step step;
    private BlockPos leg;
    private String detail;

    MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to) {
        this(claims, p, item, due, from, to, null);
    }

    MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to, Settlement town) {
        this(claims, p, item, due, from, to, town, null);
    }

    static MaterialTrip timber(Claims claims, EntityPlayerMPFake p, int count, Direction direction) {
        return timber(claims, p, count, direction.toYRot());
    }

    static MaterialTrip timber(Claims claims, EntityPlayerMPFake p, int count, float bearing) {
        return new MaterialTrip(claims, p, "oak_log", count, null, null, null, bearing);
    }

    /**
     * One of a few who look for all that nobody has seen, see {@link Scouts}. The site tells it when it has come past some, and when to turn round.
     * @param onward where it goes on from the end of a way, or null for home
     */
    static MaterialTrip scout(Claims claims, EntityPlayerMPFake p, String item, Scouts.Way way, java.util.function.UnaryOperator<Scouts.Way> onward, BlockPos from, BlockPos to) {
        var trip = new MaterialTrip(claims, p, item, 1, from, to, null, null, way.from());
        trip.scouts = true;
        trip.reach = RANGE;
        trip.course = new ScoutCourse(way);
        trip.nextWay = onward;
        return trip;
    }

    /** What a scout is walking, for the site. */
    ScoutCourse course() { return course; }

    private ScoutCourse course;
    private java.util.function.UnaryOperator<Scouts.Way> nextWay;

    /** Turns a scout to the next corner of its way. False when it has nothing left to look at. */
    private boolean steer(EntityPlayerMPFake p, BlockPos feet) {
        while (course.done()) {
            var next = nextWay.apply(course.way());
            if (next == null) return false;
            course = new ScoutCourse(next);
            Olympus.LOG.info("event=schematic_scout_on agent={} at={} sides={} reach={} ticks={}", p.getScoreboardName(), feet.toShortString(), Scouts.sides(next), next.reach(), ticks);
        }
        double x = home.getX() + course.x() - feet.getX(), z = home.getZ() + course.z() - feet.getZ(), far = Math.max(1, Math.hypot(x, z));
        axis = new Vec3(x / far, 0, z / far);
        yaw = (float) Math.toDegrees(Math.atan2(-x, z));
        return true;
    }

    /** For what a scout has come past. Home is the site it left, by the way it came. */
    static MaterialTrip after(MaterialTrip scout, Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to) {
        var trip = new MaterialTrip(claims, p, item, due, from, to, null, null, scout.yaw);
        trip.home = scout.home;
        trip.path.clear();
        trip.path.addAll(scout.path);
        trip.reach = KNOWN;
        trip.outside = true;
        return trip;
    }

    /** It looks for more than its own material, and brings nothing by itself. */
    private boolean scouts;
    boolean scouting() { return scouts; }
    /** Hungry, and nothing in the pack to eat. */
    private boolean hungry;
    boolean hungry() { return hungry; }

    /** Nobody sets out like that. It would turn round on the first step, see {@link #tick}. */
    static boolean hungry(EntityPlayerMPFake p, String item) {
        int food = p.getFoodData().getFoodLevel();
        return Meal.slot(p) < 0 && (food <= 11 || item.endsWith("_log") && MealPolicy.low(food, p.getHealth()));
    }

    /** Whether somebody walks about for this and does not dig, burn or grow it. */
    static boolean takes(String item) { return item.endsWith("_log") && HouseEnvelope.log(item) || FieldMaterials.source(item) || WildSource.of(item) != null; }

    /** Out from the site into the open, or done with its way. */
    boolean left() { return outside || spent; }

    static MaterialTrip sand(Claims claims, EntityPlayerMPFake p, String grain, int count, BlockPos origin) {
        var trip = new MaterialTrip(claims, p, grain, count, origin, origin.offset(6, 0, 6));
        trip.localSand = true;
        trip.sight.bank(origin.getY());
        return trip;
    }

    private MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to,
                         Settlement town, Float timberDirection) {
        this(claims, p, item, due, from, to, town, timberDirection, null);
    }

    /** @param side of the sky to search, or null for the next one that nobody has been to */
    private MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to,
                         Settlement town, Float timberDirection, Float side) {
        anyTimber = timberDirection != null;
        crew = from != null;
        previousMisses = anyTimber ? claims.timberFailures(p) : 0;
        wild = WildSource.of(item);
        animal = wild != null && wild.shape() == WildSource.Shape.ANIMAL;
        timber = HouseEnvelope.log(item) && item.endsWith("_log");
        if (!timber && !FieldMaterials.source(item) && wild == null || animal && town == null)
            throw new IllegalArgumentException("Not a field material");
        this.town = town;
        this.claims = claims;
        this.item = anyTimber ? "timber" : item;
        this.due = Math.clamp(due, 1, wild != null ? wild.load() : FieldMaterials.source(item) ? SupplyPlan.PACK : 64);
        sight = new OutcropSight(claims, item, from, to, anyTimber);
        this.from = from;
        this.to = to;
        home = p.blockPosition().immutable();
        path.add(home);
        ring = crew ? new SiteRing(from, to) : null;
        buried = anyTimber && CaveAscent.underBank(p);
        bearing = anyTimber || side != null ? Direction.from2DDataValue(Math.round((anyTimber ? timberDirection : side) / 90f))
                : Direction.from2DDataValue(claims.vision.forage.heading(item, p.getUUID().hashCode() ^ item.hashCode()));
        yaw = anyTimber ? timberDirection : side != null ? side : bearing.toYRot();
        axis = Vec3.directionFromRotation(0, yaw);
        reach = anyTimber ? TimberRange.RADIUS : from == null ? RANGE : claims.vision.forage.reach(item);
        if (crew && Trim.late(item)) dressing();
        start = stock(p);
        detail = "scouting " + bearing.getName() + " for " + this.item;
    }

    /** Nothing but flowers, lamps or beds is made of it. */
    MaterialTrip dressing() {
        dressing = true;
        reach = Math.min(reach, Trim.FAR);
        return this;
    }

    private int known() { return dressing ? Trim.FAR : KNOWN; }

    /** Whoever stands there is back, wherever the trip has begun. Asked once a second on the way home. */
    private java.util.function.Predicate<EntityPlayerMPFake> site = p -> false;
    private boolean back;

    MaterialTrip until(java.util.function.Predicate<EntityPlayerMPFake> site) {
        this.site = site;
        return this;
    }

    /** Set out from somewhere else than the site and not to come back there. It ends where the last tree fell, and the way on begins there. */
    private boolean onward;

    MaterialTrip onward() {
        onward = true;
        return this;
    }

    /** For nothing that anybody waits for: whatever grows or lies within so many blocks of a finished house stays there. */
    MaterialTrip keepOff(int margin) {
        this.margin = margin;
        sight.keepOff(margin);
        return this;
    }
    private int margin;

    /** Up to two stacks of wood at once. The site takes 64, or it waits too long. */
    MaterialTrip bringing(int count) {
        due = Math.clamp(count, 1, SupplyPlan.PACK);
        return this;
    }

    /** The site needs these as well. Whatever of them shows beside the way comes along. */
    MaterialTrip also(Wayside wayside) {
        this.wayside = wayside;
        return this;
    }

    private static MaterialTrip aside(Claims claims, EntityPlayerMPFake p, Wayside.Stop stop, BlockPos from, BlockPos to) {
        var trip = new MaterialTrip(claims, p, stop.item(), stop.count(), from, to);
        trip.aside = true;
        trip.target = stop.find();
        return trip;
    }

    /** A flower is worth one look around. For the walls the crew goes twice as far when it has been everywhere close by. */
    private int patience() { return dressing ? PATIENCE : PATIENCE * Math.max(1, reach / ForageMap.FIRST_ROUND); }

    /** It ran out of time on the way to a place, see {@link Groves#astray}. */
    boolean astray() { return Groves.astray(vain, lost, patience()); }

    /** No way led to a place that it saw or that somebody had seen. A trip that found the place bare, or turned round for a wound or a meal, says nothing of the kind. */
    private boolean barred;
    boolean barred() { return barred; }

    Direction heading() { return bearing; }
    // Keep delivery legs and an actual tree approach intact. Budget one longer
    // exploration stop per outbound independent scout, even along a long coast.
    boolean canExplore() {
        return anyTimber && !returning && !explored && step == Step.OUT && child instanceof Walk;
    }
    void explored() { explored = true; }
    /** The crew has the material meanwhile. Turn round at the next safe step, without a cut or a drop left behind. */
    void recall() {
        recalled = true;
        if (child instanceof MaterialTrip side) side.recall();
        if (child instanceof BeachDig dig) dig.enough();
    }
    /** The same, and a large tree that is begun waits for later, see {@link SmallOrder#hurries}. */
    void hurry() {
        recall();
        if (child instanceof MaterialTrip side) side.hurry();
        if (child instanceof Gather trees) trees.hurry();
    }
    /** It looked for the material somewhere else than where it started, and nobody called it back. */
    boolean searched() { return (outside || spent) && !recalled; }
    String item() { return item; }
    int due() { return due; }
    // Use distinct canopy sightings for large orders. A chart is a bearing
    // only. Gather must still see and claim a natural tree of the right wood.
    void assignGrove(EntityPlayerMPFake p) {
        if (timber && !anyTimber && p.getHealth() > 10 && p.getFoodData().getFoodLevel() > 12
                && !MealPolicy.low(p.getFoodData().getFoodLevel(),p.getHealth()))
            // Nobody on the way to the site turns off to a wood far from there.
            grove = onward ? claims.grove(p, p.blockPosition(), FirstLoad.BESIDE) : claims.supplyGrove(p, item);
    }

    /** Between two trees or on the way, with nothing begun. {@link #stop} there and a later tick go on from the same place. */
    boolean between(EntityPlayerMPFake p) {
        return p.onGround() && !p.isInLiquid() && (child == null || child instanceof Walk || child instanceof Gather trees && trees.canReceiveWood());
    }

    /** One tree is down and the next one not begun. That lasts a single tick when the next one is known. */
    boolean treeDown() { return child instanceof Gather trees && trees.canReceiveWood(); }

    /** It has been at the trees for long enough, and has something to show for it. */
    private boolean late(EntityPlayerMPFake p) { return scouts && !course.way().near() && Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= Scouts.DUSK || crew && timber && !aside && there >= 0 && SmallOrder.late(ticks - there, stock(p) - start, due); }

    /** On the way home with what it has. */
    boolean homebound() { return returning; }
    /** Still at the site, so nobody knows which place it goes to. */
    boolean leaving() { return !outside && !returning; }
    @Override public String skillName() { return anyTimber ? "forage" : Skill.super.skillName(); }
    @Override public boolean canResumeAway() { return timber && (child == null || child instanceof Walk); }
    @Override public String detail() {
        if (step == Step.TIMBER && child != null) return item + " · " + child.detail();
        return (step == Step.ANIMAL || step == Step.GROW) && child != null ? child.detail() : detail;
    }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        return child == null || child.yieldForRetreat(p);
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        Survival.inputs(p).stopMovement();
    }

    private int stock(EntityPlayerMPFake p) {
        if (anyTimber) return MenuActions.inventory(p).stream().filter(s -> HouseEnvelope.log(s.id()))
                .mapToInt(CraftPlan.Stack::count).sum();
        int have = Procure.stock(p, item);
        String ingredient = FieldMaterials.substitute(item);
        return ingredient.isEmpty() ? have : have + Procure.stock(p, ingredient) / 4;
    }

    private static boolean sandy(BlockState state) { return state.is(Blocks.SAND) || state.is(Blocks.RED_SAND) || state.is(Blocks.GRAVEL); }

    /** Gravel is flint one time in ten. That is picked up as well. */
    private static java.util.Set<net.minecraft.world.item.Item> drops(net.minecraft.world.item.Item drop) {
        return drop == Items.GRAVEL ? java.util.Set.of(drop, Items.FLINT) : java.util.Set.of(drop);
    }

    private Outcome run(Step next, Skill action) {
        // Walking burns no sprint exhaustion. Without a meal in the pack the food budget is for slopes and the journey home.
        // With one a hundred blocks at a run cost half a loaf and save five seconds.
        if (timber && !fed && action instanceof Walk walk) walk.conserveFood();
        // Work at a place that somebody has seen: whatever lies round it, the next leg starts from there.
        if (next != Step.OUT && next != Step.APPROACH && next != Step.EAT && !(next == Step.BACK && wayHome.straight())) slope = new Downhill();
        step = next;
        child = action;
        return Outcome.RUNNING;
    }

    private int forward(BlockPos at) {
        return (int) Math.round((at.getX() - home.getX()) * axis.x + (at.getZ() - home.getZ()) * axis.z);
    }

    private boolean supplied(EntityPlayerMPFake p) {
        if (timber) return true;
        if (item.equals("leather"))
            return Hunt.axe(p) && Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
        if (item.equals("ink_sac")) return MeleeDefense.weapon(p, false) >= 0;
        if (wild != null) return StudioHarvest.slot(p, item) >= 0;
        return FieldMaterials.BANK.contains(item) || FieldTools.level(p, "pickaxe") >= 1;
    }

    private Skill herd(EntityPlayerMPFake p) {
        if (item.equals("ink_sac")) return SquidPrey.find(p, claims);
        return item.endsWith("_wool") ? StudioWool.find(p, claims, town, item) : Hunt.forRoom(p, claims, town, false);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.level() != p.level().getServer().overworld() || ++ticks > 90000)
            return fail("interrupted while fetching " + item);
        var feet = p.blockPosition();
        var phase = phase();
        if (phase == TripTimes.Phase.OUT) times.out(step == Step.APPROACH ? TripTimes.Lead.SEEN : lead != null || grove != null ? TripTimes.Lead.REPORT : TripTimes.Lead.SCOUTING);
        else times.add(phase);
        if (idle(p)) times.stood(phase);
        if (ticks % 10 == 0) times.at(Math.sqrt(home.distSqr(feet)));
        if (there < 0 && (step == Step.CUT || step == Step.TIMBER || step == Step.ANIMAL)) there = ticks;
        boolean steady = p.onGround() && !p.isInLiquid();
        if (buried && steady && !CaveAscent.underBank(p)) {
            // Out in the open for the first time: the trip begins here.
            buried = false;
            home = feet.immutable();
            path.clear();
            path.add(home);
        }
        if (scouts && !returning && ticks % 20 == 0) course.at(feet.getX() - home.getX(), feet.getZ() - home.getZ(), 20);
        if (crew && !scouts && !aside && !localSand && ticks % 20 == 0 && step != Step.ASIDE && !(child instanceof BeachDig) && !returning && (stock(p) <= start || further) && !heading(p, feet)
                && (lead == null || dressing) && (vain += 20) > patience()) spent = true;
        int food = p.getFoodData().getFoodLevel();
        fed = food > 12 && Meal.slot(p) >= 0;
        boolean needMeal = timber && MealPolicy.low(food, p.getHealth());
        if (steady && (!returning || wayHome.straight()) && path.size() < 512 && path.getLast().distSqr(feet) >= 16 * 16)
            path.add(feet.immutable());
        if (child != null) {
            // Stop for a meal or turn back at a reversible checkpoint. Never leave a pending cut or drop.
            if (needMeal && !returning && steady
                    && (child instanceof Walk || child instanceof Gather g && g.canReceiveWood())) {
                stop(p);
                return Outcome.RUNNING;
            }
            if (returning && step == Step.BACK && steady && child instanceof Walk && ticks % 20 == 0 && site.test(p)) {
                stop(p);
                back = true;
                return Outcome.RUNNING;
            }
            if ((recalled || spent || late(p)) && !returning && steady && (child instanceof Walk || child instanceof Gather g && g.canReceiveWood())) {
                stop(p);
                returning = true;
                return Outcome.RUNNING;
            }
            // Gather verifies its own trunk. Do not try to walk into the crown that revealed it.
            if (timber && step == Step.APPROACH && steady && feet.distSqr(target.pos()) <= 10 * 10) {
                stop(p);
                return Outcome.RUNNING;
            }
            // A look all round shows whether there is a tree left. A person goes home with four logs then, or on to another wood:
            // seventy-eight of a thousand trips walked about at a bare spot for four hundred to two thousand ticks.
            if (crew && timber && step == Step.TIMBER && steady && child instanceof Gather g && g.strays()) {
                stop(p);
                bare = true;
                int load = stock(p) - start;
                Olympus.LOG.info("event=grove_bare agent={} item={} at={} load={} due={} ticks={}", p.getScoreboardName(), item, feet.toShortString(), load, due, ticks);
                finish(p, load > 0 ? Outcome.SUCCESS : Outcome.FAILED);
                if (load > 0) return Outcome.RUNNING;
                // For this trip only: the trees may just belong to somebody who is at them.
                if (sight.bare(feet.immutable()) >= Groves.MOST) returning = true;
                vain = Groves.after(vain, patience());
                lead = null;
                return Outcome.RUNNING;
            }
            // Incidental pickups can finish a scout's load before the current tree work ends.
            if (anyTimber && step == Step.TIMBER && child instanceof Gather g && g.canReceiveWood()
                    && stock(p) - start >= due) {
                stop(p);
                returning = true;
                return Outcome.RUNNING;
            }
            if (wayside != null && ticks % 2 == 1 && steady && !recalled && (step == Step.OUT || step == Step.BACK) && child instanceof Walk) {
                along = wayside.look(p, p.getYRot());
                if (along != null) {
                    stop(p);
                    stalls = 0;
                    detail = "taking " + along.item() + " along";
                    return run(Step.ASIDE, aside(claims, p, along, from, to));
                }
            }
            if (step == Step.OUT && steady && ticks % 2 == 0) {
                if (animal && ticks % 20 == 0) {
                    var order = herd(p);
                    if (order != null) {
                        stop(p);
                        return run(Step.ANIMAL, order);
                    }
                }
                if (!animal && lead != null && ticks % 10 == 0) target = worth(p, feet, sight.recheck(p, lead));
                // A scout only takes note of it. What it brings is a trip of its own, with a whole load.
                if (scouts) sight.sweep(p, yaw);
                else if (!animal && target == null && grove == null) target = worth(p, feet, sight.sweep(p, yaw));
                if (target != null || feet.atY(leg.getY()).distSqr(leg) <= 9 || p.getHealth() <= 10) {
                    stalls = 0;
                    stop(p);
                    return Outcome.RUNNING;
                }
            }
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            if (step == Step.GROW && result == Outcome.FAILED)
                Olympus.LOG.info("event=field_growth_failed agent={} item={} reason={}",
                        p.getScoreboardName(), item, child.detail());
            if (child instanceof MaterialTrip side) taken = side.stock(p) - side.start;
            if (child instanceof Gather grove) bare = grove.bare();
            stop(p);
            return finish(p, result);
        }
        if (settle-- > 0) return Outcome.RUNNING;
        if (!steady) return ++settleWait > 120 ? fail("no safe footing while fetching " + item) : Outcome.RUNNING;
        settleWait = 0;
        int load = stock(p) - start;
        if ((food <= 14 || needMeal) && Meal.slot(p) >= 0 && ticks >= eatAfter) return run(Step.EAT, new Meal());
        int radius = lead == null ? reach : Math.max(reach, known());
        if (!returning && load <= 0 && Meal.slot(p) < 0 && (needMeal || food <= 11)) hungry = true;
        if (failures >= 16 && load > 0 && !returning) leaves(p, load);
        if (recalled || spent || late(p) || aside && ticks > STOP || load >= due || needMeal || food <= 11 || p.getHealth() <= 10 || p.getInventory().getFreeSlot() < 0
                || failures >= 16 || cuts >= (wild == null ? 80 : wild.chance() ? 200 : Math.max(80, wild.load())) || ticks >= 40000 || home.distSqr(feet) >= radius * radius
                || localSand && (home.distSqr(feet) > 96 * 96 || ticks > 3200)
                || !scouts && !supplied(p)) returning = true;
        if (returning) return homeward(p, load);
        if (grove != null) {
            lastRange = range(feet, grove.x(), grove.z());
            if (stalls >= 3) {
                claims.stalledGrove(p,grove);
                grove = null;
                stalls = 0;
            } else if (lastRange <= 10) {
                grove = null;
                return run(Step.TIMBER, new Gather(claims, Math.clamp(due-load,1,16), null, 32).keepOff(margin)
                        .ofWood(StudioTimber.species(item)).forCrew().timed(times).carrying(Math.max(0, load)));
            } else {
                detail = "heading to mapped grove for " + item + " · " + (int)lastRange + " blocks";
                return out(p, feet, grove.x(), grove.z(), 24);
            }
        }
        if (animal) {
            var order = herd(p);
            if (order != null) return run(Step.ANIMAL, order);
        } else if (target == null && !scouts && nearby < sight.passes()) {
            target = worth(p, feet, sight.near(p, nearby++));
            if (target == null) return Outcome.RUNNING;
        }
        if (target != null) {
            if (timber && feet.distSqr(target.pos()) <= 16 * 16) {
                // For a site the whole load is felled in one go. The way there and back costs as much as two trees.
                before = load;
                reached(target.pos().getX(), target.pos().getZ());
                sight.elsewhere(feet.immutable());
                return run(Step.TIMBER, new Gather(claims, Math.clamp(due - load, 1, crew ? 64 : 16), null, 24).keepOff(margin)
                        .ofWood(anyTimber ? null : StudioTimber.species(item)).forCrew().timed(times).carrying(Math.max(0, load)).unless(crew && !anyTimber && !passed ? () -> passes(p) : null));
            }
            if (p.getEyePosition().distanceTo(target.point()) <= 4.25) {
                if (!fertilized && item.equals("moss_block") && due - load > 1) {
                    var grow = SeedPatch.moss(p, claims, target.pos());
                    if (grow != null) {
                        fertilized = true;
                        seed = target;
                        return run(Step.GROW, grow);
                    }
                }
                if (item.equals("honeycomb")) {
                    detail = "taking honeycomb · " + load + "/" + due;
                    return run(Step.CUT, new HoneyShear(claims, target));
                }
                var cut = sight.cut(p, target);
                if (cut == null) {
                    reject();
                    return Outcome.RUNNING;
                }
                var drop = wild != null ? BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item))
                        : target.state().is(Blocks.CLAY) ? Items.CLAY_BALL : target.state().getBlock().asItem();
                detail = "mining " + item + " · " + load + "/" + due;
                // Sand, clay and rock lie in beds. A person digs out what is in reach before the next step.
                if (wild == null && FieldMaterials.source(item)) {
                    int blocks = Math.ceilDiv(due - load, drop == Items.CLAY_BALL ? 4 : 1);
                    // For sandstone it would take four of sand each, and that is not worth it by this way yet.
                    boolean beach = sandy(target.state()) && !item.endsWith("sandstone") && target.pos().getY() == feet.getY() - 1 && BeachDig.shore(p);
                    return run(Step.CUT, beach ? new BeachDig(claims, p, blocks, drops(drop), sight::shoal)
                            : new Seam(claims, cut, blocks, drops(drop), sight::beside));
                }
                var harvest = new FieldCut(claims, cut, p, drop);
                if (wild != null && wild.shape() == WildSource.Shape.STALK && !item.equals("sugar_cane")) harvest.pieces();
                // Gravel is flint one time in ten.
                if (wild != null && wild.chance() || item.equals("gravel")) harvest.chance();
                return run(Step.CUT, harvest);
            }
            if (Math.abs(feet.getY() - target.pos().getY()) > 10 || step == Step.APPROACH) {
                // It stands below or in front of the piece, and the hand does not get there.
                barred = true;
                reject();
                return Outcome.RUNNING;
            }
            detail = "approaching visible " + item;
            return run(Step.APPROACH, new Walk(target.pos().atY(feet.getY()), 1.8).surfaceTrip(feet).overland(slope));
        }
        // The place is found, so the whole load comes from here. One look round shows whether there is more of it close by.
        if (load > 0 && load < due && !timber && !animal && looks < ROUND) {
            looks++;
            step = Step.OUT;
            target = worth(p, feet, sight.sweep(p, yaw));
            if (target != null && p.getEyePosition().distanceTo(target.point()) > MORE) target = null;
            return Outcome.RUNNING;
        }
        if (scouts && outside && stalls >= 6) {
            course.skip();
            stalls = 0;
        }
        // Steps to and fro on a roof are no way out. Somebody else has to go.
        if (load > 0 && (!further || lead == null)) {
            if (!further) leaves(p, load);
            further = another(p, feet, load);
        }
        if (load > 0 && !further || aside || stalls >= 6 || crew && !outside && path.size() == 1 && ticks > SHUT) return homeward(p, load);
        if (!outside && path.size() > 1) {
            outside = true;
            reports = nextReport = 0;
        }
        if (!localSand && !scouts && (lead != null || reports < 4 && ticks >= nextReport)) {
            var guide = followReport(p, feet);
            if (guide != null) return guide;
        }
        if (scouts && !steer(p, feet)) return homeward(p, load);
        distance = forward(feet);
        int drift = switch (stalls) { case 1 -> 12; case 2 -> -12; case 3 -> 20; case 4 -> -20; default -> 0; };
        int span = stalls < 3 ? 28 : 12;
        var ahead = feet.offset((int) Math.round(axis.x * span - axis.z * drift), 0,
                (int) Math.round(axis.z * span + axis.x * drift));
        leg = stretch(feet, ahead.getX(), ahead.getZ(), span + 8);
        if (!p.level().getWorldBorder().isWithinBounds(leg)) return homeward(p, load);
        if (!departed) {
            departed = true;
            if (!anyTimber && !scouts) claims.vision.forage.departed(item, bearing.get2DDataValue());
        }
        detail = "scouting " + (scouts ? course.side() : bearing.getName()) + " for " + item + " · " + (scouts ? (int) Math.sqrt(home.distSqr(feet)) : Math.max(0, distance)) + " blocks";
        return out(p, feet, ahead.getX(), ahead.getZ(), span + 8);
    }

    /** Walk toward an observed patch in short surface legs. Search again when close, and retire empty leads. */
    private Outcome followReport(EntityPlayerMPFake p, BlockPos feet) {
        var map = claims.vision.forage;
        int now = p.level().getServer().getTickCount();
        if (lead == null) {
            lead = place(p, feet, due, now, patch -> false);
            if (lead == null) { nextReport = ticks + 400; return null; }
            reports++;
            stalls = 0;
        }
        if (crew) map.goes(item, p.getUUID(), lead, due - Math.max(0, stock(p) - start), now);
        lastRange = range(feet, lead.x(), lead.z());
        var at = new BlockPos(lead.x(), lead.y(), lead.z());
        if (stalls >= 3 || !p.level().getWorldBorder().isWithinBounds(at) || Protection.blocked(p.level(), at)
                || claims.building(at) || claims.inYard(at) || !timber && claims.nearSettlement(at)) {
            // No way out on that side. Leave by the other one first, and then see about the reports again.
            if (!outside && stalls >= 3) reports = 4;
            else if (crew && stalls >= 3) giveUp(p, lead.x(), lead.z());
            else map.checked(item, lead, now);
            lead = null;
            stalls = 0;
            return Outcome.RUNNING;
        }
        if (!animal) target = worth(p, feet, sight.recheck(p, lead));
        if (target != null) return Outcome.RUNNING;
        if (lastRange <= 3.5) {
            reached(lead.x(), lead.z());
            // Moss naturally grows both azalea forms. In a witnessed flower patch use one dose
            // to try to renew the local variety. Credit only pickups from subsequent real cuts.
            if (!fertilized) {
                var grow = lead.item().equals("moss_block") && item.endsWith("azalea") ? SeedPatch.moss(p, claims, at)
                        : item.endsWith("_tulip") && lead.item().endsWith("_tulip")
                        ? SeedPatch.grass(p, claims, "growing flowers for " + item) : null;
                if (grow != null) {
                    fertilized = true;
                    return run(Step.GROW, grow);
                }
            }
            map.checked(item, lead, now);
            lead = null;
            nearby = looks = 0;
            return Outcome.RUNNING;
        }
        detail = "checking reported " + lead.item() + " for " + item + " · " + (int) lastRange + " blocks";
        return out(p, feet, lead.x(), lead.z(), 26);
    }

    /** The place that is worth the way for so many, by what the crew has seen and who is on the way already. */
    private ForageMap.Patch place(EntityPlayerMPFake p, BlockPos feet, int pieces, int now, java.util.function.Predicate<ForageMap.Patch> not) {
        java.util.function.Predicate<ForageMap.Patch> closed = patch -> sight.left(patch.x(), patch.z()) || closed(p, patch.x(), patch.z(), now) || not.test(patch);
        var map = claims.vision.forage;
        int far = Math.max(reach, known());
        if (!crew) return map.lead(item, feet.getX(), feet.getZ(), home.getX(), home.getZ(), far, now, closed);
        var ground = claims.surface.get();
        java.util.function.ToIntFunction<ForageMap.Patch> water = patch -> RawPlaces.water(ground, feet.getX(), feet.getZ(), patch.x(), patch.z()) + RawPlaces.water(ground, patch.x(), patch.z(), home.getX(), home.getZ());
        var next = map.next(item, p.getUUID(), pieces, feet.getX(), feet.getZ(), home.getX(), home.getZ(), far, now, closed, water::applyAsInt);
        if (next != null && FieldMaterials.source(item)) Olympus.LOG.info("event=trip_place agent={} item={} at={} to={}, {} columns={} blocks={} water={} due={} ticks={}", p.getScoreboardName(), item, feet.toShortString(),
                next.x(), next.z(), Long.bitCount(next.columns()), (int) next.distance(feet.getX(), feet.getZ()), water.applyAsInt(next), pieces, ticks);
        return next;
    }

    /**
     * With less than half of a load it goes on to the next place that somebody has seen, as with trees, see {@link Groves}. The squares beside the last one
     * belong to the same place. Everything it sets out for closes when there is nothing, so this comes to an end.
     */
    private boolean another(EntityPlayerMPFake p, BlockPos feet, int load) {
        if (!crew || aside || localSand || scouts || timber || animal || recalled || !RawPlaces.another(due, load, places)) return false;
        int now = p.level().getServer().getTickCount();
        double back = Math.sqrt(home.distSqr(feet));
        lead = place(p, feet, due - load, now, patch -> !RawPlaces.onTheWay(patch.distance(feet.getX(), feet.getZ()), patch.distance(home.getX(), home.getZ()), back));
        if (lead == null) return false;
        if (lead.distance(feet.getX(), feet.getZ()) > ForageMap.AROUND) places++;
        stalls = 0;
        Olympus.LOG.info("event=trip_further agent={} item={} at={} to={}, {} load={} due={} places={} ticks={}", p.getScoreboardName(), item, feet.toShortString(), lead.x(), lead.z(), load, due, places, ticks);
        return true;
    }

    private Outcome finish(EntityPlayerMPFake p, Outcome result) {
        switch (step) {
            case OUT -> {
                // The way off the site may well begin by leading away from the wood.
                if (!exits.isEmpty() && leg.equals(exits.getLast())) break;
                double moved = grove != null ? lastRange - range(p.blockPosition(), grove.x(), grove.z())
                        : lead == null ? forward(p.blockPosition()) - distance
                        : lastRange - range(p.blockPosition(), lead.x(), lead.z());
                stalls = moved < 3 ? stalls + 1 : 0;
            }
            case APPROACH -> {
                if (result == Outcome.FAILED) {
                    barred = true;
                    reject();
                }
            }
            case EAT -> eatAfter = ticks + 100;
            case ASIDE -> {
                Olympus.LOG.info("event=wayside agent={} item={} got={} due={} on the way for {}", p.getScoreboardName(), along.item(), taken, along.count(), item);
                wayside.left(along, taken);
                settle = 3;
            }
            case BACK -> {
                boolean empty = stock(p) <= start;
                int away = (int) Math.sqrt(home.distSqr(p.blockPosition()));
                if (result == Outcome.FAILED && wayHome.strays()) {
                    Olympus.LOG.info("event=trip_strayed agent={} item={} at={} home={}", p.getScoreboardName(), item, p.blockPosition().toShortString(), home.toShortString());
                    break;
                }
                // With empty hands nobody has to come home by their own steps. The site calls them from where they stand.
                if (result == Outcome.FAILED && (++stalls > 4 || empty && crew && !anyTimber && away <= CALL))
                    return fail(stranded(empty, item, bearing.getName(), away));
                if (result == Outcome.SUCCESS) stalls = 0;
            }
            case CUT -> {
                if (result == Outcome.FAILED) reject();
                else {
                    cuts++;
                    if (target != null && dug.size() < 24) dug.add(ForageMap.square(target.pos().getX(), target.pos().getZ()));
                    nearby = looks = 0;
                    target = null;
                    settle = 3;
                    if (lead != null && crew) claims.vision.forage.goes(item, p.getUUID(), lead, Math.max(1, due - stock(p) + start), p.level().getServer().getTickCount());
                    further = false;
                }
            }
            case ANIMAL -> {
                if (result == Outcome.FAILED) failures++;
                settle = 10;
            }
            case GROW -> {
                if (result == Outcome.SUCCESS && seed != null) sight.skip(seed);
                target = null;
                seed = null;
                nearby = 0;
                settle = 6;
            }
            case TIMBER -> {
                int load = stock(p) - start;
                if (load <= 0) {
                    sight.elsewhere(null);
                    reject();
                } else if (crew && !recalled && Groves.same(due, load, before, bare, spills)) {
                    spills++;
                    sight.elsewhere(null);
                    target = null;
                    nearby = 0;
                } else if (crew && !recalled && Groves.another(due, load, before, ++groves)) {
                    target = null;
                    nearby = 0;
                } else returning = true;
                settle = 5;
            }
        }
        return Outcome.RUNNING;
    }

    /** Nothing more of it in sight here. When that was next to nothing of a load, nobody of the crew goes there again for a while. */
    private void leaves(EntityPlayerMPFake p, int load) {
        if (!crew || aside || !FieldMaterials.source(item)) return;
        int now = p.level().getServer().getTickCount();
        boolean little = little(load, due, FieldMaterials.substitute(item).isEmpty() ? 64 : 16);
        for (var at : dug) {
            claims.vision.forage.bare(item, at, now);
            if (little) claims.vision.forage.spend(item, at, now);
        }
        dug.clear();
        if (!little) return;
        Olympus.LOG.info("event=trip_spent agent={} item={} at={} load={} due={} ticks={}", p.getScoreboardName(), item, p.blockPosition().toShortString(), load, due, ticks);
    }

    /**
     * Not a third of what was asked for, or of a stack when more was asked for. A few pieces for the last cells are a whole load.
     * @param stack pieces that one stack makes. Four sands are one sandstone
     */
    static boolean little(int load, int due, int stack) { return 3 * load <= Math.min(due, stack); }

    private void reject() {
        if (target != null) sight.skip(target);
        target = null;
        failures++;
    }

    /** On the way to a place that somebody has seen, which is worth it as long as the way leads anywhere. Nobody looks for ever for one
     * that nobody has seen. */
    private boolean heading(EntityPlayerMPFake p, BlockPos feet) {
        if (dressing || !(child instanceof Walk) || step != Step.OUT && step != Step.APPROACH || grove == null && lead == null && target == null) return false;
        int x = grove != null ? grove.x() : lead != null ? lead.x() : target.pos().getX();
        int z = grove != null ? grove.z() : lead != null ? lead.z() : target.pos().getZ();
        double left = range(feet, x, z);
        // From where it set out. A second place does not make the first one any better.
        if (way < 0) way = ticks / 5 + (int) left;
        // Nobody stops in the middle of a jump.
        if (!p.onGround() || !headway.stuck(x, z, left, feet, 20)) return true;
        Olympus.LOG.info("event=trip_stuck agent={} item={} at={} place={}, {} left={} ticks={}", p.getScoreboardName(), item, feet.toShortString(), x, z, (int) left, ticks);
        stop(p);
        // Whoever has walked to and fro for so long does not look for as long again.
        vain += headway.lost();
        lost += headway.lost();
        if (target != null) sight.skip(target);
        if (grove != null) claims.stalledGrove(p, grove);
        else giveUp(p, x, z);
        target = null;
        grove = null;
        lead = null;
        stalls = 0;
        return true;
    }

    /** Whether the crew still counts on it, see {@link Heads#counts}. */
    boolean counts(EntityPlayerMPFake p) { return Heads.counts(Math.max(0, stock(p) - start), ticks, there < 0 ? -1 : ticks - there, way); }

    /** Whether the bill counts on the rest of the load, see {@link Heads#promises}. */
    boolean promises(EntityPlayerMPFake p, int idle) { return Heads.promises(Math.max(0, stock(p) - start), idle, ticks, there < 0 ? -1 : ticks - there, way); }

    /** It has some, or is still on its way to a place that somebody has seen. */
    boolean finds(EntityPlayerMPFake p) { return stock(p) > start || there < 0 && way >= 0 && counts(p); }

    /** On the ground without a step. Only for the log. */
    static boolean idle(EntityPlayerMPFake p) { return p.onGround() && p.getDeltaMovement().horizontalDistanceSqr() < 0.0016; }

    private TripTimes.Phase phase() {
        if (returning && step != Step.EAT) return TripTimes.Phase.BACK;
        if (step == null) return TripTimes.Phase.OUT;
        return switch (step) {
            case OUT, APPROACH -> TripTimes.Phase.OUT;
            case CUT, TIMBER, ANIMAL -> child instanceof Gather gather ? gather.phase() : TripTimes.Phase.CUT;
            case BACK -> TripTimes.Phase.BACK;
            default -> TripTimes.Phase.OTHER;
        };
    }

    /** This resident leaves the wood around the place alone for a while, and the others do as soon as a second one has failed. */
    private void giveUp(EntityPlayerMPFake p, int x, int z) {
        barred = true;
        claims.vision.unreached.add(ForageMap.square(x, z), p.level().getServer().getTickCount(), p.getUUID());
    }

    /** Somebody has got there after all, so the others may go there again as well. */
    private void reached(int x, int z) {
        if (crew) claims.vision.unreached.cut(new BlockPos(x, 0, z), WOOD);
    }

    /** The wood was given up, or this tree. */
    private boolean closed(EntityPlayerMPFake p, int x, int z, int now) {
        var at = new BlockPos(x, 0, z);
        return crew && (claims.vision.unreached.closed(at, now, p.getUUID(), WOOD) || claims.vision.givenUp.closed(at, now, p.getUUID()) || claims.vision.forage.spent(item, x, z, now)
                || margin > 0 && claims.besideHouse(at, margin));
    }

    /** Whether to walk past a tree that is too large for this order: once in a trip, and when the crew has seen a trunk of the same wood in
     * another grove close by. The way there is 170 ticks at most, and a large oak takes 2,000 more than an ordinary one. */
    private boolean passes(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        int now = p.level().getServer().getTickCount();
        passed = claims.vision.forage.lead(item, feet.getX(), feet.getZ(), home.getX(), home.getZ(), Math.max(reach, known()), now, patch -> !patch.item().equals(item)
                || !Groves.next(patch.x() - feet.getX(), patch.z() - feet.getZ()) || sight.left(patch.x(), patch.z()) || closed(p, patch.x(), patch.z(), now)) != null;
        return passed;
    }

    /** What was seen, unless it stands in a wood that was given up. Whatever is close by is tried all the same. */
    private OutcropSight.Find worth(EntityPlayerMPFake p, BlockPos feet, OutcropSight.Find seen) {
        if (seen == null || feet.distSqr(seen.pos()) <= 16 * 16 || !closed(p, seen.pos().getX(), seen.pos().getZ(), p.level().getServer().getTickCount())) return seen;
        sight.skip(seen);
        return null;
    }

    /** Blocks to there, round the site when that lies in between. */
    private double range(BlockPos feet, int x, int z) {
        return ring == null ? Math.hypot(x - feet.getX(), z - feet.getZ()) : ring.way(feet.getX(), feet.getZ(), x, z);
    }

    /** So often a trip looks for a way off the site. */
    private static final int EXITS = 3;
    /** The places on the edge by which it has left. */
    private final List<BlockPos> exits = new ArrayList<>();
    private int asked;

    /**
     * One stretch of the way there. Whoever is on the site leaves it first by the way its crew knows, to the edge from which the way does
     * not lead back over it. The corners of the site are for those who come from outside: one of them lay behind an inlet, and
     * three trips for wood went to and fro before it, 250 to 570 ticks longer than a slow trip takes.
     */
    private Outcome out(EntityPlayerMPFake p, BlockPos feet, int x, int z, int most) {
        if (ring != null && Crossings.again(feet, exits) && asked < EXITS && p.getHealth() > 6 && !p.isOnFire() && !ring.holds(x, z) && (ring.holds(feet.getX(), feet.getZ()) || ring.next(feet, x, z) != null)) {
            var on = Crossings.at(p.level(), feet);
            // One resident searches in a tick. The next one has its turn.
            if (on != null && !Crossings.turn(p.level().getServer().getTickCount())) return Outcome.RUNNING;
            if (on != null) {
                asked++;
                var way = on.off(p, Crossings.onward(ring, x, z, exits));
                Olympus.LOG.info("event=trip_exit agent={} from={} to={}, {} exit={} asked={}", p.getScoreboardName(), feet.toShortString(), x, z,
                        way == null ? "none" : way.end().toShortString(), asked);
                if (way != null) {
                    leg = way.end();
                    exits.add(leg);
                    return run(Step.OUT, new Walk(leg, 2).timberTrip(feet, claims).by(way));
                }
            }
        }
        leg = stretch(feet, x, z, most);
        return run(Step.OUT, new Walk(leg, 3).timberTrip(feet, claims).overland(slope, ring));
    }

    /** One stretch of the way there, or to the corner of the site that comes first. */
    private BlockPos stretch(BlockPos feet, int x, int z, int most) {
        var corner = ring == null ? null : ring.next(feet, x, z);
        int dx = (corner == null ? x : corner.getX()) - feet.getX(), dz = (corner == null ? z : corner.getZ()) - feet.getZ();
        double scale = Math.min(1, most / Math.hypot(dx, dz));
        return feet.offset((int) Math.round(dx * scale), 0, (int) Math.round(dz * scale));
    }

    private Outcome homeward(EntityPlayerMPFake p, int load) {
        // The trip that stopped here goes on by itself.
        if (aside) return load > 0 ? Outcome.SUCCESS : fail("no more " + item + " here");
        if (!returning || step != Step.BACK && step != Step.EAT) stalls = 0;
        if (crew) claims.vision.forage.leaves(item, p.getUUID());
        returning = true;
        var feet = p.blockPosition();
        // Cut the corners of the way out as long as nothing stands in between.
        WayHome.trim(path, feet, stalls == 0);
        if (back || onward || home.distSqr(feet) <= 9) {
            if (crew) Olympus.LOG.info("event=trip_times agent={} item={} load={} ticks={} {}", p.getScoreboardName(), item, load, ticks, times);
            if (load <= 0) {
                if (recalled) {
                    detail = "called back from the search for " + item;
                    return Outcome.SUCCESS;
                }
                if (anyTimber) claims.missedTimber(p, previousMisses);
                if (hungry) return fail("too hungry to go for " + item);
                return fail("returned without " + item + " from " + (scouts ? course.side() : bearing.getName()) + (spent ? ", nothing in " + vain + " ticks" : ""));
            }
            if (!anyTimber) claims.vision.forage.found(item);
            detail = "returned with " + load + " toward " + item;
            return Outcome.SUCCESS;
        }
        if (stalls == 2 && path.size() > 1) path.removeLast();
        detail = homebound(load, item) + (int) Math.sqrt(home.distSqr(feet)) + " blocks to go";
        boolean before = wayHome.straight();
        if (crew && !localSand && stalls == 0 && wayHome.straight(path, feet)) {
            if (!before) Olympus.LOG.info("event=trip_straight agent={} item={} at={} home={}", p.getScoreboardName(), item, feet.toShortString(), home.toShortString());
            leg = WayHome.leg(feet, home);
            return run(Step.BACK, leg.equals(home) ? new Walk(home, 2.5).timberReturn(feet, claims) : new Walk(leg, 3).timberTrip(feet, claims).overland(slope));
        }
        return run(Step.BACK, new Walk(path.getLast(), 2.5).timberReturn(feet, claims));
    }

    /** What a trip says when its way home does not go on. */
    static String stranded(boolean empty, String item, String side, int away) {
        return empty ? "found no " + item + " to the " + side + ", " + away + " blocks from home" : "return route blocked while carrying " + item;
    }

    static String homebound(int load, String item) {
        return load > 0 ? "bringing " + item + " back · " : "coming home without " + item + " · ";
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }
}
