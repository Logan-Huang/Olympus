package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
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
    /** On the way home everything that is this close to an earlier footfall is left out. */
    private static final int SHORTCUT = 30;
    /** From this far a site gets its people home itself. */
    private static final int CALL = 96;
    /** The longest stop for something beside the way. */
    private static final int STOP = 400;
    private int vain;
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
    private final float yaw;
    private final Vec3 axis;
    private final String item;
    private final int due, start;
    private final int previousMisses;
    /** How far from home this trip looks without a report to follow. */
    private int reach;
    /** For what only dresses the house. Nobody goes far for that, not even to a place that somebody has seen. */
    private boolean dressing;
    private final List<BlockPos> path = new ArrayList<>();
    private int ticks, stalls, distance, failures, settle, nearby, cuts, eatAfter, settleWait, looks;
    /** Ticks for one look all round, and how far from here more of a found material may lie. */
    private static final int ROUND = 16, MORE = 24;
    /** Trees within so many blocks of a place that nobody could get to are no better. */
    private static final int WOOD = 24;
    /** Groves felled for one load, and what was in the pack before the last of them. */
    private int groves, before, spills;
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

    static MaterialTrip sand(Claims claims, EntityPlayerMPFake p, String grain, int count, BlockPos origin) {
        var trip = new MaterialTrip(claims, p, grain, count, origin, origin.offset(6, 0, 6));
        trip.localSand = true;
        trip.sight.bank(origin.getY());
        return trip;
    }

    private MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to,
                         Settlement town, Float timberDirection) {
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
        bearing = anyTimber ? Direction.from2DDataValue(Math.round(timberDirection / 90f))
                : Direction.from2DDataValue(claims.vision.forage.heading(item, p.getUUID().hashCode() ^ item.hashCode()));
        yaw = anyTimber ? timberDirection : bearing.toYRot();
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
    }
    /** It looked for the material somewhere else than where it started, and nobody called it back. */
    boolean searched() { return (outside || spent) && !recalled; }
    String item() { return item; }
    // Use distinct canopy sightings for large orders. A chart is a bearing
    // only. Gather must still see and claim a natural tree of the right wood.
    void assignGrove(EntityPlayerMPFake p) {
        if (timber && !anyTimber && p.getHealth() > 10 && p.getFoodData().getFoodLevel() > 12
                && !MealPolicy.low(p.getFoodData().getFoodLevel(),p.getHealth()))
            grove = claims.supplyGrove(p);
    }

    /** Between two trees or on the way, with nothing begun. {@link #stop} there and a later tick go on from the same place. */
    boolean between(EntityPlayerMPFake p) {
        return p.onGround() && !p.isInLiquid() && (child == null || child instanceof Walk || child instanceof Gather trees && trees.canReceiveWood());
    }

    /** One tree is down and the next one not begun. That lasts a single tick when the next one is known. */
    boolean treeDown() { return child instanceof Gather trees && trees.canReceiveWood(); }

    /** On the way home with what it has. */
    boolean homebound() { return returning; }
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

    /** Gravel is flint one time in ten. That is picked up as well. */
    private static java.util.Set<net.minecraft.world.item.Item> drops(net.minecraft.world.item.Item drop) {
        return drop == Items.GRAVEL ? java.util.Set.of(drop, Items.FLINT) : java.util.Set.of(drop);
    }

    private Outcome run(Step next, Skill action) {
        // Walking burns no sprint exhaustion. Without a meal in the pack the food budget is for slopes and the journey home.
        // With one a hundred blocks at a run cost half a loaf and save five seconds.
        if (timber && !fed && action instanceof Walk walk) walk.conserveFood();
        // Work at a place that somebody has seen: whatever lies round it, the next leg starts from there.
        if (next != Step.OUT && next != Step.APPROACH && next != Step.EAT) slope = new Downhill();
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
        if (there < 0 && (step == Step.CUT || step == Step.TIMBER || step == Step.ANIMAL)) there = ticks;
        boolean steady = p.onGround() && !p.isInLiquid();
        if (buried && steady && !CaveAscent.underBank(p)) {
            // Out in the open for the first time: the trip begins here.
            buried = false;
            home = feet.immutable();
            path.clear();
            path.add(home);
        }
        if (crew && !aside && !localSand && ticks % 20 == 0 && step != Step.ASIDE && !returning && stock(p) <= start && !heading(p, feet)
                && (lead == null || dressing) && (vain += 20) > patience()) spent = true;
        int food = p.getFoodData().getFoodLevel();
        fed = food > 12 && Meal.slot(p) >= 0;
        boolean needMeal = timber && MealPolicy.low(food, p.getHealth());
        if (steady && !returning && path.size() < 512 && path.getLast().distSqr(feet) >= 16 * 16)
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
            if ((recalled || spent) && !returning && steady && (child instanceof Walk || child instanceof Gather g && g.canReceiveWood())) {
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
                if (!animal && target == null && grove == null) target = worth(p, feet, sight.sweep(p, yaw));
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
        if (recalled || spent || aside && ticks > STOP || load >= due || needMeal || food <= 11 || p.getHealth() <= 10 || p.getInventory().getFreeSlot() < 0
                || failures >= 16 || cuts >= (wild == null ? 80 : wild.chance() ? 200 : Math.max(80, wild.load())) || ticks >= 40000 || home.distSqr(feet) >= radius * radius
                || localSand && (home.distSqr(feet) > 96 * 96 || ticks > 3200)
                || !supplied(p)) returning = true;
        if (returning) return homeward(p, load);
        if (grove != null) {
            lastRange = range(feet, grove.x(), grove.z());
            if (stalls >= 3) {
                claims.stalledGrove(p,grove);
                grove = null;
                stalls = 0;
            } else if (lastRange <= 10) {
                grove = null;
                return run(Step.TIMBER, new Gather(claims, Math.clamp(due-load,1,16), null, 32)
                        .ofWood(StudioTimber.species(item)).forCrew());
            } else {
                leg = stretch(feet, grove.x(), grove.z(), 24);
                detail = "heading to mapped grove for " + item + " · " + (int)lastRange + " blocks";
                return run(Step.OUT,new Walk(leg,3).timberTrip(feet,claims).overland(slope, ring));
            }
        }
        if (animal) {
            var order = herd(p);
            if (order != null) return run(Step.ANIMAL, order);
        } else if (target == null && nearby < sight.passes()) {
            target = worth(p, feet, sight.near(p, nearby++));
            if (target == null) return Outcome.RUNNING;
        }
        if (target != null) {
            if (timber && feet.distSqr(target.pos()) <= 16 * 16) {
                // For a site the whole load is felled in one go. The way there and back costs as much as two trees.
                before = load;
                reached(target.pos().getX(), target.pos().getZ());
                sight.elsewhere(feet.immutable());
                return run(Step.TIMBER, new Gather(claims, Math.clamp(due - load, 1, crew ? 64 : 16), null, 24)
                        .ofWood(anyTimber ? null : StudioTimber.species(item)).forCrew());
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
                if (wild == null && FieldMaterials.source(item)) return run(Step.CUT, new Seam(claims, cut, Math.ceilDiv(due - load, drop == Items.CLAY_BALL ? 4 : 1), drops(drop),
                        (body, at) -> sight.beside(body, at)));
                var harvest = new FieldCut(claims, cut, p, drop);
                if (wild != null && wild.shape() == WildSource.Shape.STALK && !item.equals("sugar_cane")) harvest.pieces();
                // Gravel is flint one time in ten.
                if (wild != null && wild.chance() || item.equals("gravel")) harvest.chance();
                return run(Step.CUT, harvest);
            }
            if (Math.abs(feet.getY() - target.pos().getY()) > 10 || step == Step.APPROACH) {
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
        // Steps to and fro on a roof are no way out. Somebody else has to go.
        if (load > 0 || aside || stalls >= 6 || crew && !outside && path.size() == 1 && ticks > SHUT) return homeward(p, load);
        if (!outside && path.size() > 1) {
            outside = true;
            reports = nextReport = 0;
        }
        if (!localSand && (lead != null || reports < 4 && ticks >= nextReport)) {
            var guide = followReport(p, feet);
            if (guide != null) return guide;
        }
        distance = forward(feet);
        int drift = switch (stalls) { case 1 -> 12; case 2 -> -12; case 3 -> 20; case 4 -> -20; default -> 0; };
        int span = stalls < 3 ? 28 : 12;
        leg = feet.offset((int) Math.round(axis.x * span - axis.z * drift), 0,
                (int) Math.round(axis.z * span + axis.x * drift));
        leg = stretch(feet, leg.getX(), leg.getZ(), span + 8);
        if (!p.level().getWorldBorder().isWithinBounds(leg)) return homeward(p, load);
        if (!departed) {
            departed = true;
            if (!anyTimber) claims.vision.forage.departed(item, bearing.get2DDataValue());
        }
        detail = "scouting " + bearing.getName() + " for " + item + " · " + Math.max(0, distance) + " blocks";
        return run(Step.OUT, new Walk(leg, 3).timberTrip(feet, claims).overland(slope, ring));
    }

    /** Walk toward an observed patch in short surface legs. Search again when close, and retire empty leads. */
    private Outcome followReport(EntityPlayerMPFake p, BlockPos feet) {
        var map = claims.vision.forage;
        int now = p.level().getServer().getTickCount();
        if (lead == null) {
            lead = map.lead(item, feet.getX(), feet.getZ(), home.getX(), home.getZ(),
                    Math.max(reach, known()), now, patch -> sight.left(patch.x(), patch.z()) || closed(p, patch.x(), patch.z(), now));
            if (lead == null) { nextReport = ticks + 400; return null; }
            reports++;
            stalls = 0;
        }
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
            nearby = 0;
            return Outcome.RUNNING;
        }
        leg = stretch(feet, lead.x(), lead.z(), 26);
        detail = "checking reported " + lead.item() + " for " + item + " · " + (int) lastRange + " blocks";
        return run(Step.OUT, new Walk(leg, 3).timberTrip(feet, claims).overland(slope, ring));
    }

    private Outcome finish(EntityPlayerMPFake p, Outcome result) {
        switch (step) {
            case OUT -> {
                double moved = grove != null ? lastRange - range(p.blockPosition(), grove.x(), grove.z())
                        : lead == null ? forward(p.blockPosition()) - distance
                        : lastRange - range(p.blockPosition(), lead.x(), lead.z());
                stalls = moved < 3 ? stalls + 1 : 0;
            }
            case APPROACH -> { if (result == Outcome.FAILED) reject(); }
            case EAT -> eatAfter = ticks + 100;
            case ASIDE -> {
                Olympus.LOG.info("event=wayside agent={} item={} got={} due={} on the way for {}", p.getScoreboardName(), along.item(), taken, along.count(), item);
                wayside.left(along, taken);
                settle = 3;
            }
            case BACK -> {
                boolean empty = stock(p) <= start;
                int away = (int) Math.sqrt(home.distSqr(p.blockPosition()));
                // With empty hands nobody has to come home by their own steps. The site calls them from where they stand.
                if (result == Outcome.FAILED && (++stalls > 4 || empty && crew && !anyTimber && away <= CALL))
                    return fail(stranded(empty, item, bearing.getName(), away));
                if (result == Outcome.SUCCESS) stalls = 0;
            }
            case CUT -> {
                if (result == Outcome.FAILED) reject();
                else {
                    cuts++;
                    nearby = looks = 0;
                    target = null;
                    settle = 3;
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

    /** It has some, or is still on its way to a place that somebody has seen. */
    boolean finds(EntityPlayerMPFake p) { return stock(p) > start || there < 0 && way >= 0 && counts(p); }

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
        claims.vision.unreached.add(ForageMap.square(x, z), p.level().getServer().getTickCount(), p.getUUID());
    }

    /** Somebody has got there after all, so the others may go there again as well. */
    private void reached(int x, int z) {
        if (crew) claims.vision.unreached.cut(new BlockPos(x, 0, z), WOOD);
    }

    /** The wood was given up, or this tree. */
    private boolean closed(EntityPlayerMPFake p, int x, int z, int now) {
        var at = new BlockPos(x, 0, z);
        return crew && (claims.vision.unreached.closed(at, now, p.getUUID(), WOOD) || claims.vision.givenUp.closed(at, now, p.getUUID()));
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
        returning = true;
        var feet = p.blockPosition();
        // Cut the corners of the way out as long as nothing stands in between.
        int next = path.size() - 1;
        for (int i = 0; stalls == 0 && i < next; i++) if (path.get(i).distSqr(feet) <= SHORTCUT * SHORTCUT) next = i;
        while (path.size() > 1 && (path.size() - 1 > next || path.getLast().distSqr(feet) <= 16)) path.removeLast();
        if (back || home.distSqr(feet) <= 9) {
            if (crew) Olympus.LOG.info("event=trip_times agent={} item={} load={} ticks={} {}", p.getScoreboardName(), item, load, ticks, times);
            if (load <= 0) {
                if (recalled) {
                    detail = "called back from the search for " + item;
                    return Outcome.SUCCESS;
                }
                if (anyTimber) claims.missedTimber(p, previousMisses);
                return fail("returned without " + item + " from " + bearing.getName() + (spent ? ", nothing in " + vain + " ticks" : ""));
            }
            if (!anyTimber) claims.vision.forage.found(item);
            detail = "returned with " + load + " toward " + item;
            return Outcome.SUCCESS;
        }
        if (stalls == 2 && path.size() > 1) path.removeLast();
        detail = homebound(load, item) + (int) Math.sqrt(home.distSqr(feet)) + " blocks to go";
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
