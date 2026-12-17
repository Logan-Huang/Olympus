package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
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
    private enum Response { NONE, SURFACE, ESCAPE_FIRE, SUFFOCATING, DEFEND, RETREAT, EAT, RECOVER }
    private static final Set<Item> FOOD = Set.of(Items.BREAD, Items.APPLE, Items.BAKED_POTATO, Items.CARROT,
            Items.COOKED_CHICKEN, Items.COOKED_COD, Items.COOKED_MUTTON, Items.COOKED_PORKCHOP, Items.COOKED_RABBIT,
            Items.COOKED_SALMON, Items.COOKED_BEEF, Items.MELON_SLICE, Items.BEETROOT);
    private static final EntityTypeTest<Entity, Mob> MOBS = EntityTypeTest.forClass(Mob.class);
    private final Map<Agent, State> states = new HashMap<>();
    private final Set<Agent> enabled = new HashSet<>();

    void setCombat(Agent agent, boolean allow) {
        if (allow) enabled.add(agent);
        else enabled.remove(agent);
    }

    boolean combat(Agent agent) {
        return enabled.contains(agent);
    }

    String state(Agent agent) {
        var state = states.get(agent);
        return state == null || state.response == Response.NONE ? "" : "survival " + state.response;
    }

    void stop(Agent agent, EntityPlayerMPFake player) {
        var state = states.remove(agent);
        if (state != null) state.release(player);
    }

    boolean tick(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
        if (player.isPassenger() || player.isSleeping() || Protection.blocked(player.level(), player.blockPosition())) {
            stop(agent, player);
            return false;
        }
        try {
            var previous = states.get(agent);
            if (previous != null && previous.level != player.level()) stop(agent, player);
            return states.computeIfAbsent(agent, ignored -> new State(player)).tick(agent, player, tasks, combat(agent));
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
        private final ThreatMemory danger = new ThreatMemory();
        private final EmergencyExit exit = new EmergencyExit();
        private final Navigator navigator = new Navigator();
        private Response response = Response.NONE;
        private int now;
        private int started;
        private java.util.UUID interrupted;
        private int nextMeal;
        private int nextRetreat;
        private Item food;
        private int count;
        private int hunger;
        private boolean using;
        private AABB flame;

        State(EntityPlayerMPFake player) {
            level = player.level();
            defense = new MeleeDefense(player);
        }

        boolean tick(Agent agent, EntityPlayerMPFake player, Tasks tasks, boolean combat) {
            now++;
            if (player.isInWall()) {
                takeOver(Response.SUFFOCATING, agent, player, tasks);
                exit.trapped(player, now);
                return true;
            }
            if (player.getInBlockState().is(BlockTags.FIRE)) flame = new AABB(player.blockPosition());
            if (flame != null && !player.getBoundingBox().intersects(flame)) flame = null;
            if (player.isInWater() || player.isInLava() || player.isOnFire() || flame != null) {
                boolean liquid = player.isInWater() || player.isInLava();
                takeOver(liquid ? Response.SURFACE : Response.ESCAPE_FIRE, agent, player, tasks);
                exit.escape(player, liquid);
                return true;
            }

            exit.remember(player, now);
            if (now % 4 == 1 || (player.hurtTime > 0 && player.hurtTime == player.hurtDuration)) observeDanger(player);
            var attacker = defense.attacker(player, combat);
            if (attacker != null) {
                takeOver(Response.DEFEND, agent, player, tasks);
                danger.observe(now, attacker.getX(), attacker.getZ());
                var result = defense.counter(player, attacker);
                if (result == MeleeDefense.Result.WAIT) return true;
                Olympus.LOG.info("event=defense agent={} outcome={}", agent.alias(), result);
                if (result == MeleeDefense.Result.HIT) return true;
            }
            var route = danger.escape(now, player.getX(), player.getZ(), player.getHealth());
            if (route != null) {
                takeOver(Response.RETREAT, agent, player, tasks);
                retreat(player, route);
                return true;
            }
            if (response == Response.EAT) {
                if (player.isUsingItem() && player.getUseItem().is(food) && now - started <= 50) return true;
                boolean ate = player.getInventory().countItem(food) < count && player.getFoodData().getFoodLevel() > hunger;
                Olympus.LOG.info("event=meal agent={} consumed={}", agent.alias(), ate);
                nextMeal = now + (ate ? 5 : 40);
                release(player);
            }
            boolean critical = player.getHealth() <= 6 || player.getFoodData().getFoodLevel() == 0;
            int level = player.getFoodData().getFoodLevel();
            if (now >= nextMeal && (level <= 16 || (level < 18 && player.getHealth() < player.getMaxHealth()))
                    && (!tasks.busy(agent) || critical || level <= 6)) {
                nextMeal = now + 20;
                if (eat(agent, player, tasks)) return true;
            }
            if (critical) {
                takeOver(Response.RECOVER, agent, player, tasks);
                return true;
            }
            release(player);
            return false;
        }

        private void takeOver(Response next, Agent agent, EntityPlayerMPFake player, Tasks tasks) {
            if (response == next) {
                if (!tasks.busy(agent)) return;
                if (tasks.current(agent, interrupted) && now - started < 400) return;
                // A replacement job or a prolonged fight loses the right to resume.
                release(player);
                tasks.cancel(agent, player);
            } else {
                release(player);
                if (next == Response.RETREAT) interrupted = tasks.yieldForRetreat(agent, player);
                if (interrupted == null) tasks.cancel(agent, player);
            }
            response = next;
            started = now;
            Olympus.LOG.info("event=survival agent={} response={}", agent.alias(), next);
        }

        private void observeDanger(EntityPlayerMPFake player) {
            double range = ThreatMemory.alertRange(player.getHealth());
            var candidates = new ArrayList<Mob>();
            // Limit both the candidate list and the number of visibility rays, even in a mob farm.
            player.level().getEntities(MOBS, player.getBoundingBox().inflate(range),
                    mob -> mob instanceof Enemy, candidates, 12);
            double best = range * range;
            for (var mob : candidates) {
                double distance = player.distanceToSqr(mob);
                if (distance > best || !mob.isAlive() || mob.isInvisibleTo(player)
                        || !NavigationTerrain.loaded(player.level(), player.blockPosition(), mob.blockPosition())
                        || !player.hasLineOfSight(mob)) continue;
                danger.observe(now, mob.getX(), mob.getZ());
                best = distance;
            }
        }

        private void retreat(EntityPlayerMPFake player, ThreatMemory.Escape route) {
            var goal = new Vec3(route.x(), player.getY(), route.z());
            if (now >= nextRetreat) {
                stopUse(player);
                if (navigator.retreat(player, goal) == Navigator.Result.WALKING) return;
                navigator.stop(player);
                nextRetreat = now + 10;
            }
            // If the way out is blocked, face the last observed threat and use an equipped shield.
            var hand = player.getOffhandItem().is(Items.SHIELD) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            if (!player.getItemInHand(hand).is(Items.SHIELD)) return;
            Navigator.steer(player, player.position().subtract(goal), false);
            if (!player.isUsingItem()) use(player, hand);
        }

        private boolean eat(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
            var inventory = player.getInventory();
            for (int slot = 0; slot < Inventory.INVENTORY_SIZE; ++slot) {
                var stack = inventory.getItem(slot);
                if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty() || !FOOD.contains(stack.getItem())) continue;
                food = stack.getItem();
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
            if (response == Response.NONE) return;
            stopUse(player);
            navigator.stop(player);
            Survival.inputs(player).stopAll();
            interrupted = null;
            response = Response.NONE;
        }
    }
}
