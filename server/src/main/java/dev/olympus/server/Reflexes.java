package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Deterministic survival takes exclusive control of inputs before a task can act. */
final class Reflexes {
    private enum Response { NONE, SURFACE, ESCAPE_FIRE, SUFFOCATING, CREEPER, SORTIE, FIGHT, DEFEND, RETREAT, COVER, EAT, RECOVER, DRINK }
    private static final EntityTypeTest<Entity, Mob> MOBS = EntityTypeTest.forClass(Mob.class);
    /** A hostile this close can strike before a meal under way ends. */
    private static final double MEAL_GUARD = 5;
    /** Below 18 food no wound heals. A busy worker this hurt stops for a meal instead of carrying the wound around. */
    private static final float WOUNDED = 14;
    private static final double THROW = 16;
    private final Map<Agent, State> states = new HashMap<>();
    private final Set<Agent> disabled = new HashSet<>();
    /** What each fighter last saw and did, keyed by player. Helpers still need their own sight. */
    private final Map<java.util.UUID, Combat.Post> calls = new HashMap<>();
    /** Creepers near the houses, called out by whoever sees one. */
    private final CreeperAlarm alarm = new CreeperAlarm();

    static boolean edible(net.minecraft.world.item.ItemStack stack) {
        return !stack.isEmpty() && stack.getComponentsPatch().isEmpty() && MealPolicy.READY.contains(LiveSnapshot.item(stack));
    }

    void setCombat(Agent agent, boolean allow) {
        if (allow) disabled.remove(agent);
        else disabled.add(agent);
    }

    boolean combat(Agent agent) {
        return !disabled.contains(agent);
    }

    boolean requestsFood(Agent agent) {
        var state = states.get(agent);
        return state != null && (state.response == Response.RECOVER || state.response == Response.COVER) && state.requestsFood;
    }

    void meeting(Agent patient, EntityPlayerMPFake helper) {
        meeting(patient, helper, null);
    }

    void meeting(Agent patient, EntityPlayerMPFake helper, RationMeeting plan) {
        var state = states.get(patient);
        if (state != null) state.search.meeting(helper, plan);
    }

    String state(Agent agent) {
        var state = states.get(agent);
        if (state == null || state.response == Response.NONE) return "";
        return "survival " + switch (state.response) {
            case COVER -> state.cover.description();
            case CREEPER -> state.creepers.detail();
            case SORTIE -> "going out to meet a creeper";
            case FIGHT -> state.fighter.detail().isEmpty() ? "FIGHT" : state.fighter.detail();
            case RETREAT -> state.retreatStatus();
            case RECOVER -> state.search.detail().isEmpty() ? "RECOVER" : "RECOVER · " + state.search.detail();
            default -> state.response.name();
        };
    }

    void stop(Agent agent, EntityPlayerMPFake player) {
        var state = states.remove(agent);
        if (state != null) {
            state.potions.cancel(player);
            state.release(player);
        }
        calls.remove(player.getUUID());
        alarm.forget(player.getUUID());
    }

    boolean tick(Agent agent, EntityPlayerMPFake player, Tasks tasks, Initiative initiative, Settlement town) {
        if (player.isPassenger() || player.isSleeping() || Protection.blocked(player.level(), player.blockPosition())) {
            stop(agent, player);
            return false;
        }
        try {
            var previous = states.get(agent);
            if (previous != null && previous.level != player.level()) stop(agent, player);
            return states.computeIfAbsent(agent, ignored -> new State(player, agent.alias(), calls, alarm))
                    .tick(agent, player, tasks, combat(agent), initiative, town);
        } catch (RuntimeException failure) {
            stop(agent, player);
            tasks.cancel(agent, player);
            Olympus.LOG.error("event=survival_error agent={}", agent.alias(), failure);
            return true;
        }
    }

    private static final class State {
        private final ServerLevel level;
        private final MeleeDefense defense;
        private final Combat fighter;
        private final CreeperDefense creepers = new CreeperDefense();
        private final CreeperAlarm alarm;
        private final CreeperSortie sortie = new CreeperSortie();
        private final ThreatMemory danger = new ThreatMemory();
        private final RetreatPlan retreatPlan = new RetreatPlan();
        private final RangedCover cover = new RangedCover();
        private final ArcherTruce truce = new ArcherTruce();
        private final EmergencyExit exit = new EmergencyExit();
        private final Unbury unbury = new Unbury();
        private final Douse douse = new Douse();
        private final Barricade barricade = new Barricade();
        private final Dam dam = new Dam();
        private final Navigator navigator = new Navigator();
        // Carried potions: fire resistance in flames or lava, instant health low in a fight (ADR 0030).
        private final Potions.Reflex potions = new Potions.Reflex();
        private Response response = Response.NONE;
        private int now;
        private int started;
        private java.util.UUID interrupted;
        private boolean protectCargo;
        private final RecoverySearch search = new RecoverySearch();
        private boolean requestsFood;
        private int nextMeal;
        private int lavaUntil;
        private int lowSince, soreSince;
        private int nextRetreat;
        private int nextReport;
        private int nextCheck;
        private Vec3 positionCheck;
        private Vec3 sidestep;
        private String threat = "danger";
        private Item food;
        private int count;
        private int hunger;
        private boolean using;
        private AABB flame;

