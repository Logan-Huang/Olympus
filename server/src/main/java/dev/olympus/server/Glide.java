package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Elytra flight to a far destination using only the player's own inputs: jump, the vanilla start-gliding command,
 * the view and plain rockets from the pack. The server's elytra physics moves the body. Terrain comes from sight
 * ({@link SkyView}). The touchdown is a visible flat cell ({@link LandingSite}) reached by a slow final glide,
 * which keeps the sink well under the vanilla fall-distance reset so a landing costs no health.
 */
final class Glide implements Skill {
    static final double MIN_TRIP = 150;
    static final double MAX_TRIP = 2400;
    private static final int MAX_TICKS = 20 * 240;
    /** Look turns at most this fast, like a steady hand on a mouse. */
    private static final float YAW_RATE = FlightPlan.YAW_RATE, PITCH_RATE = FlightPlan.PITCH_RATE;
    private static final Map<UUID, Integer> piloted = new HashMap<>();
    private static final Map<UUID, Glide> landings = new HashMap<>();

    private enum Stage { PREPARE, TAKEOFF, FLYING, ROLLOUT }

    private final BlockPos goal;
    private final SkyView view = new SkyView();
    private LandingSite sites;
    private LandingSite.Site site;
    private FlightPlan.Mode mode;
    private Stage stage = Stage.PREPARE;
    private boolean stepOff, widened, rocketsOut, water;
    private int ticks, airborne, flightTicks, sinceRocket = 100, rockets, goArounds, still, attempts;
    private int boostMin = GlidePhysics.ROCKET_MIN_TICKS;
    private float yaw, pitch;
    private double cruiseTop, launchY;
    private Vec3 launch;
    private float health;
    private boolean hurt;
    private String detail;
    private String reason = "";

    Glide(BlockPos goal) {
        this.goal = goal.immutable();
        this.mode = FlightPlan.Mode.CRUISE;
        this.detail = "flying to " + goal.toShortString();
    }

    /** A forced landing for a glide that lost its pilot, starting from what that pilot had seen. */
    private Glide(EntityPlayerMPFake player, Glide previous, String why) {
        this.goal = previous != null ? previous.goal : player.blockPosition();
        this.mode = FlightPlan.Mode.LAND_NOW;
        this.stage = Stage.FLYING;
        this.reason = why;
        this.detail = "landing: " + why;
        if (previous != null) {
            view.copyFrom(previous.view);
            this.cruiseTop = previous.cruiseTop;
            this.rockets = previous.rockets;
            this.flightTicks = previous.flightTicks;
            this.launch = previous.launch;
            this.health = previous.health;
            // A rocket lit before the stop keeps pushing. The landing must plan with it.
            this.sinceRocket = previous.sinceRocket;
            this.boostMin = previous.boostMin;
            this.rocketsOut = previous.rocketsOut;
        } else {
            this.cruiseTop = player.getY();
            this.launch = player.position();
            this.health = player.getHealth();
        }
        this.yaw = player.getYRot();
        this.pitch = player.getXRot();
    }

    /** Fly when the trip is long, the sky is open and the pack holds wings with time on them. */
    static boolean worthwhile(EntityPlayerMPFake player, Vec3 destination) {
        double distance = destination.subtract(player.position()).horizontalDistance();
        if (distance < MIN_TRIP || distance > MAX_TRIP || !player.onGround() || player.isInLiquid() || player.isOnFire()
                || player.isPassenger() || player.getHealth() <= 10 || player.getFoodData().getFoodLevel() <= 6
                // Overworld only for now: Nether ceilings and the End void are not handled yet.
                || player.level().dimension() != net.minecraft.world.level.Level.OVERWORLD) return false;
        if (!Wings.wearing(player) && Wings.carried(player) < 0) return false;
        int left = Wings.ticksLeft(player, 0);
        // Never set out on wings that would run out before the destination.
        if (left < Math.max(400, FlightPlan.ticksToLand(distance, 30) + 160)) return false;
        var bearing = destination.subtract(player.position()).horizontal().normalize();
        boolean drop = dropAhead(player, bearing) != null;
        if (!drop && Wings.rockets(player) < Math.min(FlightPlan.rocketsFor(distance), 4)) return false;
        return openSky(player, bearing);
    }

