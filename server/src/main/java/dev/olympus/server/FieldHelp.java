package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;

/** A recorded crew field can still produce bread while its planter is away. */
final class FieldHelp extends JobSteps {
    static final int BENCH_RANGE_SQR = 3 * 3;
    private final Tasks tasks;
    private final RiversideGarden.Site field;
    private boolean approached, walked;
    private BlockPos approach;
    private boolean triedNear, triedFar;
    private final boolean bake;
    private final boolean recovery;
    private final KitchenGarden planter;
    private boolean baking, leftAisle;
    private BlockPos borrowedTable;
    private BenchWood wood;
    private boolean milled;
    private boolean missedDrop;
    private boolean stock, meal;
    private int batches, dressed, harvested, repaired;

    FieldHelp(Tasks tasks, RiversideGarden.Site field, boolean bake) {
        this(tasks, field, bake, null);
    }

    /** Finish the planter's trip with the crop check before the next village assignment. */
    FieldHelp(Tasks tasks, RiversideGarden.Site field, boolean bake, KitchenGarden planter) {
        this(tasks, field, bake, planter, false);
    }

    static FieldHelp meal(Tasks tasks, RiversideGarden.Site field, boolean emergency) {
        var job = new FieldHelp(tasks, field, true, null, emergency);
        job.meal = true;
        return job;
    }

    /** Bind the job to one visible table beside this aisle. Take both claims on the first step. */
    static FieldHelp borrow(Tasks tasks, EntityPlayerMPFake p, RiversideGarden.Site field) {
        var job = new FieldHelp(tasks, field, true);
        if (!job.alone(p)) return null;
        var claims = tasks.claims();
        job.borrowedTable = Workshop.withinReach(p, Blocks.CRAFTING_TABLE,
                at -> at.distSqr(field.center()) <= BENCH_RANGE_SQR && !claims.inYard(at) && !claims.building(at)
                        && claims.availableStation(p, at));
        return job.borrowedTable == null ? null : job;
    }

    private FieldHelp(Tasks tasks, RiversideGarden.Site field, boolean bake, KitchenGarden planter, boolean recovery) {
        this.tasks = tasks;
        this.recovery = recovery;
        this.field = field;
        this.bake = bake;
        this.planter = planter;
    }

    @Override String name() { return baking ? "baking a loaf for the village" : "helping grow wheat for the village"; }
    @Override public String skillName() { return "garden"; }

    boolean baking() { return baking; }
    Vec3 aisleFeet() { return Vec3.atBottomCenterOf(field.center()); }

    /** A construction shift can carry a spare. Never hold up relief for another crop. */
    void stockUp() { stock = true; }

    /** Quote the actual inventory-grid transfer. Bark, stripped wood and a two-board
     * bamboo block are not a spare four-board log. Keep the table on this species. */
    record BenchWood(Agent helper, String log, String boards) {
        static BenchWood quote(Agent helper, List<CraftPlan.Stack> pack) {
            var plans = CraftPlan.prepare("planks", 1, 2, pack);
            if (plans.isEmpty()) return null;
            var cut = plans.get().getFirst();
            String source = pack.get(cut.transfers().getFirst().inventorySlot()).id();
            return cut.amount() == 4 && HouseEnvelope.log(source) ? new BenchWood(helper, source, cut.output()) : null;
        }

        FrameKit.Batch mill() { return new FrameKit.Batch("planks", boards, 1, Map.of()); }
        FrameKit.Batch table() { return new FrameKit.Batch("crafting_table", "crafting_table", 1, Map.of(), boards); }

        boolean spare(List<CraftPlan.Stack> pack, CrewBalance.Site site) {
            if (RecoveryPack.reserved(CraftPlan.logFamily(log), site.due()) || WorkerBread.reserved(site.due())) return false;
            var reserve = AgentManager.kitchenReserve(List.of(site));
            return !reserve.contains(log) && !reserve.contains(boards) && pack.stream().noneMatch(s -> reserve.contains(s.id()));
        }

        boolean available(Claims claims, EntityPlayerMPFake p, List<CraftPlan.Stack> pack) {
            if (!helper.id().equals(p.getUUID()) || claims.sites().isEmpty() || !Protection.permits(p, p.blockPosition())) return false;
            for (var site : claims.sites()) {
                if (!(site instanceof SchematicBuild build) || !build.active() || build.working(helper)
                        || build.volunteers(helper) || build.vacancies.containsKey(helper) || !spare(pack, build.need())) return false;
            }
            return true;
        }
    }

    boolean carryLog(Agent helper, EntityPlayerMPFake p) {
        var pack = MenuActions.inventory(p);
        wood = BenchWood.quote(helper, pack);
        return wood != null && !tasks.busy(helper) && wood.available(tasks.claims(), p, pack);
    }