        State(EntityPlayerMPFake player, String alias, Map<java.util.UUID, Combat.Post> calls, CreeperAlarm alarm) {
            level = player.level();
            defense = new MeleeDefense(player);
            fighter = new Combat(player, alias, calls, alarm);
            this.alarm = alarm;
        }

        private boolean buriedInPowder;
        private CaveAscent thaw;

        boolean tick(Agent agent, EntityPlayerMPFake player, Tasks tasks, boolean combat, Initiative initiative, Settlement town) {
            boolean civic = initiative.mode(agent).equals("civilization");
            now++;
            exit.breathe(player);
            if (player.isInWall() || player.isInPowderSnow && player.onGround()
                    && (player.getInBlockState().is(Blocks.POWDER_SNOW)
                    || player.level().getBlockState(BlockPos.containing(player.getEyePosition())).is(Blocks.POWDER_SNOW))) {
                takeOver(Response.SUFFOCATING, agent, player, tasks);
                buriedInPowder = player.isInPowderSnow;
                if (!exit.trapped(player, now, tasks.claims()) && !buriedInPowder) unbury.tick(player, tasks.claims());
                return true;
            }
            if (response == Response.SUFFOCATING) {
                if (buriedInPowder) {
                    buriedInPowder = false;
                    exit.release(player);
                    thaw = CaveAscent.thaw(player, tasks);
                    Olympus.LOG.info("event=powder_clear agent={} climbing={} {}", player.getScoreboardName(), thaw != null, CaveAscent.landingView(player));
                }
                if (thaw != null) {
                    var climbed = thaw.tick(player);
                    if (climbed == Skill.Outcome.RUNNING) return true;
                    Olympus.LOG.info("event=powder_exit agent={} outcome={} detail={}", player.getScoreboardName(), climbed, thaw.detail());
                    thaw.stop(player);
                    thaw = null;
                }
                if (exit.leaveColumn(player, tasks.claims())) return true;
                exit.release(player);
            }
            // A pilot in flight or a deliberate swimmer with air to spare keeps the controls. Both hand back on landing.
            if (Glide.piloting(player) || Swim.deliberate(player) && !player.isOnFire()) {
                release(player);
                return false;
            }
            if (player.getInBlockState().is(BlockTags.FIRE)) flame = new AABB(player.blockPosition());
            if (flame != null && !player.getBoundingBox().intersects(flame)) flame = null;
            boolean liquid = player.isInWater() || player.isInLava();
            // Bobbing out of lava for a tick is not the way out of it. Letting go of jump there drops the player back in.
            if (player.isInLava()) lavaUntil = now + 10;
            else if (now < lavaUntil && !player.onGround()) liquid = true;
            if (!liquid && !player.isOnFire() && exit.overLava(player, now)) {
                takeOver(Response.SURFACE, agent, player, tasks);
                exit.escape(player, false, tasks.claims(), null);
                return true;
            }
            // Burning in the Nether away from fire blocks and liquid: stepping aside cannot put it out, and the
            // blaze job keeps its shield raised instead. Liquid and fire blocks still take over at once.
            boolean burningGuarded = !liquid && flame == null && player.isOnFire() && tasks.busy(agent)
                    && NetherSafety.guarded(tasks.skill(agent), player) && !NetherSafety.touchingFire(player);
            if (!burningGuarded && douse.wanted(player, tasks.claims())) {
                takeOver(Response.ESCAPE_FIRE, agent, player, tasks);
                if (douse.tick(player)) return true;
            }
            // For work under way. Someone who only stands in a flooded stair is MineFlood's: one paid seal, then a way out.
            // Where neither has found one, the water is all that shuts them in, and stones are left to stop it with.
            boolean gasps = Breath.first(player);
            if (exit.spares(player) && dam.wanted(player, tasks.claims()) && (tasks.busy(agent) && !tasks.climbsOut(agent) || tasks.shutIn(player))
                    && !player.isOnFire()) {
                takeOver(Response.SURFACE, agent, player, tasks);
                if (dam.tick(player, tasks.claims())) return true;
            }
            // Any resident can take a mine shift. A login in a flooded
            // stair restores the swimmer, but not the interrupted job.
            // MineFlood still requires a sustained trap under natural
            // rock and checks protected claims before sealing or cutting.
            var flooded = tasks.job(agent);
            boolean mining = civic || Civilization.miner(agent) || flooded instanceof CaveAscent
                    || flooded instanceof LoadedReturn || flooded instanceof Prospect;
            // Three seconds in the same puddle at the bottom of a hole: climb out of the hole. A flooded cut is MineFlood's first, where it does anything.
            if (liquid && !gasps && tasks.pinned(player, mining && MineFlood.concerns(player, tasks.claims()) ? MineFlood.PATIENCE : 60)) return false;
            if ((liquid || player.isOnFire() || flame != null) && !burningGuarded) {
                takeOver(liquid ? Response.SURFACE : Response.ESCAPE_FIRE, agent, player, tasks);
                // Drink while steering out, only when the bottle prevents real harm.
                potions.fire(player, now);
                exit.escape(player, liquid, tasks.claims(), mining ? tasks.claims() : null);
                return true;
            }

            if (unbury.legs(player, tasks.claims())) {
                takeOver(Response.SUFFOCATING, agent, player, tasks);
                Survival.inputs(player).stopMovement();
                unbury.tick(player, tasks.claims());
                return true;
            }

            if (response == Response.SURFACE && exit.landing(player)) return true;
            exit.remember(player, now);
            // The End jobs fight shulkers, hold through levitation and retreat along their own checked cells.
            // Generic fight, retreat, cover and food-search movement is not void-safe there. Meals still apply.
            // The blaze job does the same in the Nether, where generic movement is not lava-safe (NetherSafety).
            boolean guarded = tasks.busy(agent) && (EndCity.guarded(tasks.skill(agent), player)
                    || NetherSafety.guarded(tasks.skill(agent), player));
            if (guarded && response != Response.NONE && response != Response.EAT) release(player);
            if (Math.floorMod(now + player.getId(), 10) == 0) alarm.look(player, tasks.job(agent) instanceof WatchRound ? WatchRound.SIGHT : Combat.SIGHT);
            var creeper = combat && !guarded ? creepers.observe(player, now) : null;
            if (creeper != null && fighter.holds(player, creeper, now, tasks.busy(agent))) creeper = null;
            var shot = combat && !guarded && creeper == null ? IncomingShot.observe(player) : null;
            if (potions.drinking(player, now)) {
                if (creeper == null && shot == null) return true;
                potions.cancel(player);
            }
            // A meal under way takes a second and a half. It finishes unless something is about to hurt.
            if (response == Response.EAT) {
                if (shot == null && finishing(player, creeper, guarded)) return true;
                endMeal(agent, player);
            }
            if (creeper != null) {
                takeOver(Response.CREEPER, agent, player, tasks);
                // Do not reset shield warm-up every tick when the escape lane is blocked.
                if (using && player.isUsingItem() && (creeper.getSwelling(1) > 0 || now % 12 != 0)) {
                    guard(player, creeper.getEyePosition());
                } else {
                    stopUse(player);
                    if (creepers.respond(player, creeper, tasks.claims(), navigator, fighter.rally(player)))
                        guard(player, creeper.getEyePosition());
                }
                return true;
            }
            if (now % (combat ? 2 : 4) == 1 || combat && defense.newlyHurt(player)
                    || player.hurtTime > 0 && player.hurtTime == player.hurtDuration) {
                observeDanger(player, combat, tasks.skill(agent).equals("barter"));
            }
            if (truce.tick(now, combat && !guarded && (fighter.duels() || cover.archer(now)), fighter.landed(),
                    player.getX(), player.getY(), player.getZ(), player.getHealth()))
                Olympus.LOG.info("event=archer_truce agent={} at={} health={}", player.getScoreboardName(),
                        player.blockPosition().toShortString(), player.getHealth());
            fighter.truce(player, now, truce.holds(now));
            if (now % 6 == 1 || player.hurtTime > 0 && player.hurtTime == player.hurtDuration)
                cover.observe(player, now, truce.holds(now));
            // Changing response releases the hand. Keep an existing cover/retreat guard through impact.
            if (shot != null && !shot.splash() && using && player.isUsingItem() && player.getUseItem().is(Items.SHIELD)
                    && guard(player, shot.source())) return true;
            // Low in a fight with food too slow to help: a carried healing bottle first.
            if (!guarded && shot == null && potions.wantsHealing(player, now, response == Response.FIGHT || response == Response.DEFEND
                    || response == Response.RETREAT || response == Response.COVER || response == Response.CREEPER)) {
                takeOver(Response.DRINK, agent, player, tasks);
                if (potions.heal(player, now)) return true;
            }
            if (combat && !guarded) {
                // Only uninterrupted work can pass a distant idle bow. Keep active defenses in control.
                boolean busy = tasks.busy(agent);
                var job = Combat.Duty.forTick(tasks.job(agent), response == Response.NONE,
                        cover.active(now), cover.archer(now));
                boolean fight = fighter.plan(player, now, busy, creepers.watching(), shot, job);
                var killed = fighter.takeKilled();
                if (killed != null) {
                    cover.forget(killed);
                    danger.forget();
                }
                // A mob across the field waits until the job reaches a safe checkpoint, so a fight
                // never cancels a menu payment or a half-placed block. Close or attacking mobs cannot wait.
                if (fight && busy && response != Response.FIGHT && !fighter.pressing(player)
                        && tasks.yieldForRetreat(agent, player) == null) {
                    fighter.waiting(player, now);
                    fight = false;
                }
                if (fight) {
                    takeOver(Response.FIGHT, agent, player, tasks);
                    defense.acknowledge(player);
                    if (fighter.act(player, now, tasks)) return true;
                }
            } else if (response == Response.FIGHT) {
                release(player);
            }
            var attacker = guarded ? null : defense.attacker(player, combat);
            if (attacker != null) {
                takeOver(Response.DEFEND, agent, player, tasks);
                if (!RangedCover.threat(attacker)) danger.observe(now, attacker.getX(), attacker.getZ());
                // Keep the weapon ready. Block during its cooldown and as a mob closes,
                // then release before attempting a charged counter or advancing on a patrol.
                if (player.onGround() && player.distanceToSqr(attacker) <= 25
                        && (player.getAttackStrengthScale(0) < 0.98f || attacker.hurtTime > 0
                        || !RangedCover.threat(attacker) && player.distanceToSqr(attacker) > 9)
                        && guard(player, attacker.getEyePosition())) return true;
                stopUse(player);
                var result = defense.counter(player, attacker);
                if (result == MeleeDefense.Result.WAIT) return true;
                Olympus.LOG.info("event=defense agent={} outcome={}", agent.alias(), result);
                if (result == MeleeDefense.Result.HIT) return true;
            }
            var route = guarded ? null : danger.escape(now, player.getX(), player.getZ(), player.getHealth());
            // Nowhere to run at the bottom of a hole: climb out of it.
            if (route != null && tasks.pinned(player, 60)) {
                stopUse(player);
                return false;
            }
            if (route != null) {
                takeOver(Response.RETREAT, agent, player, tasks);
                if (barricade.tick(player, new Vec3(danger.sourceX(), player.getY(), danger.sourceZ()), tasks.claims(), now, () -> stopUse(player))) {
                    navigator.stop(player);
                    return true;
                }
                retreat(player, route, combat);
                return true;
            }
            if (!guarded && cover.active(now) && !cover.sheltered()) {
                takeOver(Response.COVER, agent, player, tasks);
                if (combat && fighter.takeLeave() && !cover.seekingRoof()) cover.leave(player, now);
                if (!cover.seekingRoof() && barricade.tick(player, cover.source(), tasks.claims(), now, () -> stopUse(player))) {
                    navigator.stop(player);
                    return true;
                }
                seekCover(player, combat);
                return true;
            }
            if (combat && !guarded && !cover.active(now) && sortie(agent, player, tasks)) return true;
            boolean critical = player.getHealth() <= 6 || player.getFoodData().getFoodLevel() == 0;
            if (response == Response.RECOVER && !guarded && !cover.active(now) && search.packAfterBaking(player))
                return true;
            int level = player.getFoodData().getFoodLevel();
            boolean low = civic && MealPolicy.low(level, player.getHealth());
            if (!low) lowSince = 0;
            else if (lowSince == 0) lowSince = now;
            // The wait is for the wound and not for each bite. It ends when the wound has closed.
            if (!civic || player.getHealth() > MealPolicy.SORE) soreSince = 0;
            else if (soreSince == 0 && MealPolicy.sore(level, player.getHealth())) soreSince = now;
            boolean wound = soreSince > 0 && MealPolicy.endured(now - soreSince);
            if (now >= nextMeal && (level <= 16 || (level < 18 && player.getHealth() < player.getMaxHealth()))
                    && (!tasks.busy(agent) || critical || level <= 6 || low || cover.active(now) || fighter.recovering(now)
                    || guarded && level <= 14 || wound || player.getHealth() <= (level < 18 ? WOUNDED : 8))) {
                nextMeal = now + 20;
                // Give a teammate and the local food search time to supply a safe meal.
                boolean desperate = civic && !cover.active(now) && !search.preparing(now)
                        && (critical && response == Response.RECOVER && now - started >= (level <= 6 ? 20 : 200)
                        || !critical && !guarded && !tasks.skill(agent).equals("foodtrip")
                        && (MealPolicy.stranded(level, player.getHealth(), now - lowSince)
                            || low && tasks.skill(agent).equals("worker") && MealPolicy.endured(now - lowSince)));
                if (eat(agent, player, tasks, desperate, !critical && low && (level <= 6 || now - lowSince >= 240), wound))
                    return true;
            }
            if (!guarded && cover.active(now)) {
                takeOver(Response.COVER, agent, player, tasks);
                navigator.stop(player);
                requestsFood = civic && level < 18 && Provisions.count(player) == 0;
                return true;
            }
            if (critical && !guarded) {
                takeOver(Response.RECOVER, agent, player, tasks);
                requestsFood = civic && level < 18 && Provisions.count(player) == 0;
                if (requestsFood) search.tick(player, tasks, town, combat, now, now - started, protectCargo ? null : agent,
                        () -> initiative.reliefField(agent, player, tasks, player));
                else search.stop(player);
                return true;
            }
            release(player);
            return false;
        }

