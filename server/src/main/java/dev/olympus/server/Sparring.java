package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;


/** An explicit, single-touch practice bout. Never chooses a new target or persists authorization. */
final class Sparring implements Skill {
    static final class Round {
        private final ServerPlayer a;
        private final ServerPlayer b;
        private final Vec3 center;
        private final int start;
        private final int aHurt;
        private final int bHurt;
        private boolean closed;
        private String winner;

        Round(EntityPlayerMPFake a, ServerPlayer b) {
            this.a = a;
            this.b = b;
            this.center = a.position().lerp(b.position(), .5);
            this.start = a.level().getServer().getTickCount();
            this.aHurt = a.getLastHurtByMobTimestamp();
            this.bHurt = b.getLastHurtByMobTimestamp();
            if (a == b || !a.onGround() || !b.onGround() || a.distanceToSqr(b) > 36 || !valid() || !a.hasLineOfSight(b))
                throw new IllegalArgumentException("Stand within six blocks, in sight, on safe ground with PvP enabled and at least nine hearts.");
        }

        private boolean valid() {
            return !closed && a.level() == b.level() && a.level().getGameRules().get(GameRules.PVP)
                    && a.canHarmPlayer(b) && b.canHarmPlayer(a) && ready(a) && ready(b);
        }

        private boolean ready(ServerPlayer p) {
            return p.level().getServer().getPlayerList().getPlayer(p.getUUID()) == p
                    && (p instanceof EntityPlayerMPFake || Olympus.canRequest(p))
                    && p.gameMode() == GameType.SURVIVAL && p.isAlive() && !p.isInvisible() && !p.isInvulnerable()
                    && !p.isPassenger() && !p.isInLiquid() && !p.isOnFire() && !p.isFallFlying()
                    && p.getHealth() >= 18 && p.getFoodData().getFoodLevel() > 6 && !p.isShiftKeyDown()
                    && p.position().distanceToSqr(center) < 36 && Protection.permits(p,p.blockPosition())
                    && p.level().getWorldBorder().isWithinBounds(p.getBoundingBox());
        }

        private void score() {
            if (closed) return;
            for (var target : new ServerPlayer[]{a, b}) {
                if (target.getLastHurtByMobTimestamp() == (target == a ? aHurt : bHurt)) continue;
                var attacker = target == a ? b : a;
                var damage = target.getLastDamageSource(1);
                if (damage != null && damage.getDirectEntity() == attacker) winner = attacker.getGameProfile().name();
                closed = true;
                return;
            }
        }
    }

    private final Round round;
    private final ServerPlayer opponent;
    private boolean guarding;
    private boolean jumping;
    private int attempts;
    private int nextTry;
    private String detail = "sparring · ready";
    Sparring(Round round, ServerPlayer opponent) {
        this.round = round;
        this.opponent = opponent;
    }
    @Override public String detail() { return detail; }
    @Override public String skillName() { return "spar"; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        round.score();
        if (round.winner != null) {
            detail = "First hit by " + round.winner;
            return Outcome.SUCCESS;
        }
        var input = Survival.inputs(p);
        input.stopMovement();
        int elapsed = p.level().getServer().getTickCount() - round.start;
        if (!round.valid() || elapsed > 300 || attempts >= 5 || p.containerMenu != p.inventoryMenu
                || !p.hasLineOfSight(opponent) || !p.canAttack(opponent)) return end("Practice stopped");
        input.lookAt(opponent.getBoundingBox().getCenter());
        if (elapsed < 40) return Outcome.RUNNING;
        // Human challenges are empty-hand only on the AI side. Two AI players can train with their own axes.
        boolean human = !(opponent instanceof EntityPlayerMPFake);
        int slot = MeleeDefense.weapon(p, human);
        if (slot < 0) return end("No suitable practice slot");
        if (slot != p.getInventory().getSelectedSlot()) {
            lower(p);
            return Craft.select(p, slot) ? Outcome.RUNNING : end("Cannot ready hand");
        }
        var held = p.getMainHandItem();
        double power = p.getAttributeValue(Attributes.ATTACK_DAMAGE);
        if (power > (human ? 1.01 : 10.01) || human && !held.isEmpty()) return end("Unsafe practice damage");
        double range = p.distanceTo(opponent);
        boolean charged = p.getAttackStrengthScale(0) >= 1 && elapsed >= nextTry;
        if (!charged && range < 3.5 && !jumping && p.getOffhandItem().is(Items.SHIELD) && !opponent.isBlocking()) {
            if (!p.isUsingItem() && !p.getCooldowns().isOnCooldown(p.getOffhandItem())) {
                p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, p.getYRot(), p.getXRot()));
                guarding = p.isUsingItem();
            }
        } else lower(p);
        if (p.isUsingItem() && !guarding) return end("Hands busy");
        var toward = opponent.position().subtract(p.position()).multiply(1,0,1).normalize();
        if (p.onGround() && !jumping && (range > 2.7 || !charged)) {
            var offset = toward.yRot((float) ((p.getId() % 2 == 0 ? 1 : -1) * (range > 2.7 ? .18 : 1.72)));
            if (safeStep(p, offset)) {
                detail = range > 2.7 ? "sparring · closing" : "sparring · circling";
                input.look((float) Math.toDegrees(Math.atan2(-offset.x, offset.z)), p.getXRot()).setForward(1);
                return Outcome.RUNNING;
            }
        }
        if (!charged || guarding || opponent.hurtTime != 0 || p.cannotAttackWithItem(held,0)
                || !p.isWithinAttackRange(held, opponent.getBoundingBox(), 0) || EntityReach.aim(p,opponent) == null)
            return Outcome.RUNNING;
        if (!jumping && !opponent.isBlocking() && p.onGround() && MeleeDefense.canJump(p, opponent)) {
            jumping = true;
            detail = "sparring · timing a critical";
            input.start(ActionType.JUMP, Action.once());
            return Outcome.RUNNING;
        }
        if (!p.onGround() && (p.fallDistance <= 0 || p.getDeltaMovement().y >= 0)) return Outcome.RUNNING;
        jumping = false;
        attempts++;
        nextTry = elapsed + 8;
        detail = opponent.isBlocking() ? "sparring · testing guard" : "sparring · counter";
        p.connection.handleAttack(new ServerboundAttackPacket(opponent.getId()));
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        round.score();
        if (round.winner == null) return Outcome.RUNNING;
        detail = "First hit by " + round.winner;
        return Outcome.SUCCESS;
    }

    private static boolean safeStep(EntityPlayerMPFake p, Vec3 direction) {
        var terrain = new NavigationTerrain(p);
        for (double d : new double[]{.5, 1.25}) {
            var next = BlockPos.containing(p.position().add(direction.scale(d)));
            var ground = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
            if (!ground.usable() || Math.abs(ground.y() - p.getY()) > .05 || !Protection.permits(p,next)) return false;
        }
        return true;
    }
    private Outcome end(String message) { detail = message; return Outcome.FAILED; }
    private void lower(EntityPlayerMPFake p) {
        if (guarding && p.isUsingItem() && !p.isRemoved()) p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        guarding = false;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        round.closed = true;
        lower(p);
        Survival.inputs(p).stopAll();
    }
}