    // Recheck the order and the real pack after the walk and between the two paid crafts.
    private Skill prepareTable(EntityPlayerMPFake p) {
        var claims = tasks.claims();
        var pack = MenuActions.inventory(p);
        int loaves = MealRequests.loaves(p.getInventory().getNonEquipmentItems(), 2);
        if (harvested == 0 || loaves == 0
                || p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 14
                || Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= 11000L
                || pack.stream().filter(CraftPlan.Stack.EMPTY::equals).count() < (milled ? 1 : 2)
                || Workshop.waiting(claims, p, false) || !claims.acquire(p, field.center(), this)
                || !wood.available(claims, p, pack)) return fail("field workbench no longer available");
        if (!milled) {
            var nearby = Workshop.visible(p, Blocks.CRAFTING_TABLE);
            if (nearby != null) {
                if (claims.inYard(nearby) || claims.building(nearby) || !claims.acquire(p, nearby, this))
                    return fail("field workbench unavailable");
                baking = true;
                return new Workbench(claims, new Craft("bread", loaves), nearby, this);
            }
            if (!wood.equals(BenchWood.quote(wood.helper(), pack))) return fail("field timber changed");
            milled = true;
            return tasks.craft(wood.mill());
        }
        var table = wood.table();
        wood = null;
        return tasks.craft(table);
    }

    static boolean secondLoaf(int wheat, int ripe, int harvested) {
        return harvested > 0 && harvested < GardenLayout.HOE && wheat >= 3 && wheat < 6 && wheat + ripe >= 6;
    }

    private Walk aisleLook;

    static boolean lookAgain(int wheat, int harvested, boolean tried, double distanceSqr) {
        return !tried && wheat >= 3 && wheat < 6 && harvested > 0 && harvested < GardenLayout.HOE
                && distanceSqr > .25 * .25 && distanceSqr <= 3 * 3;
    }

    // Try one edge of the same tile. Aim away from an off-center obstruction.
    // If it is centered on the aisle, the nearer edge gives the better angle.
    static boolean seesAisle(RiversideGarden.Site field, Vec3 from, java.util.function.Function<Vec3, BlockHitResult> ray) {
        var path = field.center().below();
        var middle = Vec3.atBottomCenterOf(field.center()).add(0, -.08, 0);
        var first = ray.apply(middle);
        if (first == null) return false;
        if (Sight.hits(first, path)) return true;
        var axis = field.river().getUnitVec3();
        double offset = Vec3.atCenterOf(first.getBlockPos()).subtract(middle).dot(axis);
        double side = Math.signum(offset == 0 ? from.subtract(middle).dot(axis) : -offset);
        if (side == 0) return false;
        var hit = ray.apply(middle.add(axis.scale(side * .375)));
        return Sight.hits(hit, path) && hit.getDirection() == Direction.UP;
    }

    private boolean alone(EntityPlayerMPFake p) {
        return p.level().getEntities(p, new net.minecraft.world.phys.AABB(field.center()).inflate(3),
                other -> other instanceof net.minecraft.server.level.ServerPlayer && !other.isSpectator()
                        && !other.isInvisibleTo(p) && p.hasLineOfSight(other)).isEmpty();
    }

    record Crops(int ripe, BlockPos mature, BlockPos young) {}

    /** Use the same first-hit sightings to choose a field and to confirm work at the aisle. */
    static Crops visible(EntityPlayerMPFake p, RiversideGarden.Site field, Claims claims) {
        int ripe = 0;
        BlockPos mature = null, young = null;
        for (var at : field.plots()) {
            if (!Protection.permits(p, at) || !Protection.permits(p, at.below()) || claims.inYard(at)
                    || claims.building(at) || claims.building(at.below()) || Farm.cropAim(p, at) == null) continue;
            var crop = p.level().getBlockState(at);
            if (!crop.is(Blocks.WHEAT)) continue;
            if (((CropBlock) Blocks.WHEAT).isMaxAge(crop)) {
                ripe++;
                mature = at;
            } else if (young == null) young = at;
        }
        return new Crops(ripe, mature, young);
    }