        /** A creeper near the houses that somebody else has seen, and this one is the best placed to meet it. */
        private boolean sortie(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
            if (response != Response.NONE && response != Response.SORTIE) return false;
            var call = alarm.duty(player.level(), player.getUUID(), tasks.claims().precinct());
            // A step that cannot be broken off is finished first.
            if (call == null || !player.onGround() && response == Response.NONE
                    || response == Response.NONE && tasks.busy(agent) && tasks.yieldForRetreat(agent, player) == null) return false;
            takeOver(Response.SORTIE, agent, player, tasks);
            if (sortie.tick(player, call)) return true;
            alarm.decline(player.getUUID(), player.level().getGameTime() + 200);
            return false;
        }

        /**
         * Keep eating: the item is still in use, nothing has hit this tick and any creeper in view is
         * calm and outside its fuse margin. A worker cannot heal at 17 food, so a meal cut short by a
         * distant creeper every few ticks would leave it too weak to meet the creeper for good.
         */
        private boolean finishing(EntityPlayerMPFake player, Creeper creeper, boolean guarded) {
            if (food == null || !player.isUsingItem() || !player.getUseItem().is(food) || now - started > 50) return false;
            // End jobs hold their stance through a meal, as before.
            if (guarded) return true;
            if (player.hurtTime > 0 || creeper != null
                    && (!CreeperDefense.calm(creeper) || player.distanceTo(creeper) <= CreeperDefense.FUSE_MARGIN))
                return false;
            // Any other hostile close enough to strike before the meal ends still takes over.
            var near = new ArrayList<Mob>();
            player.level().getEntities(MOBS, player.getBoundingBox().inflate(MEAL_GUARD),
                    mob -> mob instanceof Enemy && !(mob instanceof Creeper) && mob.isAlive(), near, 6);
            for (var mob : near) {
                if (player.distanceToSqr(mob) > MEAL_GUARD * MEAL_GUARD || mob.isInvisibleTo(player)
                        || player.isAlliedTo(mob) || mob instanceof Enderman enderman && !enderman.isCreepy()
                        || MeleeDefense.spider(mob) && !MeleeDefense.threateningSpider(player, mob)) continue;
                if (player.hasLineOfSight(mob)) return false;
            }
            return true;
        }

