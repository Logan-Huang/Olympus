package dev.olympus.smoke;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Exact-identity and owner-control cases in an isolated arena, then a real melee exchange. */
final class DefenseProbe {
    private enum Stage { DEFAULT_OFF, NAMED, STOPPED, ATTACKER }
    private Stage stage = Stage.DEFAULT_OFF;
    private Mob hostile;
    private float initial;
    private int elapsed;
    private int hit;
    private float damage;

    boolean tick(ServerPlayer atlas, Consumer<String> command) {
        check(++elapsed < 55 && atlas.isAlive(), "Defense failed in " + stage + " at " + atlas.position());
        if (elapsed == 1) {
            command.accept("stop");
            if (stage == Stage.NAMED) command.accept("combat Atlas true");
            if (stage != Stage.STOPPED) command.accept("resume");
        }
        if (elapsed < 12) return false;
        if (elapsed == 12) {
            check(atlas.onGround(), "Expected a level arena");
            hostile = EntityTypes.HUSK.create(atlas.level(), EntitySpawnReason.EVENT);
            check(hostile != null, "No melee fixture");
            hostile.setNoAi(true);
            hostile.snapTo(atlas.position().add(0, 0, 1.25), 180, 0);
            if (stage == Stage.NAMED) hostile.setCustomName(Component.literal("QA.Identity"));
            check(atlas.level().addFreshEntity(hostile) && atlas.hasLineOfSight(hostile), "Not a visible threat");
            initial = hostile.getHealth();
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
            if (hit == 0 || elapsed - hit < 15) return false;
            check(initial - hostile.getHealth() == damage, "Repeated attack on the same injury");
            hostile.discard();
            command.accept("combat Atlas false");
            LoggerFactory.getLogger("olympus-test").info(
                    "DEFENSE defaultOff=true namedSkipped=true stopHeld=true damage={} responseTicks={}", damage, hit - 12);
            return true;
        }
        check(hostile.getHealth() == initial, "Unauthorized attack in " + stage);
        if (stage == Stage.STOPPED && elapsed == 16) command.accept("resume");
        if (elapsed < 30) return false;
        hostile.discard();
        stage = switch (stage) {
            case DEFAULT_OFF -> Stage.NAMED;
            case NAMED -> Stage.STOPPED;
            case STOPPED -> Stage.ATTACKER;
            case ATTACKER -> throw new AssertionError();
        };
        elapsed = 0;
        return false;
    }
}
