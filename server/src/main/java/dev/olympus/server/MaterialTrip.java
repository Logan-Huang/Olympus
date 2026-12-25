package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Search along one bearing, mine a visible outcrop and follow actual footfalls home with the batch. */
final class MaterialTrip implements Skill {
    static final int RANGE = 4096;
    private enum Step { OUT, APPROACH, CUT, TIMBER, ANIMAL, GROW, EAT, BACK }
    private final Claims claims;
    private final Settlement town;
    private final boolean animal, timber;
    private final boolean anyTimber;
    private boolean localSand;
    private final OutcropSight sight;
    private BlockPos home;
    /** The trip began in a tunnel or a shaft. Nobody carries logs back into that. */
    private boolean buried;
    private final Direction bearing;
    private final float yaw;
    private final Vec3 axis;
    private final String item;
    private final int due, start;
    private final int previousMisses;
    private final List<BlockPos> path = new ArrayList<>();
    private int ticks, stalls, distance, failures, settle, nearby, cuts, eatAfter, settleWait;
    private boolean returning, departed, fertilized;
    private boolean explored;
    private OutcropSight.Find seed;
    private ForageMap.Patch lead;
    private GroveChart.Crown grove;
    private int reports, nextReport;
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
        previousMisses = anyTimber ? claims.timberFailures(p) : 0;
        animal = item.equals("leather") || item.equals("white_wool");
        timber = HouseEnvelope.log(item) && item.endsWith("_log");
        if (!timber && !FieldMaterials.source(item) && !StudioHarvest.supports(item) || animal && town == null)
            throw new IllegalArgumentException("Not a field material");
        this.town = town;
        this.claims = claims;
        this.item = anyTimber ? "timber" : item;
        this.due = Math.clamp(due, 1, 64);
        sight = new OutcropSight(claims, item, from, to, anyTimber);
        home = p.blockPosition().immutable();
        path.add(home);
        buried = anyTimber && CaveAscent.underBank(p);
        bearing = anyTimber ? Direction.from2DDataValue(Math.round(timberDirection / 90f))
                : Direction.from2DDataValue(claims.vision.forage.heading(item, p.getUUID().hashCode() ^ item.hashCode()));
        yaw = anyTimber ? timberDirection : bearing.toYRot();
        axis = Vec3.directionFromRotation(0, yaw);
        start = stock(p);
        detail = "scouting " + bearing.getName() + " for " + this.item;
    }

    Direction heading() { return bearing; }
    // Keep delivery legs and an actual tree approach intact. Budget one longer
    // exploration stop per outbound independent scout, even along a long coast.
    boolean canExplore() {
        return anyTimber && !returning && !explored && step == Step.OUT && child instanceof Walk;
    }
    void explored() { explored = true; }
    String item() { return item; }
    // Use distinct canopy sightings for large orders. A chart is a bearing
    // only. Gather must still see and claim a natural tree of the right wood.
    void assignGrove(EntityPlayerMPFake p) {
        if (timber && !anyTimber && p.getHealth() > 10 && p.getFoodData().getFoodLevel() > 12
                && !MealPolicy.low(p.getFoodData().getFoodLevel(),p.getHealth()))
            grove = claims.supplyGrove(p);
    }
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

    private Outcome run(Step next, Skill action) {
        // Walking burns no sprint exhaustion. Reserve the food budget for slopes and the journey home.
        if (timber && action instanceof Walk walk) walk.conserveFood();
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
        if (StudioHarvest.supports(item)) return StudioHarvest.slot(p, item) >= 0;
        return FieldMaterials.BANK.contains(item) || FieldTools.level(p, "pickaxe") >= 1;
    }

    private Skill herd(EntityPlayerMPFake p) {
        return item.equals("white_wool") ? StudioWool.find(p, claims, town) : Hunt.forRoom(p, claims, town, false);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.level() != p.level().getServer().overworld() || ++ticks > 90000)
            return fail("interrupted while fetching " + item);
        var feet = p.blockPosition();
        boolean steady = p.onGround() && !p.isInLiquid();
        if (buried && steady && !CaveAscent.underBank(p)) {
            // Out in the open for the first time: the trip begins here.
            buried = false;
            home = feet.immutable();
            path.clear();
            path.add(home);
        }
        int food = p.getFoodData().getFoodLevel();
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
            // Gather verifies its own trunk. Do not try to walk into the crown that revealed it.
            if (timber && step == Step.APPROACH && steady && feet.distSqr(target.pos()) <= 10 * 10) {
                stop(p);
                return Outcome.RUNNING;
            }
            // Incidental pickups can finish a scout's load before the current tree work ends.
            if (anyTimber && step == Step.TIMBER && child instanceof Gather g && g.canReceiveWood()
                    && stock(p) - start >= due) {
                stop(p);
                returning = true;
                return Outcome.RUNNING;
            }
            if (step == Step.OUT && steady && ticks % 2 == 0) {
                if (animal && ticks % 20 == 0) {
                    var order = herd(p);
                    if (order != null) {
                        stop(p);
                        return run(Step.ANIMAL, order);
                    }
                }
                if (!animal && lead != null && ticks % 10 == 0) target = sight.recheck(p, lead);
                if (!animal && target == null && grove == null) target = sight.sweep(p, yaw);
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
            stop(p);
            return finish(p, result);
        }
        if (settle-- > 0) return Outcome.RUNNING;
        if (!steady) return ++settleWait > 120 ? fail("no safe footing while fetching " + item) : Outcome.RUNNING;
        settleWait = 0;
        int load = stock(p) - start;
        if ((food <= 14 || needMeal) && Meal.slot(p) >= 0 && ticks >= eatAfter) return run(Step.EAT, new Meal());
        int radius = anyTimber ? TimberRange.RADIUS : RANGE;
        if (load >= due || needMeal || food <= 11 || p.getHealth() <= 10 || p.getInventory().getFreeSlot() < 0
                || failures >= 16 || cuts >= 80 || ticks >= 40000 || home.distSqr(feet) >= radius * radius
                || localSand && (home.distSqr(feet) > 96 * 96 || ticks > 3200)
                || !supplied(p)) returning = true;
        if (returning) return homeward(p, load);
        if (grove != null) {
            int dx = grove.x() - feet.getX(), dz = grove.z() - feet.getZ();
            lastRange = Math.hypot(dx,dz);
            if (stalls >= 3) {
                claims.stalledGrove(p,grove);
                grove = null;
                stalls = 0;
            } else if (lastRange <= 10) {
                grove = null;
                return run(Step.TIMBER, new Gather(claims, Math.clamp(due-load,1,16), null, 32)
                        .ofWood(StudioTimber.species(item)).forCrew());
            } else {
                double scale = Math.min(1,24 / lastRange);
                leg = feet.offset((int)Math.round(dx*scale),0,(int)Math.round(dz*scale));
                detail = "heading to mapped grove for " + item + " · " + (int)lastRange + " blocks";
                return run(Step.OUT,new Walk(leg,3).timberTrip(feet,claims));
            }
        }
        if (animal) {
            var order = herd(p);
            if (order != null) return run(Step.ANIMAL, order);
        } else if (target == null && nearby < sight.passes()) {
            target = sight.near(p, nearby++);
            if (target == null) return Outcome.RUNNING;
        }
        if (target != null) {
            if (timber && feet.distSqr(target.pos()) <= 16 * 16) {
                return run(Step.TIMBER, new Gather(claims, Math.clamp(due - load, 1, 16), null, 24)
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
                var cut = sight.cut(p, target);
                if (cut == null) {
                    reject();
                    return Outcome.RUNNING;
                }
                var drop = target.state().is(Blocks.CLAY) ? Items.CLAY_BALL : target.state().getBlock().asItem();
                detail = "mining " + item + " · " + load + "/" + due;
                return run(Step.CUT, new FieldCut(claims, cut, p, drop));
            }
            if (Math.abs(feet.getY() - target.pos().getY()) > 10 || step == Step.APPROACH) {
                reject();
                return Outcome.RUNNING;
            }
            detail = "approaching visible " + item;
            return run(Step.APPROACH, new Walk(target.pos().atY(feet.getY()), 1.8).surfaceTrip(feet));
        }
        if (load > 0 || stalls >= 6) return homeward(p, load);
        if (!localSand && (lead != null || reports < 4 && ticks >= nextReport)) {
            var guide = followReport(p, feet);
            if (guide != null) return guide;
        }
        distance = forward(feet);
        int drift = switch (stalls) { case 1 -> 12; case 2 -> -12; case 3 -> 20; case 4 -> -20; default -> 0; };
        int span = stalls < 3 ? 28 : 12;
        leg = feet.offset((int) Math.round(axis.x * span - axis.z * drift), 0,
                (int) Math.round(axis.z * span + axis.x * drift));
        if (!p.level().getWorldBorder().isWithinBounds(leg)) return homeward(p, load);
        if (!departed) {
            departed = true;
            if (!anyTimber) claims.vision.forage.departed(item, bearing.get2DDataValue());
        }
        detail = "scouting " + bearing.getName() + " for " + item + " · " + Math.max(0, distance) + " blocks";
        return run(Step.OUT, new Walk(leg, 3).timberTrip(feet, claims));
    }

    /** Walk toward an observed patch in short surface legs. Search again when close, and retire empty leads. */
    private Outcome followReport(EntityPlayerMPFake p, BlockPos feet) {
        var map = claims.vision.forage;
        int now = p.level().getServer().getTickCount();
        if (lead == null) {
            lead = map.lead(item, feet.getX(), feet.getZ(), home.getX(), home.getZ(),
                    anyTimber ? TimberRange.RADIUS : RANGE, now);
            if (lead == null) { nextReport = ticks + 400; return null; }
            reports++;
            stalls = 0;
        }
        lastRange = lead.distance(feet.getX(), feet.getZ());
        var at = new BlockPos(lead.x(), lead.y(), lead.z());
        if (stalls >= 3 || !p.level().getWorldBorder().isWithinBounds(at) || Protection.blocked(p.level(), at)
                || claims.building(at) || claims.inYard(at) || !timber && claims.nearSettlement(at)) {
            map.checked(item, lead, now);
            lead = null;
            stalls = 0;
            return Outcome.RUNNING;
        }
        if (!animal) target = sight.recheck(p, lead);
        if (target != null) return Outcome.RUNNING;
        if (lastRange <= 3.5) {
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
        double scale = Math.min(1, 26 / lastRange);
        leg = feet.offset((int) Math.round((lead.x() - feet.getX()) * scale), 0,
                (int) Math.round((lead.z() - feet.getZ()) * scale));
        detail = "checking reported " + lead.item() + " for " + item + " · " + (int) lastRange + " blocks";
        return run(Step.OUT, new Walk(leg, 3).timberTrip(feet, claims));
    }

    private Outcome finish(EntityPlayerMPFake p, Outcome result) {
        switch (step) {
            case OUT -> {
                double moved = grove != null ? lastRange - Math.hypot(grove.x()-p.getX(),grove.z()-p.getZ())
                        : lead == null ? forward(p.blockPosition()) - distance
                        : lastRange - lead.distance(p.getBlockX(), p.getBlockZ());
                stalls = moved < 3 ? stalls + 1 : 0;
            }
            case APPROACH -> { if (result == Outcome.FAILED) reject(); }
            case EAT -> eatAfter = ticks + 100;
            case BACK -> {
                if (result == Outcome.FAILED && ++stalls > 4) return fail("return route blocked while carrying " + item);
                if (result == Outcome.SUCCESS) stalls = 0;
            }
            case CUT -> {
                if (result == Outcome.FAILED) reject();
                else {
                    cuts++;
                    nearby = 0;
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
                if (stock(p) > start) returning = true;
                else reject();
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

    private Outcome homeward(EntityPlayerMPFake p, int load) {
        if (!returning || step != Step.BACK && step != Step.EAT) stalls = 0;
        returning = true;
        var feet = p.blockPosition();
        while (path.size() > 1 && path.getLast().distSqr(feet) <= 16) path.removeLast();
        if (home.distSqr(feet) <= 9) {
            if (load <= 0) {
                if (anyTimber) claims.missedTimber(p, previousMisses);
                return fail("returned without " + item + " from " + bearing.getName());
            }
            detail = "returned with " + load + " toward " + item;
            return Outcome.SUCCESS;
        }
        if (stalls == 2 && path.size() > 1) path.removeLast();
        detail = "bringing " + item + " back · " + (int) Math.sqrt(home.distSqr(feet)) + " blocks to go";
        return run(Step.BACK, new Walk(path.getLast(), 2.5).timberReturn(feet, claims));
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }
}