        private void endMeal(Agent agent, EntityPlayerMPFake player) {
            boolean ate = player.getInventory().countItem(food) < count && player.getFoodData().getFoodLevel() > hunger;
            Olympus.LOG.info("event=meal agent={} consumed={}", agent.alias(), ate);
            nextMeal = now + (ate ? 5 : 40);
            release(player);
        }

        private void takeOver(Response next, Agent agent, EntityPlayerMPFake player, Tasks tasks) {
            if (response == next && (!tasks.busy(agent) || tasks.current(agent, interrupted))) return;
            // A skeleton can force defense, retreat, cover and eating in succession.
            // All four share the same checkpoint until safety releases the controls.
            // Entering a fight keeps the target the fighter has just chosen.
            // Even a cancelled trip can leave paid freight in the pack. Remember
            // the job through chained safety responses before releasing it.
            protectCargo = tasks.busy(agent) || response != Response.NONE && protectCargo;
            release(player, next != Response.FIGHT);
            interrupted = tasks.yieldForRetreat(agent, player);
            if (interrupted == null && tasks.busy(agent)) tasks.interruptedByDanger(agent, player);
            requestsFood = false;
            response = next;
            started = now;
            Olympus.LOG.info("event=survival agent={} response={}", agent.alias(), next);
        }