    static boolean piloting(EntityPlayerMPFake player) {
        var stamp = piloted.get(player.getUUID());
        return stamp != null && player.level().getServer().getTickCount() - stamp <= 2;
    }

    /**
     * A glide with nobody at the controls: an owner stop, a cancelled order or a finished task in mid-air.
     * Land on the nearest visible flat ground. Returns true while this controls the player's inputs.
     */
    static boolean recover(EntityPlayerMPFake player) {
        var id = player.getUUID();
        if (!player.isAlive() || player.isRemoved()) {
            landings.remove(id);
            return false;
        }
        var landing = landings.get(id);
        // Wings that close in mid-air are opened again by the landing glide below.
        if (!player.isFallFlying() && (landing == null || grounded(player) || player.isInLiquid())) {
            if (landing == null) return false;
            // Brake on the ground before handing the keys back.
            if (grounded(player) && player.getDeltaMovement().horizontalDistance() > 0.05 && landing.still++ < 20) {
                Survival.inputs(player).stopMovement();
                return true;
            }
            // Back into the chestplate, one menu operation per tick.
            if (grounded(player) && !Wings.restore(player) && landing.still++ < 30) return true;
            landings.remove(id);
            Olympus.LOG.info("event=flight_landed agent={} cause={} at={} hurt={} water={}", player.getScoreboardName(),
                    landing.reason, player.blockPosition().toShortString(), landing.hurt, player.isInWater());
            return false;
        }
        if (piloting(player)) return false;
        if (landing == null) {
            landing = new Glide(player, null, "unpiloted glide");
            landings.put(id, landing);
            Olympus.LOG.info("event=flight_recovery agent={} at={}", player.getScoreboardName(), player.blockPosition().toShortString());
        }
        landing.fly(player);
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (!player.isAlive()) return fail("died");
        if (++ticks > MAX_TICKS) return fail("flight timed out");
        return switch (stage) {
            case PREPARE -> prepare(player);
            case TAKEOFF -> takeoff(player);
            case FLYING -> {
                stamp(player);
                yield fly(player);
            }
            case ROLLOUT -> rollout(player);
        };
    }

    private Outcome prepare(EntityPlayerMPFake player) {
        if (!player.onGround() || player.isInLiquid()) return fail("not standing on dry ground");
        if (!Wings.wearing(player)) {
            if (!Wings.wear(player)) return fail("couldn't put on the elytra");
            return Outcome.RUNNING;
        }
        var bearing = Vec3.atBottomCenterOf(goal).subtract(player.position()).horizontal().normalize();
        yaw = GlidePhysics.yaw(bearing.x, bearing.z);
        var edge = dropAhead(player, bearing);
        stepOff = edge != null;
        if (!stepOff) {
            if (Wings.rockets(player) == 0) return fail("no rockets for a takeoff from level ground");
            if (!Wings.holdRockets(player)) return fail("couldn't hold rockets");
            if (!openSky(player, bearing)) return fail("no open sky to take off");
        } else if (Wings.rockets(player) > 0) Wings.holdRockets(player);
        launch = player.position();
        launchY = player.getY();
        health = player.getHealth();
        cruiseTop = Math.max(goal.getY(), launchY) + FlightPlan.CRUISE_CLEARANCE;
        pitch = stepOff ? 35 : -20;
        Survival.inputs(player).stopMovement().look(yaw, pitch);
        player.setYHeadRot(yaw);
        stage = Stage.TAKEOFF;
        airborne = 0;
        Olympus.LOG.info("event=flight_start agent={} from={} to={} distance={} rockets={} elytraTicks={} launch={}",
                player.getScoreboardName(), player.blockPosition().toShortString(), goal.toShortString(),
                (int) Vec3.atBottomCenterOf(goal).distanceTo(player.position()), Wings.rockets(player),
                Wings.ticksLeft(player, 0), stepOff ? "edge" : "rocket");
        return Outcome.RUNNING;
    }

