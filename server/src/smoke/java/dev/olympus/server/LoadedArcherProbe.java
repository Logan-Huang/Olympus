package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A hypothetical bend and worn sword, not a reconstruction of the lost pack.
 * Stage one bow skeleton at the loaded crossing. Never steer, re-equip, hurt or resume either actor.
 * -PlabCase=close retains the original short channel for a separate close-fight measurement.
 * -PlabCase=site meets the loaded scout beside the graded yard's west fence.
 * -PlabCase=farSite keeps the open approach and requires a distant trail rejoin. */
public final class LoadedArcherProbe implements SiteLab {
    private static final boolean CLOSE = "close".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean FAR_SITE = "farSite".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean SITE = FAR_SITE || "site".equals(System.getProperty("olympus.test.labCase"));
    private static final String SCENE = FAR_SITE ? "farSite" : SITE ? "site" : CLOSE ? "close" : "bend";
    private static final BlockPos HOME = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final BlockPos BEND = HOME.south(26);
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private final Handoff handoff = SITE ? new Handoff() : null;
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private Combat fighter;
    private Skeleton mob;
    private int ticks, staged, cost, turn, contact, pause, reserve, bare, lost, again, retarget, resumed;
    private int swordHits, closeHits, otherHits, shots, wounds, changes, run, longest, chased;
    private int down, afterFight, closeSteps;
    private float low = 20;
    private Vec3 crossing, from, previous, shooter;
    private double advance, most, displacement, closing;
    private double combatMove, closeAdvance, outOfReach, following;
    private String last = "";

