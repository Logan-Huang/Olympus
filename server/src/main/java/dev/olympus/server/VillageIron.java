package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

/** A separate, deliberate axe attack. Golems remain protected from general melee, sweeps and projectiles. */
final class VillageIron implements Skill {
    private final IronGolem golem;
    private final Claims claims;
    private final Navigator navigator = new Navigator();
    private final Block[] paid = new Block[3];
    private BlockPos base;
    private Pillar pillar;
    private BlockCut cut;
    private VillagePickup pickup;
    private Vec3 drop;
    private int ticks, height, hits, wait, iron, approaches, approachTicks;
    private boolean descending;

    private VillageIron(IronGolem golem, Claims claims) {
        this.golem = golem;
        this.claims = claims;
    }

    // Switching off combat cancels hunts through AgentManager, including an unfinished pillar.
    @Override public String skillName() { return "hunt"; }

    private static boolean eligible(EntityPlayerMPFake p, IronGolem g, Claims claims) {
        return !g.isPlayerCreated() && !g.hasCustomName() && !g.isLeashed() && !g.isPassenger() && !g.isVehicle()
                && !g.isInvulnerable() && !p.isAlliedTo(g) && p.canAttack(g)
                && (g.getTarget() == null || g.getTarget() == p)
                && TradeSight.visible(p, g) && VillageFinds.allowed(p, claims, g.blockPosition());
    }

    private static int axe(EntityPlayerMPFake p, int reserve) {
        int best = -1, most = reserve;
        for (int i = 0; i < 36; i++) {
            var tool = p.getInventory().getItem(i);
            int remaining = tool.getMaxDamage() - tool.getDamageValue();
            if (tool.is(ItemTags.AXES) && FieldTools.usable(tool) && remaining > most) {
                best = i;
                most = remaining;
            }
        }
        return best;
    }

    private static boolean equipped(EntityPlayerMPFake p) {
        if (p.getHealth() < 16 || p.getFoodData().getFoodLevel() < 12 || axe(p, 36) < 0
                || Pillar.blocks(p) < 3 || p.getInventory().getFreeSlot() < 0) return false;
        return Progression.count(p, Items.DIRT) >= 3 || p.getInventory().getNonEquipmentItems().stream()
                .anyMatch(s -> s.is(ItemTags.PICKAXES) && FieldTools.usable(s) && FieldKit.usesLeft(s) > 4);
    }