        /**
         * A drowned with a trident throws it over sixteen blocks, about twice as far as this worker would back off from a
         * fist. One that is close or has just hit is left right out of its reach.
         */
        private Mob thrower(EntityPlayerMPFake player) {
            if (now % 4 > 1) return null;
            var seen = new ArrayList<Drowned>();
            player.level().getEntities(EntityTypeTest.forClass(Drowned.class),
                    player.getBoundingBox().inflate(THROW, 8, THROW), mob -> mob.isAlive() && mob.getMainHandItem().is(Items.TRIDENT), seen, 4);
            for (var mob : seen) {
                boolean hit = player.getLastHurtByMob() == mob && player.tickCount - player.getLastHurtByMobTimestamp() <= 200;
                if ((hit || player.distanceToSqr(mob) <= 12 * 12) && !mob.isInvisibleTo(player) && player.hasLineOfSight(mob)) return mob;
            }
            return null;
        }

        private void observeDanger(EntityPlayerMPFake player, boolean combat, boolean barter) {
            double range = ThreatMemory.alertRange(player.getHealth());
            if (combat && defense.bracing()) range = Math.max(range, 6);
            var candidates = new ArrayList<Mob>();
            // Limit both the candidate list and the number of visibility rays, even in a mob farm.
            player.level().getEntities(MOBS, player.getBoundingBox().inflate(range),
                    mob -> mob instanceof Enemy, candidates, 12);
            double best = range * range;
            double nearestGround = best;
            int witnessed = 0;
            Mob ground = null;
            Mob nearest = null;
            for (var mob : candidates) {
                if (combat && mob == creepers.watching()) continue;
                double distance = player.distanceToSqr(mob);
                if (distance > range * range || !mob.isAlive() || mob.isInvisibleTo(player) || player.isAlliedTo(mob)
                        || !NavigationTerrain.loaded(player.level(), player.blockPosition(), mob.blockPosition())
                        || !player.hasLineOfSight(mob) || barter && PiglinBarter.safePartner(player, mob)) continue;
                // A calm enderman is neutral. The angry, open-mouth pose is visible to other players.
                if (mob instanceof Enderman enderman && !enderman.isCreepy()) continue;
                // An angry enderman under an enderman hunt is the hunt's quarry, not a reason to flee.
                if (EnderHunt.owns(player, mob)) continue;
                if (MeleeDefense.spider(mob) && !MeleeDefense.threateningSpider(player, mob)) continue;
                witnessed++;
                if (!RangedCover.threat(mob) && distance <= nearestGround) {
                    ground = mob;
                    nearestGround = distance;
                }
                if (distance <= best) {
                    nearest = mob;
                    best = distance;
                }
            }
            if (ground != null) {
                threat = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(ground.getType())
                        .getPath().replace('_', ' ');
                var kind = ground.getType();
                boolean melee = kind == EntityTypes.ZOMBIE || kind == EntityTypes.HUSK
                        || kind == EntityTypes.SPIDER || kind == EntityTypes.CAVE_SPIDER
                        || kind == EntityTypes.ZOMBIFIED_PIGLIN;
                boolean eligible = melee && witnessed == 1 && candidates.size() < 12 && player.getHealth() > 8
                        && player.getFoodData().getFoodLevel() > 6 && player.hurtTime == 0;
                boolean watching = retreatPlan.watching();
                if (!retreatPlan.observe(now, ground.getId(), ground.getX(), ground.getY(), ground.getZ(),
                        nearestGround, eligible)) {
                    danger.observe(now, ground.getX(), ground.getZ());
                } else if (!watching) {
                    Olympus.LOG.info("event=retreat_watch agent={} threat={}", player.getScoreboardName(), threat);
                }
            }
            var thrower = combat && ground == null ? thrower(player) : null;
            if (thrower != null) {
                threat = "drowned";
                danger.observe(now, thrower.getX(), thrower.getZ(), THROW + 6);
            }
            if (combat) {
                fighter.nearby(nearest, now);
                defense.observe(player, nearest, witnessed == 1 && candidates.size() < 12);
            }
        }