    @Override public int limit() { return 4_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14_000);
            command.accept("spawn Atlas");
            return false;
        }
        if (trip == null) {
            check(ticks < 500, "Scout or field never ready, staged=" + staged);
            if (staged == 0) {
                p = SiteStage.player(server, scout);
                if (p == null || !p.onGround()) return false;
                command.accept("mode Atlas manual");
                command.accept("combat Atlas true");
                tasks = StockProbe.tasks();
                if (SITE) {
                    level.getChunkAt(HOME);
                    level.setBlock(HOME, Blocks.STONE_BRICKS.defaultBlockState(), 2);
                }
                SiteStage.put(p, SITE ? HOME.above() : HOME);
                staged = ticks;
                return false;
            }
            if (ticks - staged < 20 || !p.onGround() || !level.isPositionEntityTicking(HOME.south(55))) return false;
            if (SITE && !handoff.floorReady()) return false;
            setup();
            int bearings = 15 ^ (1 << Direction.SOUTH.get2DDataValue());
            trip = SITE ? handoff.expedition(bearings)
                    : MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 7, HOME, HOME.offset(1, 1, 1), bearings);
            tasks.start(scout, p, job, trip, result -> end = result);
            Olympus.LOG.info("LOADED_START case={} job={} at={} cost={} left={} trip={}",
                    SCENE, job, p.position(), cost, left(), trip.detail());
            return false;
        }
        low = Math.min(low, p.getHealth());
        if (!p.isAlive() || low <= 0) return finish("Scout died");
        if (end == null && (!tasks.current(scout, job) || tasks.job(scout) != trip)) return finish("Trip replaced");
        if (turn == 0 && trip.homebound()) {
            turn = ticks;
            Olympus.LOG.info("LOADED_TURN tick={} at={} cut={} picked={} logs={} left={}", ticks, p.position(), cut(), picked(), logs(), left());
        }
        if (turn > 0 && !paid()) return finish("Short turn or changed freight");
        if (mob == null) {
            if (left() != cost + 1 || !Armory.armed(p)) return finish("Sword changed before contact");
            if (turn > 0 && end == null) {
                var mid = Vec3.atBottomCenterOf(BEND);
                if (crossing == null || p.position().distanceToSqr(mid) < crossing.distanceToSqr(mid)) crossing = p.position();
                // A site trip can skirt the rails on either side. Keep the same
                // crossing, but accept a level return anywhere along the frontage.
                boolean lane = SITE ? Math.abs(p.getZ() - mid.z) <= .75 && handoff.onFrontage()
                        // Whoever runs home hops, and comes down once in four blocks of the lane.
                        : Math.abs(p.getZ() - mid.z) <= 2.2 && Math.abs(p.getX() - mid.x) < .7;
                if (lane && p.onGround()) stageArcher();
            }
        } else {
            observe();
            if (left() != (reserve == 0 ? cost + 1 : cost) || swordHits > 1) return finish("Unmatched sword wear or loss");
        }
        if (end != null || ticks >= limit() - 2) return finish(end == null ? "Deadline" : "Task ended");
        if (ticks % 300 == 0) Olympus.LOG.info("LOADED_STEP tick={} at={} trip={} cut={} picked={} logs={} left={} hp={}",
                ticks, p.position(), trip.detail(), cut(), picked(), logs(), left(), p.getHealth());
        return false;
    }

    private void setup() {
        check(p.getInventory().isEmpty() && p.blockPosition().equals(SITE ? HOME.above() : HOME)
                && Survival.allowed(scout, p), "Expected empty scout at home");
        var sword = new ItemStack(Items.STONE_SWORD);
        cost = Math.max(1, sword.get(DataComponents.WEAPON).itemDamagePerAttack());
        sword.setDamageValue(sword.getMaxDamage() - cost - 1);
        p.getInventory().setItem(6, sword);
        check(FieldTools.usable(sword) && cost == 1, "Need one usable blow above reserve");
        // Two short stems. No axe, supplied logs, location hint or pre-cut drops.
        for (int h : new int[]{4, 3}) {
            var root = HOME.south(h == 4 ? 48 : 53);
            for (int i = 0; i < h; i++) p.level().setBlockAndUpdate(root.above(i), Blocks.SPRUCE_LOG.defaultBlockState());
            var leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                p.level().setBlockAndUpdate(root.offset(x, h, z), leaves);
        }
        // The crossing stays level. The first sword hit in the short-channel trial
        // landed at relative z=2.20, already past the end of the recess.
        for (int z = -3; z <= 3; z++) {
            var rail = Blocks.OAK_FENCE.defaultBlockState()
                    .setValue(BlockStateProperties.NORTH, z > -3).setValue(BlockStateProperties.SOUTH, z < 3);
            p.level().setBlock(BEND.offset(-1, 0, z), rail, 2);
            if (CLOSE || SITE || Math.abs(z) < 3) p.level().setBlock(BEND.offset(1, 0, z), rail, 2);
            else for (int y = 0; y < 3; y++) p.level().setBlock(BEND.offset(1, y, z), Blocks.STONE.defaultBlockState(), 2);
        }
        // Fixed corner posts on the east rail and a recessed path behind the
        // shooter's strip. Each end rises one block at a time onto open ground.
        int length = CLOSE || SITE ? 1 : 4;
        for (int z = -length; z <= length; z++) {
            int depth = CLOSE || SITE || Math.abs(z) == length ? 1 : 2;
            for (int y = 1; y <= depth; y++) p.level().setBlock(BEND.offset(3, -y, z), Blocks.AIR.defaultBlockState(), 2);
            p.level().setBlock(BEND.offset(4, 0, z), Blocks.STONE.defaultBlockState(), 2);
            p.level().setBlock(BEND.offset(4, 1, z), Blocks.STONE.defaultBlockState(), 2);
        }
        if (SITE && !FAR_SITE) apronFence();
    }

    // The open duel drifted west along z243, already 13 blocks beyond the floor.
    // Step the field fence from z245 to z242 west of the crossing. Both the
    // road and the way north onto the terrace remain open throughout the trip.
    private void apronFence() {
        var fence = Blocks.OAK_FENCE.defaultBlockState();
        var corner = BEND.west(25);
        for (var at : BlockPos.betweenClosed(corner.north(11), corner))
            p.level().setBlockAndUpdate(at.immutable(), fence);
        var start = corner.east();
        for (int length : new int[]{8, 3, 3, 2}) {
            var end = start.east(length - 1);
            for (var at : BlockPos.betweenClosed(start, end))
                p.level().setBlockAndUpdate(at.immutable(), fence);
            start = end.south();
        }
    }

    /** As in TimberDeliveryProbe, bind the actual trip to an order without running
     * placement work. Only the floor stands. All seven spruce targets stay unpaid. */
    private final class Handoff {
        private final BlockPos corner = HOME.offset(-18, -13, -14);
        private SchematicBuild site;
        private int row = -14;
        private Skill before;
        private Vec3 yielded;
        private BlockPos oldGoal, landing, nextGoal;
        private String beforeStep, nextStep;
        private boolean released, replaced;
        private double shift;

        boolean floorReady() {
            // One row per setup tick. Leave the road one step below the floor.
            if (!p.level().isPositionEntityTicking(HOME.offset(-18, 0, row))
                    || !p.level().isPositionEntityTicking(HOME.offset(18, 0, row))) return false;
            for (int x = -18; x <= 18; x++)
                p.level().setBlock(HOME.offset(x, 0, row), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            return ++row > 14;
        }

        MaterialTrip expedition(int bearings) {
            int area = 37 * 29;
            var cells = new short[15 * area];
            Arrays.fill(cells, 13 * area, 14 * area, (short) 1);
            Arrays.fill(cells, 14 * area + 37 + 15, 14 * area + 37 + 22, (short) 2);
            var model = new SchematicFile.Model("schem", 37, 15, 29,
                    List.of("minecraft:air", "minecraft:stone_bricks", "minecraft:spruce_log"),
                    cells, area + 7, 0, 0, 0, 1).withSections(null, 13);
            var plan = SchematicPlan.analyze("Studio-Site-loaded-archer.schem", model, List.of(), Map.of());
            site = new SchematicBuild(plan, corner, List.of(scout), tasks, null, List.of(), null);
            tasks.claims().reserveYard(site, site.area());
            var load = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 7, corner, corner.offset(37, 17, 29), bearings);
            check(field(MaterialTrip.class, load, "site") == site && site.rally().equals(HOME)
                    && site.atSiteFloor(p.blockPosition()) && unpaid(), "Missing graded order or unpaid spruce " + site.due());
            return load;
        }

        private boolean unpaid() {
            return site.working(scout) && MaterialTrip.timberSite(tasks.claims(), corner) == site
                    && site.verified() == 0 && site.clicks() == 0 && site.due().getOrDefault("spruce_log", 0) == 7;
        }

        boolean onFrontage() {
            return p.getY() == BEND.getY() && p.getBlockX() >= corner.getX()
                    && p.getBlockX() < corner.getX() + site.width();
        }

        private BlockPos goal(Skill child) {
            if (!(child instanceof Walk)) return null;
            Vec3 target = field(Walk.class, child, "goal");
            return BlockPos.containing(target);
        }

        void approach() {
            before = field(MaterialTrip.class, trip, "child");
            beforeStep = field(MaterialTrip.class, trip, "step").toString();
            oldGoal = goal(before);
            Olympus.LOG.info("LOADED_SITE_BEFORE tick={} at={} step={} goal={} arrival={}",
                    ticks, p.position(), beforeStep, oldGoal, site.arrival(p.blockPosition()));
        }

        void observe(boolean paused) {
            if (nextStep != null) return;
            Skill child = field(MaterialTrip.class, trip, "child");
            if (pause == 0) {
                if (child != before) approach();
            } else if (paused) {
                if (pause == ticks) {
                    yielded = p.position();
                    released = child == null;
                    Olympus.LOG.info("LOADED_SITE_PAUSE tick={} at={} released={} oldGoal={}", ticks, yielded, released, oldGoal);
                } else if (child != null) released = false;
            } else {
                if (landing == null) {
                    landing = p.blockPosition().immutable();
                    shift = p.position().subtract(yielded).horizontalDistance();
                }
                if (child == null) return;
                nextStep = field(MaterialTrip.class, trip, "step").toString();
                nextGoal = goal(child);
                replaced = child != before;
                Olympus.LOG.info("LOADED_SITE_RESUME tick={} landing={} shift={} away={} step={} goal={} arrival={} replaced={}",
                        ticks, landing, shift, site.away(landing), nextStep, nextGoal, site.arrival(landing), replaced);
            }
        }

        void report() {
            Olympus.LOG.info("LOADED_SITE_RESULT before={} oldGoal={} released={} landing={} shift={} after={} goal={} "
                            + "replaced={} onFloor={} verified={} clicks={} due={}", beforeStep, oldGoal, released, landing,
                    shift, nextStep, nextGoal, replaced, site.atSiteFloor(p.blockPosition()), site.verified(), site.clicks(), site.due());
        }

        void verify() {
            check("BACK".equals(beforeStep) && oldGoal != null && !oldGoal.equals(HOME.above()),
                    "No intermediate walk at contact");
            check(released, "Paused site trip retained the old walk");
            if (FAR_SITE) {
                check(landing != null && shift >= 8 && site.away(landing) > 12 && !site.atSiteFloor(landing),
                        "No displaced far-site resumption outside the apron");
                check(replaced && "BACK".equals(nextStep) && oldGoal.equals(nextGoal),
                        "First resumed walk did not rejoin the interrupted trail");
            } else {
                check(landing != null && shift >= 8 && site.away(landing) <= 12 && !site.atSiteFloor(landing),
                        "No displaced near-yard resumption outside handoff range");
                check(replaced && "DELIVER".equals(nextStep) && site.arrival(landing).equals(nextGoal)
                        && !oldGoal.equals(nextGoal), "First resumed walk did not retarget the registered floor");
            }
            check(unpaid() && p.blockPosition().getY() == HOME.getY() + 1
                    && p.level().getBlockState(p.blockPosition().below()).is(Blocks.STONE_BRICKS),
                    "Delivery lost the order, missed the stone floor or gained placement credit");
            tasks.claims().releaseYard(site);
        }
    }

    private void stageArcher() {
        check(tasks.assigned(scout, trip) && p.getArmorValue() == 0 && p.getOffhandItem().isEmpty()
                && !otherWeapon() && paid(), "Wrong loadout at the crossing");
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        var state = states.get(scout);
        check(state != null, "Missing scout reflexes");
        fighter = field(state.getClass(), state, "fighter");
        contact = ticks;
        previous = from = p.position();
        if (SITE) handoff.approach();
        mob = EntityTypes.SKELETON.create(p.level(), EntitySpawnReason.EVENT);
        check(mob != null, "Missing skeleton");
        mob.getRandom().setSeed(21);
        mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        // On the site route the open strip between the rails and the raised
        // floor is ten blocks ahead, on the scout's actual return bearing.
        shooter = SITE ? from.add(0, 0, -10) : Vec3.atBottomCenterOf(BEND.east(2)).add(.4, 0, 0);
        mob.snapTo(shooter, SITE ? 0 : 90, 0);
        mob.setYHeadRot(mob.getYRot());
        if (SITE) check(p.level().noCollision(mob) && p.level().isPositionEntityTicking(mob.blockPosition()),
                "No clear site encounter at " + shooter + " from " + from);
        check(!mob.isNoAi() && p.level().addFreshEntity(mob) && p.hasLineOfSight(mob) && mob.hasLineOfSight(p),
                "No initial firing line at " + p.position());
        mob.setTarget(p);
        // End of all fixture writes. Only observe actual combat and the original trip from here.
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof AbstractArrow arrow && arrow.getOwner() == mob) shots++;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (blocked || taken <= 0) return;
            if (entity == p && source.getEntity() == mob && source.getDirectEntity() instanceof AbstractArrow) {
                wounds++;
                Olympus.LOG.info("LOADED_ARROW tick={} id={} damage={} hp={} gap={}", ticks, mob.getId(), taken, p.getHealth(), p.distanceTo(mob));
            }
            if (entity != mob || source.getDirectEntity() != p) return;
            var held = p.getMainHandItem();
            boolean reachable = p.isWithinAttackRange(held, mob.getBoundingBox(), 0);
            if (held.is(Items.STONE_SWORD) && plan().equals("FIGHT") && tracking() && reachable) swordHits++;
            else if (reserve > 0 && !held.isDamageableItem() && reachable && p.distanceTo(mob) <= 5) closeHits++;
            else otherHits++;
            Olympus.LOG.info("LOADED_HIT tick={} id={} plan={} held={} damage={} gap={} inReach={} hp={} at={} foe={}",
                    ticks, mob.getId(), plan(), held, taken, p.distanceTo(mob), reachable, p.getHealth(), p.position(), mob.position());
        });
        Olympus.LOG.info("LOADED_CONTACT tick={} job={} id={} at={} foe={} gap={} hp={} left={} logs={}",
                ticks, job, mob.getId(), from, shooter, p.distanceTo(mob), p.getHealth(), left(), logs());
    }

    private void observe() {
        boolean paused = end == null && !tasks.assigned(scout, trip);
        if (paused && pause == 0) pause = ticks;
        if (SITE && end == null) handoff.observe(paused);
        // A kill ends the encounter, never the trip. Even a missed sight cycle
        // must report whether the original worker got the wood home.
        if (down == 0 && mob.isDeadOrDying()) {
            down = ticks;
            Olympus.LOG.info("LOADED_DOWN tick={} id={} at={} foe={} lost={} again={} logs={} paused={}",
                    ticks, mob.getId(), p.position(), mob.position(), lost, again, logs(), paused);
        }
        if (down > 0 && afterFight == 0 && end == null && !paused) afterFight = ticks;
        String plan = plan();
        boolean active = tracking() && mob.isAlive();
        boolean seen = mob.isAlive() && !mob.isRemoved() && p.hasLineOfSight(mob);
        if (reserve == 0 && swordHits == 1 && left() == cost && !Armory.armed(p) && !otherWeapon()
                && p.getArmorValue() == 0 && p.getOffhandItem().isEmpty() && paused) {
            reserve = ticks;
            Olympus.LOG.info("LOADED_RESERVE tick={} job={} id={} hp={} left={} logs={} plan={}",
                    ticks, job, mob.getId(), p.getHealth(), left(), logs(), plan);
        }
        if (reserve > 0) {
            if (active && plan.equals("BARE") && bare == 0) bare = ticks;
            if (mob.isAlive() && !mob.isRemoved() && !seen && !active && lost == 0) lost = ticks;
            if (lost > 0 && seen && again == 0) again = ticks;
            if (again > 0 && seen && active && retarget == 0) retarget = ticks;
            if (resumed == 0 && end == null && !paused) resumed = ticks;
        }
        double gap = p.distanceTo(mob);
        var step = p.position().subtract(previous).horizontal();
        var toward = shooter.subtract(previous).horizontal().normalize();
        var keys = new Vec3(p.xxa, 0, p.zza).yRot((float) -Math.toRadians(p.getYRot()));
        double forward = step.dot(toward);
        double approach = shooter.subtract(mob.position()).horizontal().dot(toward);
        if (mob.isAlive()) closing += Math.max(0, approach);
        previous = p.position();
        shooter = mob.position();
        displacement = Math.max(displacement, previous.subtract(from).horizontalDistance());
        // The long-range pursuit check says nothing about following a shooter
        // between punches. Measure that movement separately from the walk home.
        if (paused && active) combatMove = Math.max(combatMove, previous.subtract(from).horizontalDistance());
        boolean pressing = reserve > 0 && paused && active && seen && p.hurtTime == 0
                && (plan.equals("BARE") || plan.equals("FIGHT")) && keys.dot(toward) > .4 && forward > .04;
        boolean reachable = p.isWithinAttackRange(p.getMainHandItem(), mob.getBoundingBox(), 0);
        if (pressing && gap <= 5) {
            closeSteps++;
            closeAdvance += forward;
            if (!reachable) outOfReach += forward;
            if (approach < -.04) following += forward;
        }
        if (pressing && gap > 5 && !reachable) {
            longest = Math.max(longest, ++run);
            advance += forward;
            most = Math.max(most, advance);
            if (chased == 0 && run >= 8 && advance >= 1.5) chased = ticks;
        } else {
            run = 0;
            advance = 0;
        }
        String status = plan + "/" + active + "/" + seen + "/" + paused;
        if ((!last.equals(status) && ++changes <= 24) || ticks == chased || ticks == lost || ticks == again || ticks == retarget)
            Olympus.LOG.info("LOADED_STATE tick={} id={} plan={} tracking={} seen={} paused={} at={} foe={} gap={} "
                            + "keysToward={} movedToward={} foeApproach={} run={} hp={}",
                    ticks, mob.getId(), plan, active, seen, paused, previous, shooter, gap,
                    keys.dot(toward), forward, approach, run, p.getHealth());
        last = status;
    }

    private String plan() { return field(Combat.class, fighter, "plan").toString(); }
    private boolean tracking() { return field(Combat.class, fighter, "target") == mob; }
    private int cut() { return p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG); }
    private int picked() { return p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG); }
    private int logs() { return p.getInventory().countItem(Items.SPRUCE_LOG); }
    private boolean paid() {
        return cut() == 7 && picked() == 7 && logs() == 7
                && p.getStats().getValue(Stats.ITEM_DROPPED, Items.SPRUCE_LOG) == 0
                && p.getStats().getValue(Stats.ITEM_USED, Items.SPRUCE_LOG) == 0;
    }

    private boolean otherWeapon() {
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(Items.BOW) || stack.is(Items.CROSSBOW) || stack.is(Items.SHIELD) || stack.is(Items.TRIDENT)) return true;
        return false;
    }

    private int left() {
        if (p.getInventory().countItem(Items.STONE_SWORD) != 1) return -1;
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(Items.STONE_SWORD) && FieldTools.ordinary(stack)) return stack.getMaxDamage() - stack.getDamageValue();
        return -1;
    }

    private boolean finish(String reason) {
        Olympus.LOG.info("LOADED_PRESS case={} closeHits={} closeSteps={} closeAdvance={} outOfReach={} following={} "
                        + "combatMove={} down={} afterFight={}", SCENE, closeHits, closeSteps,
                closeAdvance, outOfReach, following, combatMove, down, afterFight);
        Olympus.LOG.info("LOADED_RESULT reason={} tick={} task={} end={} at={} far={} turn={} cut={} picked={} logs={} "
                        + "crossing={} contact={} id={} pause={} swordHits={} left={} reserve={} bare={} lost={} again={} retarget={} resumed={} "
                        + "shots={} wounds={} low={} closeHits={} otherHits={} longest={} advance={} chased={} foeClosing={} maxMove={}",
                reason, ticks, trip.detail(), end, p.position(), trip.farthest(), turn, cut(), picked(), logs(), crossing, contact,
                mob == null ? -1 : mob.getId(), pause, swordHits, left(), reserve, bare, lost, again, retarget, resumed,
                shots, wounds, low, closeHits, otherHits, longest, most, chased, closing, displacement);
        if (SITE) handoff.report();
        check(turn > 0 && paid(), "Seven spruce not cut, picked up and retained: " + reason);
        check(contact > turn, "Loaded trip missed the bend: " + reason);
        check(swordHits == 1 && reserve > contact && left() == cost && pause > contact && pause <= reserve,
                "Missing real armed hit and paused transition to reserve: " + reason);
        check(chased == 0 && otherHits == 0, "Sustained exposed pursuit or unexplained attack");
        check(end != null && end.id().equals(job) && end.status().equals("succeeded") && resumed > reserve && low > 0
                && p.isAlive() && p.onGround() && !p.isInLiquid()
                && (SITE ? handoff.site.atSiteFloor(p.blockPosition()) : p.blockPosition().distSqr(HOME) <= 9 && displacement >= 20),
                "Original trip did not resume and return safely: " + reason);
        if (SITE) handoff.verify();
        else if (CLOSE) check(bare >= reserve && closeHits >= 2, "Close control never reached repeated bare hits");
        else check(lost >= reserve && again > lost, "No live post-hit sight loss and reacquisition: " + reason);
        return true;
    }
}
