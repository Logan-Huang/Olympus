package dev.olympus.smoke;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/**
 * Exact-identity and owner-control cases in an isolated arena, then a real melee exchange. A fed worker takes on a lone
 * husk with bare hands ({@code CombatPlan.bareHanded}), hit or not. A spider in daylight is left alone unless it has just
 * hit, so in STOPPED only the hit from before the resume could make the worker swing. RESUMED has a husk, which the
 * worker must leave alone for as long as the owner has stopped it.
 */
final class DefenseProbe {
    private enum Stage { DEFAULT_OFF, NAMED, STOPPED, RESUMED, ATTACKER }
    private static final int HELD = 36;
    private Stage stage = Stage.DEFAULT_OFF;
    private Mob hostile;
    private float initial;
    private int elapsed;
    private int hit;
    private float damage, left, charge;
    private int blows;

    private boolean stops() { return stage == Stage.STOPPED || stage == Stage.RESUMED; }

    boolean tick(ServerPlayer atlas, Consumer<String> command) {
        check(++elapsed < 55 && atlas.isAlive(), "Defense failed in " + stage + " at " + atlas.position());
        if (elapsed == 1) {
            command.accept("stop");
            if (stage == Stage.NAMED) command.accept("combat Atlas true");
            if (!stops()) command.accept("resume");
        }
        if (elapsed < 12) return false;
        if (elapsed == 12) {
            check(atlas.onGround(), "Expected a level arena");
            hostile = (stage == Stage.STOPPED ? EntityTypes.SPIDER : EntityTypes.HUSK).create(atlas.level(), EntitySpawnReason.EVENT);
            check(hostile != null, "No melee fixture");
            hostile.setNoAi(true);
            hostile.snapTo(atlas.position().add(0, 0, stage == Stage.STOPPED ? 1.6 : 1.25), 180, 0);
            if (stage == Stage.NAMED) hostile.setCustomName(Component.literal("QA.Identity"));
            check(atlas.level().addFreshEntity(hostile) && atlas.hasLineOfSight(hostile), "Not a visible threat");
            initial = left = hostile.getHealth();
            if (stage == Stage.ATTACKER) {
                check(hostile.doHurtTarget(atlas.level(), atlas), "Husk attack rejected");
            } else {
                check(atlas.hurtServer(atlas.level(), atlas.damageSources().mobAttack(hostile), 1),
                        "Fixture damage rejected");
            }
        }
        if (stage == Stage.ATTACKER) {
            if (hit == 0 && hostile.getHealth() < initial) {
                var source = hostile.getLastDamageSource(1);
                check(source != null && source.getDirectEntity() == atlas
                        && atlas.getAttackStrengthScale(0) < 1, "Damage unconfirmed or cooldown bypassed");
                hit = elapsed;
                damage = initial - hostile.getHealth();
            }
            // The fight may go on, but every blow waits for a full charge. A bare fist gains a fifth in a tick.
            if (hostile.getHealth() < left) {
                check(charge >= 0.75, "Blow " + blows + " without a full charge: " + charge);
                blows++;
            }
            left = hostile.getHealth();
            charge = atlas.getAttackStrengthScale(0);
            if (hit == 0 || elapsed - hit < 15) return false;
            hostile.discard();
            command.accept("combat Atlas false");
            LoggerFactory.getLogger("olympus-test").info(
                    "DEFENSE defaultOff=true namedSkipped=true stopHeld=true resumed=true damage={} responseTicks={} blows={}", damage, hit - 12, blows);
            return true;
        }
        if (stage == Stage.RESUMED) {
            // Twenty-four ticks beside a husk that has just hit. Only the owner's word keeps the worker from it.
            if (elapsed <= HELD) check(hostile.getHealth() == initial, "Attacked while stopped");
            if (elapsed == HELD) command.accept("resume");
            if (hostile.getHealth() == initial) return false;
            check(hostile.getLastDamageSource() != null && hostile.getLastDamageSource().getDirectEntity() == atlas,
                    "Damage unconfirmed after resuming");
        } else {
            check(hostile.getHealth() == initial, "Unauthorized attack in " + stage);
            if (stage == Stage.STOPPED && elapsed == 16) command.accept("resume");
            if (elapsed < 30) return false;
        }
        hostile.discard();
        stage = switch (stage) {
            case DEFAULT_OFF -> Stage.NAMED;
            case NAMED -> Stage.STOPPED;
            case STOPPED -> Stage.RESUMED;
            case RESUMED -> Stage.ATTACKER;
            case ATTACKER -> throw new AssertionError();
        };
        elapsed = 0;
        return false;
    }
}