        private boolean guard(EntityPlayerMPFake player, Vec3 source) {
            if (!Equipment.guardHand(player) || player.getCooldowns().isOnCooldown(player.getOffhandItem())) return false;
            navigator.stop(player);
            // Start the warm-up while turning, including a cornered worker facing away from a fuse.
            Navigator.face(player, source, 60f);
            if (!player.isUsingItem()) {
                use(player, InteractionHand.OFF_HAND);
                if (using) Olympus.LOG.info("event=shield_raised agent={} response={}", player.getScoreboardName(), response);
            }
            return using && player.getUseItem().is(Items.SHIELD);
        }

        private void seekCover(EntityPlayerMPFake player, boolean combat) {
            if (combat && cover.seekingRoof() && (now == started || now % 10 == 0))
                MeleeDefense.prepareForDive(player);
            if (!cover.seekingRoof() && !cover.leaving(now) && now - started < 16 && guard(player, cover.source())) return;
            var goal = cover.destination(player, now, combat);
            if (goal != null) {
                stopUse(player);
                boolean injured = player.getHealth() <= 6 || player.getFoodData().getFoodLevel() == 0;
                var movement = !injured ? navigator.tick(player, goal, 0.22)
                        : cover.seekingRoof() ? navigator.recover(player, goal, 0.22) : navigator.retreat(player, goal);
                if (movement == Navigator.Result.WALKING) return;
                navigator.stop(player);
                if (movement == Navigator.Result.ARRIVED) {
                    cover.arrived(now);
                    return;
                }
                cover.blocked();
            }
            // Face the last observed source while the search is running or a route is blocked.
            navigator.stop(player);
            if (guard(player, cover.source())) return;
            var hand = player.getOffhandItem().is(Items.SHIELD) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            if (!player.getItemInHand(hand).is(Items.SHIELD)) {
                if (player.containerMenu != player.inventoryMenu) return;
                int slot = -1;
                for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
                    var item = player.getInventory().getItem(i);
                    if (item.is(Items.SHIELD) && FieldTools.usable(item)) {
                        slot = i;
                        break;
                    }
                }
                if (slot < 0 || !Craft.select(player, slot) || !player.getMainHandItem().is(Items.SHIELD)) return;
            }
            Survival.inputs(player).lookAt(cover.source());
            player.setYHeadRot(player.getYRot());
            if (!player.isUsingItem()) use(player, hand);
        }