    // Every additional cut must be justified by ripe plants visible now.
    // Leave the first loaf available even if the other row is still growing.
    private Skill extra(EntityPlayerMPFake p, int wheat) {
        if (harvested == 0 || wheat >= 6 || missedDrop || leftAisle || p.getHealth() < 10
                || p.getFoodData().getFoodLevel() < 7) return null;
        // Keep room for the first loaf and a bench. Do not gamble on another seed drop.
        int seeds = RiversideGarden.seeds(p);
        int slots = VillageWork.harvestSlots(false, Progression.count(p, Items.CRAFTING_TABLE), seeds, wheat);
        if (seeds == 0 || p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).limit(slots).count() < slots
                || !alone(p)) return null;
        var claims = tasks.claims();
        if (field.established(p, claims)) {
            var crops = visible(p, field, claims);
            if (secondLoaf(wheat, crops.ripe(), harvested)) return Farm.ownWheat(claims, crops.mature(), field);
        }
        // Looking from the last pickup, one ripe stalk can hide another. Step back to the
        // witnessed path once per paid cut, then repeat the full sight and stock checks.
        var center = field.center();
        var feet = Vec3.atBottomCenterOf(center);
        if (meal || recovery || !lookAgain(wheat, harvested, aisleLook != null, p.position().distanceToSqr(feet))
                || !seesAisle(field, p.position(), aim -> Sight.ray(p, aim))
                || !p.level().getBlockState(center.below()).is(Blocks.DIRT_PATH)
                || !claims.acquire(p, center, this)) return null;
        aisleLook = new Walk(center, .24);
        return aisleLook;
    }

    /** Leave the rows on a short, witnessed leg before routing across town.
     * Neither planted farmland nor the water at the river end is a tread. */
    Walk leave(EntityPlayerMPFake p, BlockPos destination) {
        if (harvested == 0 || !field.established(p, tasks.claims())) return null;
        int span = field.rainFed() ? 2 : 3;
        BlockPos best = null;
        var terrain = new NavigationTerrain(p);
        for (int sign : new int[]{-1, 1}) {
            if (sign == 1 && !field.rainFed()) continue;
            var end = field.center().relative(field.river(), sign * span);
            var floor = terrain.at(new NavigationRoute.Cell(end.getX(), end.getZ()));
            // Like the harvest stance, the dry end of a hillside aisle
            // can be one normal step down from the path.
            if (field.rainFed() && floor.level(end.getY() - 1)) end = end.below();
            if (tasks.claims().inYard(end) || tasks.claims().building(end)
                    || !Protection.canWalk(p, end)
                    || !floor.level(end.getY())) continue;
            if (best == null || end.distSqr(destination) < best.distSqr(destination)) best = end;
        }
        return best == null ? null : recovery ? Walk.toSafety(p, best, .24) : new Walk(best, .24);
    }

    // The shortest line to the aisle can end beside wheat on an unwalkable
    // row. Change the bearing to one end, then aim down the aisle. The
    // river end of an irrigated field is water, never a second approach.
    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
        // An optional look must never send a cook carrying a loaf's worth around the banks.
        if (failed == aisleLook) return p.onGround() && Farm.ready(p);
        if (!failed.obstructed() || !p.onGround() || !Farm.ready(p, recovery) || baking
                || field.center().distSqr(p.blockPosition()) > 10 * 10) return false;
        int span = field.rainFed() ? 2 : 3;
        var near = field.center().relative(field.river(), -span);
        var far = field.center().relative(field.river(), span);
        if (!triedNear && (triedFar || !field.rainFed() || near.distSqr(p.blockPosition()) <= far.distSqr(p.blockPosition()))) {
            approach = near;
            triedNear = true;
        } else if (field.rainFed() && !triedFar) {
            approach = far;
            triedFar = true;
        } else return false;
        walked = false;
        return true;
    }

    // A drop may roll out of sight down the bank. The old crop must
    // already be replanted. Stay on the aisle and allow one replacement
    // from the remaining ripe surplus, counting only real inventory.
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (!(failed instanceof Farm crop) || !crop.replantedWheat() || missedDrop
                || !bake || !Farm.ready(p, recovery) || !p.onGround() || !field.established(p, tasks.claims())) return false;
        missedDrop = true;
        walked = false;
        return true;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (baking) return null;
        var center = field.center();
        if (!Farm.ready(p, recovery) || !p.onGround() || p.level() != p.level().getServer().overworld()
                || !field.accessible(p, tasks.claims())) return fail("garden unavailable");
        if (borrowedTable != null) {
            var claims = tasks.claims();
            if (claims.inYard(borrowedTable) || claims.building(borrowedTable)
                    || !Protection.permits(p, borrowedTable) || !p.isWithinBlockInteractionRange(borrowedTable, 0)
                    || !Sight.sees(p, borrowedTable) || !p.level().getBlockState(borrowedTable).is(Blocks.CRAFTING_TABLE)
                    || !claims.acquire(p, borrowedTable, this)) return fail("field workbench unavailable");
        }
        int wheat = Progression.count(p, Items.WHEAT);
        int needed = 3 - wheat;
        if (bake && needed <= 0) {
            if (stock) {
                var more = extra(p, wheat);
                if (more != null) return more;
            }
            if (borrowedTable != null) {
                var bag = p.getInventory();
                int loaves = MealRequests.loaves(bag.getNonEquipmentItems(), stock ? 2 : 1);
                if (loaves == 0 || bag.getFreeSlot() < 0) return fail("cannot bake at field workbench");
                baking = true;
                return new Workbench(tasks.claims(), new Craft("bread", loaves), borrowedTable, this);
            }
            // Wheat on both sides of a narrow aisle can leave no safe
            // place for a bench. Try a visible dry end before unpacking.
            if (!leftAisle && harvested > 0 && field.rainFed()) {
                leftAisle = true;
                var exit = leave(p, p.blockPosition());
                if (exit != null) return exit;
                // Wheat obscures the end bank from the middle of a sunken
                // path. Take one step along its witnessed aisle for a view.
                if (recovery) return Walk.toSafety(p, center.relative(field.river()), .2);
            }
            if (wood != null && Progression.count(p, Items.CRAFTING_TABLE) == 0) return prepareTable(p);
            baking = true;
            var loaf = recovery ? Workshop.rescueBread(tasks, p) : MealRequests.bake(tasks, p, stock ? 2 : 1);
            return loaf != null ? loaf : fail("need a workbench to bake bread");
        }
        // Claim the aisle on the first actual step. Another helper can take
        // a different job while we approach. Cancellation releases this claim.
        if (!tasks.claims().acquire(p, center, this)) return fail("garden already attended");
        boolean owner = planter != null;
        double distance = p.position().distanceToSqr(Vec3.atBottomCenterOf(center));
        if (approach != null) {
            var end = approach;
            approach = null;
            return recovery ? Walk.toSafety(p, end, 1.05) : new Walk(end, 1.05).surfaceTrip(p.blockPosition());
        }
        // A precise aisle stop is a local walk. Travel across the hillside
        // first, then center up to see both rows and the two ends of the path.
        if (distance > 2.25 && !approached) {
            approached = true;
            double radius = distance > 25 ? 3.5 : 1.25;
            return recovery ? Walk.toSafety(p, center, radius) : new Walk(center, radius).surveyTrip(p.blockPosition());
        }
        if (distance > .64) {
            if (walked) return fail("too far from the aisle");
            walked = true;
            return recovery ? Walk.toSafety(p, center, .24) : new Walk(center, .24);
        }
        if (!field.established(p,tasks.claims())) return fail("cannot confirm the garden path");
        if (borrowedTable == null && !recovery && repaired < GardenLayout.HOE) {
            var repair = field.repair(p, tasks.claims());
            if (repair != null) return repair;
        }
        var crops = visible(p, field, tasks.claims());
        // Helpers take a whole loaf's worth. The planter keeps partial
        // harvests for the next visit. Never crowd an occupied row.
        // Once the volunteer saw enough for bread and started, a nearby
        // wheat stalk can hide another after a pickup. Take one visible
        // ripe plant at a time and check the view again from the aisle.
        if (bake && crops.ripe() >= (owner || harvested > 0 ? 1 : needed) && harvested < 3 && alone(p)) {
            return Farm.ownWheat(tasks.claims(), crops.mature(), field, recovery);
        }
        if (borrowedTable != null) return fail("no ripe loaf available");
        if (!recovery && crops.ripe() < 3 && crops.young() != null && dressed < (bake ? 9 : 6)) {
            if (Farm.slot(p,Items.BONE_MEAL) >= 0) return new TendWheat(tasks.claims(), crops.young());
            if (batches < 5 && Farm.slot(p,Items.BONE) >= 0 && p.getInventory().getFreeSlot() >= 0) {
                batches++;
                return tasks.craft("bone_meal",1);
            }
        }
        // Inspecting young plants is a useful garden shift but never fills a meal request.
        return meal ? fail("no ripe loaf available") : null;
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Cultivate) {
            repaired++;
            Olympus.LOG.info("event=field_reseed agent={} center={} restored={}", p.getScoreboardName(),
                    field.center().toShortString(), repaired);
        }
        if (child instanceof Farm) {
            harvested++;
            aisleLook = null;
            walked = false;
        } else if (baking) {
            if (planter != null) planter.loaf();
            Olympus.LOG.info("event=field_bread agent={} harvested={} carried={}",p.getScoreboardName(),
                    harvested,p.getInventory().countItem(Items.BREAD));
        }
        if (child instanceof TendWheat) {
            dressed++;
            Olympus.LOG.info("event=field_help agent={} center={} rounds={}",p.getScoreboardName(),
                    field.center().toShortString(),dressed);
        }
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        tasks.claims().release(this);
        if (planter != null) planter.returned(p.level().getServer().getTickCount(), done(), harvested + dressed + repaired > 0);
    }
}