    private Outcome takeoff(EntityPlayerMPFake player) {
        var inputs = Survival.inputs(player);
        if (player.isInLiquid() || player.isOnFire()) return fail("takeoff interrupted");
        if (player.isFallFlying()) {
            stage = Stage.FLYING;
            stamp(player);
            if (!stepOff && Wings.rockets(player) > 0) {
                pitch = -55;
                inputs.look(yaw, pitch);
                fire(player);
            }
            return Outcome.RUNNING;
        }
        if (player.onGround()) {
            if (airborne > 0 && !stepOff) {
                if (++attempts > 3) return fail("couldn't get airborne");
                airborne = 0;
            }
            if (stepOff) {
                // Walk off the verified edge. Look down at the drop like a player picking the line.
                if (++airborne > 60) return fail("couldn't reach the edge");
                inputs.look(yaw, pitch).setStrafing(0).setForward(1);
                player.setYHeadRot(yaw);
                return Outcome.RUNNING;
            }
            inputs.stopMovement().look(yaw, pitch);
            inputs.start(ActionType.JUMP, Action.once());
            airborne = 1;
            return Outcome.RUNNING;
        }
        inputs.stopMovement();
        // Open the wings once clear of the ground: at the top of a jump, or after the first metre of a step-off.
        if (!stepOff || player.getY() < launchY - 0.6 || player.getDeltaMovement().y < -0.25) {
            player.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(player,
                    ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            if (player.isFallFlying()) return takeoff(player);
        }
        if (++airborne > 40) return fail("wings didn't open");
        return Outcome.RUNNING;
    }

    private Outcome fly(EntityPlayerMPFake player) {
        flightTicks++;
        sinceRocket++;
        if (player.hurtTime > 0 && player.getHealth() < health) hurt = true;
        if (!player.isFallFlying()) {
            if (grounded(player) || player.isInWater()) {
                water = player.isInWater();
                stage = Stage.ROLLOUT;
                Survival.inputs(player).stopMovement();
                return Outcome.RUNNING;
            }
            // Brushing a block can close the wings. Open them again before the fall builds up.
            if (Wings.wearing(player)) player.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(player,
                    ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            return Outcome.RUNNING;
        }
        var position = player.position();
        var velocity = player.getDeltaMovement();
        float heading = velocity.horizontalDistanceSqr() > 1e-4 ? GlidePhysics.yaw(velocity.x, velocity.z) : player.getYRot();
        view.observe(player, heading, velocity);
        double toGoal = Vec3.atBottomCenterOf(goal).subtract(position).horizontalDistance();
        int left = Wings.ticksLeft(player, flightTicks);
        if (mode == FlightPlan.Mode.CRUISE && FlightPlan.landEarly(left, toGoal, position.y - goal.getY())) {
            divert(player, "elytra durability " + left + " ticks");
        }
        chooseSite(player, position, velocity, toGoal);
        Vec3 aim = site != null ? site.point() : sites != null ? Vec3.atBottomCenterOf(sites.anchor()) : Vec3.atBottomCenterOf(goal);
        double aimY = site != null ? site.top() : aim.y;
        double d = aim.subtract(position).horizontalDistance();
        // Below about three blocks over the pad the touchdown is committed: going around that low is the bigger risk.
        boolean committed = site != null && d < 4 && position.y - site.top() < 3;
        if (site != null && d < 48 && !committed && (flightTicks & 1) == 0 && !sites.valid(player, view, site)) {
            goAround(player, d);
            aim = sites == null ? Vec3.atBottomCenterOf(goal) : Vec3.atBottomCenterOf(sites.anchor());
            aimY = aim.y;
        }
        float bearing = GlidePhysics.yaw(aim.x - position.x, aim.z - position.z);
        boolean landing = site != null;
        var state = new GlidePhysics.State(position.x, position.y, position.z, velocity.x, velocity.y, velocity.z, player.fallDistance);
        // Light the next rocket once the last one's guaranteed burn is over.
        boolean ready = !rocketsOut && sinceRocket > boostMin && Wings.rockets(player) > 0;
        var situation = new FlightPlan.Situation(state, yaw, pitch, aim.x, landing ? aimY : aimY + 6, aim.z, Math.max(cruiseTop, aimY + 12),
                Math.max(0, boostMin - sinceRocket), ready, mode);
        // Without a chosen touchdown the aim point sits above the ground, so every contact counts as a strike.
        var choice = FlightPlan.choose(situation, view, bearing, bearing + 30, bearing - 30, bearing + 60, bearing - 60,
                bearing + 100, bearing - 100);
        float targetPitch = choice.pitch();
        boolean rocket = choice.rocket();
        // Last line of defence: a wall straight ahead within about ten ticks of flight. The ground of the final
        // approach is not a wall; the planner already flies over seen terrain. The hit also joins the view.
        var eye = player.getEyePosition();
        double reach = velocity.length() * 10 + 3;
        if (velocity.lengthSqr() > 0.01) {
            var hit = view.cast(player, eye, eye.add(velocity.normalize().scale(reach)));
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getDirection().getAxis().isHorizontal()
                    && (site == null || hit.getLocation().distanceTo(site.point()) > 2.5)) {
                targetPitch = Math.min(targetPitch, -40);
                rocket = rocket || ready && velocity.horizontalDistance() < 0.9;
                if ((flightTicks % 20) == 0) Olympus.LOG.info("event=flight_avoid agent={} at={} obstacle={}",
                        player.getScoreboardName(), player.blockPosition().toShortString(), hit.getBlockPos().toShortString());
            }
        }
        yaw = Heading.turn(yaw, choice.yaw(), YAW_RATE);
        pitch = Math.clamp(pitch + Math.clamp(targetPitch - pitch, -PITCH_RATE, PITCH_RATE), -89, 89);
        Survival.inputs(player).stopMovement().look(yaw, pitch);
        player.setYHeadRot(yaw);
        if (rocket && ready) fire(player);
        if (flightTicks % 40 == 0) {
            Olympus.LOG.info(String.format(Locale.ROOT,
                    "event=flight agent=%s mode=%s at=%s speed=%.2f sink=%.2f to=%.0f site=%s rockets=%d elytraTicks=%d rays=%d",
                    player.getScoreboardName(), mode, player.blockPosition().toShortString(), velocity.horizontalDistance(),
                    velocity.y, d, site == null ? "none" : site.feet().toShortString(), rockets, left, view.rays()));
        }
        detail = String.format(Locale.ROOT, "%s, %.0f blocks to go", mode == FlightPlan.Mode.CRUISE
                ? "flying to " + goal.toShortString() : "landing: " + reason, d);
        return Outcome.RUNNING;
    }

    private void chooseSite(EntityPlayerMPFake player, Vec3 position, Vec3 velocity, double toGoal) {
        if (mode == FlightPlan.Mode.LAND_NOW) {
            if (sites == null || sites.exhausted()) {
                // Pick ground ahead at a shallow glide from this height, so the descent never needs a steep dive.
                // The sight range caps how far ahead that can be.
                double ground = view.top(player.getBlockX(), player.getBlockZ());
                double height = Double.isNaN(ground) ? 20 : position.y - ground;
                double reach = Math.clamp(height * 3, 14, 64);
                var ahead = velocity.horizontalDistanceSqr() < 1e-4 ? Vec3.directionFromRotation(0, yaw)
                        : velocity.horizontal().normalize();
                var point = position.add(ahead.scale(reach));
                double top = view.top((int) Math.floor(point.x), (int) Math.floor(point.z));
                int y = (int) Math.floor(Double.isNaN(top) ? (Double.isNaN(ground) ? position.y - 20 : ground) : top);
                sites = LandingSite.ahead(BlockPos.containing(point.x, y + 0.01, point.z));
                site = null;
            }
        } else if (sites == null && toGoal < 112) {
            sites = new LandingSite(goal, 6);
        } else if (sites != null && sites.exhausted() && !widened) {
            widened = true;
            sites = new LandingSite(goal, 14);
        } else if (sites != null && sites.exhausted() && site == null) {
            var wet = sites.fallback();
            if (wet != null) site = wet;
            else divert(player, "no visible landing near the destination");
        }
        if (sites != null && site == null) {
            var found = sites.search(player, view);
            if (found != null) {
                site = found;
                Olympus.LOG.info("event=flight_site agent={} site={} kind={} from={}", player.getScoreboardName(),
                        site.feet().toShortString(), site.kind(), player.blockPosition().toShortString());
            }
        } else if (sites != null && mode == FlightPlan.Mode.CRUISE && toGoal < 56 && toGoal > 12 && !sites.rechecked()) {
            // Closing in, a cell nearer the destination may show its top face now.
            var better = sites.closer(player, view);
            if (better != null) {
                site = better;
                Olympus.LOG.info("event=flight_site agent={} site={} kind=closer from={}", player.getScoreboardName(),
                        site.feet().toShortString(), player.blockPosition().toShortString());
            }
        }
    }

    private void divert(EntityPlayerMPFake player, String why) {
        if (mode == FlightPlan.Mode.LAND_NOW) return;
        mode = FlightPlan.Mode.LAND_NOW;
        reason = why;
        sites = null;
        site = null;
        Olympus.LOG.info("event=flight_divert agent={} at={} cause={}", player.getScoreboardName(),
                player.blockPosition().toShortString(), why);
    }

    private void goAround(EntityPlayerMPFake player, double distance) {
        Olympus.LOG.info("event=flight_go_around agent={} site={} distance={} attempt={}", player.getScoreboardName(),
                site.feet().toShortString(), (int) distance, goArounds + 1);
        sites.refuse(site);
        site = null;
        if (++goArounds > 3) divert(player, "landing sites kept closing");
    }

    private void fire(EntityPlayerMPFake player) {
        if (!Wings.holdRockets(player)) {
            rocketsOut = true;
            return;
        }
        int burn = GlidePhysics.rocketMinTicks(Wings.flight(player.getMainHandItem()));
        int before = Wings.rockets(player);
        player.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, player.getYRot(), player.getXRot()));
        if (Wings.rockets(player) < before) {
            rockets++;
            sinceRocket = 0;
            boostMin = burn;
        } else rocketsOut = true;
    }

    private Outcome rollout(EntityPlayerMPFake player) {
        piloted.remove(player.getUUID());
        Survival.inputs(player).stopMovement();
        if (!water && player.getDeltaMovement().horizontalDistance() > 0.04 && ++still < 30) return Outcome.RUNNING;
        if (!water && grounded(player) && !Wings.restore(player) && still < 40) {
            still++;
            return Outcome.RUNNING;
        }
        double miss = Vec3.atBottomCenterOf(goal).subtract(player.position()).horizontalDistance();
        double travelled = launch == null ? 0 : launch.subtract(player.position()).horizontalDistance();
        hurt |= player.getHealth() < health;
        detail = String.format(Locale.ROOT, "landed %.1f blocks from %s after %d ticks, %d rockets%s%s", miss,
                goal.toShortString(), flightTicks, rockets, water ? ", in water" : "", hurt ? ", hurt" : "");
        Olympus.LOG.info(String.format(Locale.ROOT,
                "event=flight_end agent=%s mode=%s at=%s miss=%.1f travelled=%.0f ticks=%d rockets=%d speed=%.2f hurt=%b health=%.1f water=%b goArounds=%d cause=%s",
                player.getScoreboardName(), mode, player.blockPosition().toShortString(), miss, travelled, flightTicks,
                rockets, flightTicks == 0 ? 0 : travelled / flightTicks, hurt, player.getHealth(), water, goArounds,
                reason.isEmpty() ? "arrived" : reason));
        return mode == FlightPlan.Mode.CRUISE || grounded(player) || water ? Outcome.SUCCESS : Outcome.FAILED;
    }

    boolean landedInWater() { return water; }
    boolean diverted() { return mode == FlightPlan.Mode.LAND_NOW; }
    int rocketsUsed() { return rockets; }

    private Outcome fail(String why) {
        detail = "flight stopped: " + why;
        return Outcome.FAILED;
    }

    /**
     * Feet on something solid. Right after a glide sets down the body can rest on the ground before the on-ground
     * flag follows, and a fresh start-gliding command in that window lifts the wings again.
     */
    static boolean grounded(EntityPlayerMPFake player) {
        return player.onGround() || player.getDeltaMovement().y <= 0.01
                && !player.level().noCollision(player, player.getBoundingBox().move(0, -0.06, 0));
    }

    private static void stamp(EntityPlayerMPFake player) {
        piloted.put(player.getUUID(), player.level().getServer().getTickCount());
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake player) {
        piloted.remove(player.getUUID());
        if (player.isFallFlying() && player.isAlive()) {
            // Never leave a body gliding with nobody at the controls. Land on the nearest visible ground.
            var landing = new Glide(player, this, "stopped in flight");
            landings.put(player.getUUID(), landing);
            Olympus.LOG.info("event=flight_recovery agent={} at={} cause=stop", player.getScoreboardName(),
                    player.blockPosition().toShortString());
            return;
        }
        if (stage == Stage.TAKEOFF) Survival.inputs(player).stopMovement();
    }

    /**
     * A visible drop of at least twelve blocks no more than about three blocks ahead along the bearing, for a
     * takeoff without rockets. Look down past the edge at a few angles, as a player at a cliff top would.
     */
    static Vec3 dropAhead(EntityPlayerMPFake player, Vec3 bearing) {
        if (!player.onGround() || bearing.lengthSqr() < 0.5) return null;
        var eye = player.getEyePosition();
        var feet = player.position();
        var flat = bearing.horizontal().normalize();
        for (double angle : new double[]{55, 38, 27}) {
            double rad = Math.toRadians(angle);
            var look = flat.scale(Math.cos(rad)).add(0, -Math.sin(rad), 0);
            var hit = SkyView.clip(player, eye, eye.add(look.scale(64)));
            if (hit == null) return null;
            double bottom = hit.getType() == HitResult.Type.BLOCK ? hit.getLocation().y : eye.y + look.y * 64;
            if (feet.y - bottom < 12) continue;
            // The ray passed the edge before it fell below the feet: the edge is no farther than that.
            double edge = (eye.y - feet.y) / Math.tan(rad);
            var lip = feet.add(flat.scale(edge + 0.6));
            if (Protection.blocked(player.level(), BlockPos.containing(lip.x, feet.y - 0.5, lip.z))) return null;
            for (double height : new double[]{0.4, 1.4}) {
                var air = SkyView.clip(player, eye, lip.add(0, height, 0));
                if (air == null || air.getType() != HitResult.Type.MISS) return null;
            }
            return lip;
        }
        return null;
    }

    /** Nothing overhead and a clear climb-out along the bearing. */
    static boolean openSky(EntityPlayerMPFake player, Vec3 bearing) {
        var eye = player.getEyePosition();
        var up = SkyView.clip(player, eye, eye.add(0, 12, 0));
        if (up == null || up.getType() != HitResult.Type.MISS) return false;
        var climb = bearing.normalize().scale(Math.cos(Math.toRadians(50))).add(0, Math.sin(Math.toRadians(50)), 0);
        var out = SkyView.clip(player, eye, eye.add(climb.scale(24)));
        return out != null && out.getType() == HitResult.Type.MISS;
    }
}