        private String retreatStatus() {
            if (sidestep != null) return "sidestepping a " + threat;
            if (now < nextRetreat) return "cornered by a " + threat;
            return "retreating from a " + threat;
        }

        private void retreat(EntityPlayerMPFake player, ThreatMemory.Escape route, boolean combat) {
            var goal = new Vec3(route.x(), player.getY(), route.z());
            if (now >= nextRetreat) {
                // Below the ordinary fighting floor a worker can still push a pursuer out
                // of striking range. Don't wait for charge, chase or lower a raised shield.
                var pursuer = combat && !player.isUsingItem() ? defense.pinnedTarget(player) : null;
                if (pursuer != null && MeleeDefense.strike(player, pursuer)) {
                    navigator.stop(player);
                    if (!pursuer.isAlive()) danger.forget();
                    Olympus.LOG.info("event=escape_counter agent={} threat={}", player.getScoreboardName(), threat);
                    return;
                }
                // Discard the detour immediately if an observed pursuer has cut it off.
                if (sidestep != null && Math.hypot(sidestep.x - danger.sourceX(), sidestep.z - danger.sourceZ())
                        < Math.hypot(player.getX() - danger.sourceX(), player.getZ() - danger.sourceZ())) {
                    navigator.stop(player);
                    sidestep = null;
                }
                if (positionCheck == null || positionCheck.distanceToSqr(player.position()) >= 0.25) {
                    positionCheck = player.position();
                    nextCheck = now + 24;
                }
                var result = now >= nextCheck && player.onGround() ? Navigator.Result.STUCK
                        : sidestep == null ? navigator.flee(player, goal) : navigator.retreat(player, sidestep);
                if (result == Navigator.Result.WALKING) {
                    stopUse(player);
                    return;
                }
                navigator.stop(player);
                positionCheck = null;
                sidestep = null;
                if (result == Navigator.Result.ARRIVED) return;
                var terrain = new NavigationTerrain(player);
                var here = new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ());
                var turn = player.onGround() ? retreatPlan.detour(now, here, player.getX(), player.getZ(),
                        danger.sourceX(), danger.sourceZ(), terrain::at) : null;
                if (turn != null) {
                    sidestep = new Vec3(turn.cell().x() + 0.5, turn.y(), turn.cell().z() + 0.5);
                } else {
                    retreatPlan.blocked();
                }
                if (now >= nextReport) {
                    Olympus.LOG.info("event=retreat_route agent={} threat={} result={} alternative={}",
                            player.getScoreboardName(), threat, result, turn == null ? "blocked" : "sidestep");
                    nextReport = now + 200;
                }
                if (turn != null) return;
                nextRetreat = now + 10;
            }
            // An unreachable lane used to reset the shield warm-up every
            // ten ticks. Hold it until we actually move or have a clear hit.
            var target = combat ? defense.pinnedTarget(player) : null;
            if (target != null) {
                stopUse(player);
                if (!player.isUsingItem() && MeleeDefense.strike(player, target)) {
                    Olympus.LOG.info("event=corner_counter agent={} threat={}", player.getScoreboardName(), threat);
                    if (!target.isAlive()) danger.forget();
                    return;
                }
            }
            // If the way out is blocked, face the last observed threat and use an equipped shield.
            if (guard(player, player.position().add(player.position().subtract(goal)).add(0, 1, 0))) return;
            var hand = player.getOffhandItem().is(Items.SHIELD) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            if (!player.getItemInHand(hand).is(Items.SHIELD)) return;
            Navigator.steer(player, player.position().subtract(goal), false);
            if (!player.isUsingItem()) use(player, hand);
        }

        private boolean eat(Agent agent, EntityPlayerMPFake player, Tasks tasks, boolean desperate, boolean hungry, boolean wound) {
            var inventory = player.getInventory();
            int lastResort = -1;
            for (int slot = 0; slot < Inventory.INVENTORY_SIZE; ++slot) {
                var stack = inventory.getItem(slot);
                if (edible(stack)) return consume(agent, player, tasks, slot);
                if ((desperate || wound) && stack.is(Items.ROTTEN_FLESH) && stack.getComponentsPatch().isEmpty()) {
                    lastResort = slot;
                }
            }
            // A food trip is carrying its catch to a fire. Raw meat is only for a real emergency.
            if (desperate || (hungry || wound) && !tasks.skill(agent).equals("foodtrip")) {
                int raw = Provisions.emergencySlot(player);
                if (raw >= 0) return consume(agent, player, tasks, raw);
            }
            if (desperate) {
                int chicken = Provisions.lastChicken(player, MealPolicy.stranded(
                        player.getFoodData().getFoodLevel(), player.getHealth(), now - started));
                if (chicken >= 0) return consume(agent, player, tasks, chicken);
            }
            return lastResort >= 0 && consume(agent, player, tasks, lastResort);
        }

        private boolean consume(Agent agent, EntityPlayerMPFake player, Tasks tasks, int slot) {
            var inventory = player.getInventory();
            // An early snack may pause a resumable walk. It must never cancel a menu payment or a build.
            if (response == Response.NONE && tasks.busy(agent) && player.getHealth() > 6
                    && player.getFoodData().getFoodLevel() > 0 && tasks.yieldForRetreat(agent, player) == null)
                return false;
            food = inventory.getItem(slot).getItem();
            takeOver(Response.EAT, agent, player, tasks);
            if (player.containerMenu != player.inventoryMenu || !Craft.select(player, slot)
                    || !player.getMainHandItem().is(food) || !player.getMainHandItem().getComponentsPatch().isEmpty()) {
                release(player);
                return false;
            }
            count = inventory.countItem(food);
            hunger = player.getFoodData().getFoodLevel();
            use(player, InteractionHand.MAIN_HAND);
            if (using) return true;
            release(player);
            return false;
        }

        private void use(EntityPlayerMPFake player, InteractionHand hand) {
            player.connection.handleUseItem(new ServerboundUseItemPacket(hand, 0, player.getYRot(), player.getXRot()));
            using = player.isUsingItem();
        }

        private void stopUse(EntityPlayerMPFake player) {
            if (using && player.isUsingItem() && !player.isRemoved()) {
                player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
            }
            using = false;
        }

        void release(EntityPlayerMPFake player) {
            release(player, true);
        }

        private void release(EntityPlayerMPFake player, boolean fight) {
            if (response == Response.NONE) return;
            if (thaw != null) thaw.stop(player);
            thaw = null;
            buriedInPowder = false;
            exit.release(player);
            if (fight) fighter.release(player);
            sidestep = null;
            positionCheck = null;
            nextRetreat = 0;
            retreatPlan.resetPath();
            search.stop(player);
            sortie.stop(player);
            stopUse(player);
            navigator.stop(player);
            Survival.inputs(player).stopAll();
            interrupted = null;
            response = Response.NONE;
        }
    }
}