    static VillageIron plan(EntityPlayerMPFake p, Claims claims) {
        if (!equipped(p)) return null;
        for (var g : TradeSight.nearby(p, IronGolem.class)) {
            if (!eligible(p, g, claims)) continue;
            var job = new VillageIron(g, claims);
            if (claims.reserveAnimal(g.getUUID(), job)) return job;
        }
        return null;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 1200 || !Farm.ready(p) || !VillageFinds.allowed(p, claims, p.blockPosition()))
            return Outcome.FAILED;
        if (pickup != null) return pickup.tick(p);
        if (descending) return down(p);
        if (pillar != null) {
            var result = pillar.tick(p);
            if (height < pillar.placed()) {
                paid[height] = p.level().getBlockState(base.above(height)).getBlock();
                height++;
            }
            if (result == Outcome.RUNNING) return result;
            pillar.stop(p);
            pillar = null;
            if (result != Outcome.SUCCESS) descending = true;
            return Outcome.RUNNING;
        }
        if (base == null) return approach(p);
        if (height != 3 || !base.above(3).equals(p.blockPosition()) || !p.onGround()) return Outcome.FAILED;
        if (++wait > 120 || !eligible(p, golem, claims) || golem.getY() > base.getY() + .1 || p.getHealth() < 14) {
            // Never climb down into an angry golem's arms.
            if (hits > 0 && golem.isAlive()) return Outcome.FAILED;
            descending = true;
            return Outcome.RUNNING;
        }
        int slot = axe(p, 0);
        if (slot < 0) return Outcome.FAILED;
        // Switching away from a pillar block takes a tick to apply the axe's attack attributes.
        if (slot != p.getInventory().getSelectedSlot())
            return Craft.select(p, slot) ? Outcome.RUNNING : Outcome.FAILED;
        var held = p.getMainHandItem();
        if (!held.is(ItemTags.AXES) || p.cannotAttackWithItem(held, 0) || p.getAttackStrengthScale(0) < 1
                || golem.hurtTime > 0 || !p.isWithinAttackRange(held, golem.getBoundingBox(), 0)
                || EntityReach.aim(p, golem, true) == null) return Outcome.RUNNING;
        float hp = golem.getHealth();
        var where = golem.position();
        p.connection.handleAttack(new ServerboundAttackPacket(golem.getId()));
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        var damage = golem.getLastDamageSource(0);
        if (damage == null || damage.getDirectEntity() != p || golem.getHealth() >= hp) return Outcome.RUNNING;
        hits++;
        wait = 0;
        if (!golem.isAlive()) {
            iron = p.getInventory().countItem(Items.IRON_INGOT);
            drop = where;
            descending = true;
            Olympus.LOG.info("event=village_golem agent={} height={} axeHits={}", p.getScoreboardName(), height, hits);
        }
        return Outcome.RUNNING;
    }

    private Outcome approach(EntityPlayerMPFake p) {
        if (++approachTicks > 220 || !eligible(p, golem, claims) || p.getHealth() < 16) return Outcome.FAILED;
        if (p.distanceToSqr(golem) > 2.05 * 2.05) {
            var result = navigator.tick(p, golem.position(), 1.7);
            return result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED ? Outcome.RUNNING : Outcome.FAILED;
        }
        navigator.stop(p);
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > .05) return Outcome.RUNNING;
        base = p.blockPosition().immutable();
        if (p.getY() != base.getY() || Math.abs(golem.getY() - p.getY()) > .1 || !golem.onGround()
                || !Sight.sees(p, base.below())) return Outcome.FAILED;
        for (int y = -1; y < 3; y++) {
            var pos = base.above(y);
            if (!VillageFinds.allowed(p, claims, pos) || !claims.acquire(p, pos, this)) return Outcome.FAILED;
        }
        pillar = Progression.count(p, Items.DIRT) >= 3 ? Pillar.dirt(base, 3) : new Pillar(base, 3);
        return Outcome.RUNNING;
    }

    private Outcome down(EntityPlayerMPFake p) {
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            if (result == Outcome.SUCCESS) height--;
            return result == Outcome.FAILED ? result : Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (!p.blockPosition().equals(base.above(height))) return Outcome.FAILED;
        if (height == 0) {
            if (drop == null) {
                // A passive golem can wander out of reach during the climb. Reposition
                // only after removing the entire pillar and before the first hit.
                if (hits != 0 || wait <= 120 || ++approaches > 2 || !eligible(p, golem, claims)
                        || golem.getTarget() != null || !equipped(p)) return Outcome.FAILED;
                claims.release(this);
                if (!claims.reserveAnimal(golem.getUUID(), this)) return Outcome.FAILED;
                base = null;
                descending = false;
                wait = approachTicks = 0;
                return Outcome.RUNNING;
            }
            pickup = new VillagePickup(claims, drop, Items.IRON_INGOT, iron);
            return Outcome.RUNNING;
        }
        var under = base.above(height - 1);
        if (!VillageFinds.allowed(p, claims, under) || !Sight.sees(p, under)
                || !p.level().getBlockState(under).is(paid[height - 1])) return Outcome.FAILED;
        cut = BlockCut.under(under);
        return Outcome.RUNNING;
    }

    @Override public String detail() {
        if (pickup != null) return "collecting golem iron";
        if (descending) return "taking down the golem pillar";
        if (pillar != null) return pillar.detail();
        return base == null ? "approaching a village golem" : "using an axe from three blocks up";
    }

    @Override public void stop(EntityPlayerMPFake p) {
        navigator.stop(p);
        if (pillar != null) pillar.stop(p);
        if (cut != null) cut.stop(p);
        if (pickup != null) pickup.stop(p);
        claims.release(this);
    }
}
