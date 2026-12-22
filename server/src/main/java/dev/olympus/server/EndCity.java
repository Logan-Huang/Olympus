package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.ShulkerBullet;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Raid a visible End ship from the outer islands. Gather End stone, find the ship by sight, cross the void
 * one owned block at a time, cut a two-block breach into the hold beside the elytra, fight the hold's
 * shulker, knock the elytra and its frame down, loot both chests and walk the same cells back to the
 * arrival point. Every move is an ordinary input; nothing is read that the agent could not see.
 */
final class EndCity implements Skill {
    static final int BLOCK_QUOTA = 40;
    static final int BLOCK_MINIMUM = 16;
    static final int RETREAT_HEALTH = 8;
    /** Eye to face distance for a cut without stepping; inside the survival block interaction range. */
    private static final double REACH = 4.2;
    private static final int LIMIT = 36000;

    enum Stage { CHECK, GATHER, SCAN, CLOSER, APPROACH, BREACH, ENTER, FIGHT, FRAME, PICKUP, LOOT, RETURN, DONE }

    private final EndTrail trail = new EndTrail();
    private final EndSight sight = new EndSight();
    private final Map<String, Integer> before = new HashMap<>();
    private Stage stage = Stage.CHECK;
    private Skill sub;
    private EndSight.ShipPlan plan;
    private List<EndTrail.Point> way;
    private int wayIndex;
    private int ticks, stageTicks, sweeps, closer, regathers, risen;
    private int quarryCursor;
    private int passes;
    private BlockPos quarryTarget;
    private java.util.UUID dropTarget;
    private final java.util.Set<java.util.UUID> ignoredDrops = new java.util.HashSet<>();
    private final java.util.Set<BlockPos> skipped = new java.util.HashSet<>();
    private List<int[]> quarryOffsets;
    private float lastHealth = -1;
    private double damage;
    private final Map<String, Double> hurt = new java.util.TreeMap<>();
    private boolean guarding;
    private Stage afterFight = Stage.FRAME;
    private int skippedShulkers;
    private int frameHits;
    private java.util.UUID frameId;
    private int chestIndex;
    private int looted;
    private String failure;
    private String detail = "preparing for the End city";
    private String report = "";

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        ticks++;
        stageTicks++;
        if (lastHealth >= 0 && player.getHealth() < lastHealth) {
            damage += lastHealth - player.getHealth();
            hurt.merge(stage.name().toLowerCase(java.util.Locale.ROOT), (double) (lastHealth - player.getHealth()), Double::sum);
        }
        lastHealth = player.getHealth();
        if (ticks > LIMIT) return finish(player, "out of time");
        if (player.level().dimension() != Level.END) return fail(player, "not in the End");
        if (stage != Stage.RETURN && stage != Stage.DONE && stage != Stage.CHECK && player.getHealth() <= RETREAT_HEALTH) {
            failure = "retreating at low health";
            beginReturn(player);
        }
        if (player.hasEffect(net.minecraft.world.effect.MobEffects.LEVITATION) && stage != Stage.DONE) {
            // Hover over the last cell stood on, under the hull where possible, and land back on it.
            if (sub != null && !(sub instanceof EndMove)) {
                sub.stop(player);
                sub = null;
            }
            if (sub instanceof EndMove move) {
                move.tick(player);
                return Outcome.RUNNING;
            }
            var last = trail.last();
            EndMove.hold(player, last == null ? player.blockPosition() : EndView.block(last));
            detail = "levitating; holding over my last block";
            return Outcome.RUNNING;
        }
        return switch (stage) {
            case CHECK -> check(player);
            case GATHER -> gather(player);
            case SCAN -> scan(player);
            case CLOSER -> follow(player, Stage.SCAN);
            case APPROACH -> approach(player);
            case BREACH -> breach(player);
            case ENTER -> enter(player);
            case FIGHT -> fight(player);
            case FRAME -> frame(player);
            case PICKUP -> pickup(player);
            case LOOT -> loot(player);
            case RETURN -> back(player);
            case DONE -> Outcome.SUCCESS;
        };
    }

    /** The End jobs that guard themselves: generic fight and retreat movement is not void-safe there. */
    static boolean guarded(String skill, EntityPlayerMPFake player) {
        return player.level().dimension() == Level.END
                && (skill.equals("endcity") || skill.equals("gatewayuse") || skill.equals("endexit")
                    || skill.equals("dragoncrystals"));
    }

    // ---- Stages ----

    private Outcome check(EntityPlayerMPFake player) {
        if (!player.onGround()) return Outcome.RUNNING;
        if (!player.level().getEntitiesOfClass(EnderDragon.class, player.getBoundingBox().inflate(160),
                d -> d.isAlive()).isEmpty()) return fail(player, "the dragon is still alive here");
        if (!hasPickaxe(player)) return fail(player, "need a pickaxe to cut End stone");
        if (player.getHealth() <= 12) return fail(player, "too hurt to cross the void");
        for (var stack : player.getInventory().getNonEquipmentItems())
            if (!stack.isEmpty()) before.merge(id(stack.getItem()), stack.getCount(), Integer::sum);
        trail.arrive(EndView.point(player.blockPosition()));
        Olympus.LOG.info("event=end_city stage=start agent={} at={} blocks={}", player.getScoreboardName(),
                player.blockPosition().toShortString(), EndCut.blocks(player));
        return next(EndCut.blocks(player) >= BLOCK_QUOTA ? Stage.SCAN : Stage.GATHER, "gathering End stone to bridge with");
    }

    /**
     * Cut End stone standing proud of the island: anything within reach from where the agent stands, else
     * from a cell beside the nearest seen block. Loose drops are walked over before the next cut.
     */
    private Outcome gather(EntityPlayerMPFake player) {
        if (sub != null) {
            var result = sub.tick(player);
            if (result == Outcome.RUNNING) return result;
            sub.stop(player);
            boolean cutting = sub instanceof EndCut;
            sub = null;
            if (result == Outcome.FAILED && quarryTarget != null) skipped.add(quarryTarget);
            if (result == Outcome.FAILED && dropTarget != null) ignoredDrops.add(dropTarget);
            if (result == Outcome.SUCCESS && cutting) passes = 0;
            quarryTarget = null;
            dropTarget = null;
            quarryCursor = 0;
            return Outcome.RUNNING;
        }
        int have = EndCut.blocks(player);
        if (have >= BLOCK_QUOTA || stageTicks > 6000) return quarryDone(player, have);
        if (!player.onGround()) return Outcome.RUNNING;
        var view = new EndView(player, trail);
        var here = player.blockPosition();
        if (quarryCursor == 0 && collectDrop(player, view)) return Outcome.RUNNING;
        if (quarryOffsets == null) quarryOffsets = offsets();
        var eye = player.getEyePosition();
        // Only stone standing proud of the island the agent arrived on, never what it stands on.
        int floorY = trail.arrival() == null ? here.getY() : trail.arrival().y();
        var feet = player.getBoundingBox();
        for (int checked = 0; checked < 16 && quarryCursor < quarryOffsets.size(); checked++) {
            var o = quarryOffsets.get(quarryCursor++);
            var pos = here.offset(o[0], o[1], o[2]);
            if (pos.getY() < floorY || pos.getY() < here.getY()
                    && feet.minX < pos.getX() + 1 && feet.maxX > pos.getX() && feet.minZ < pos.getZ() + 1 && feet.maxZ > pos.getZ())
                continue;
            if (skipped.contains(pos) || !player.level().getBlockState(pos).is(Blocks.END_STONE)
                    || trail.own(EndView.point(pos)) || !Protection.permits(player, pos)
                    || view.at(pos.getX(), pos.getY(), pos.getZ()) != VoidSafety.Cell.SOLID) continue;
            quarryTarget = pos;
            detail = "quarrying End stone (" + have + "/" + BLOCK_QUOTA + ")";
            var face = EndCut.face(pos, eye);
            if (face.distanceTo(eye) <= REACH) {
                sub = new EndCut(pos, face);
                return Outcome.RUNNING;
            }
            var stand = stance(view, pos, here, floorY);
            if (stand == null) continue;
            sub = new EndMove(trail, stand, false, 24);
            return Outcome.RUNNING;
        }
        if (quarryCursor >= quarryOffsets.size()) {
            // A block missed from one cell may be reachable from the next; retry a bounded number of passes.
            quarryCursor = 0;
            skipped.clear();
            ignoredDrops.clear();
            if (++passes > 2) return quarryDone(player, have);
        }
        return Outcome.RUNNING;
    }

    /** Walk over a loose End stone drop that lies out of pickup range on a seen floor. */
    private boolean collectDrop(EntityPlayerMPFake player, EndView view) {
        var drops = player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(6, 2, 6),
                item -> item.isAlive() && item.onGround() && item.getItem().is(Items.END_STONE)
                        && !ignoredDrops.contains(item.getUUID()));
        ItemEntity nearest = null;
        for (var item : drops) {
            double flat = EndMove.horizontal(player.position(), item.position());
            if (flat < 1.1 && Math.abs(item.getY() - player.getY()) < 1) continue;
            if (nearest == null || player.distanceToSqr(item) < player.distanceToSqr(nearest)) nearest = item;
        }
        if (nearest == null) return false;
        var cell = nearest.blockPosition();
        if (view.at(cell.getX(), cell.getY() - 1, cell.getZ()) != VoidSafety.Cell.SOLID
                || view.at(cell.getX(), cell.getY(), cell.getZ()) != VoidSafety.Cell.AIR
                || view.at(cell.getX(), cell.getY() + 1, cell.getZ()) != VoidSafety.Cell.AIR) {
            ignoredDrops.add(nearest.getUUID());
            return false;
        }
        dropTarget = nearest.getUUID();
        sub = new EndMove(trail, cell, false, 16);
        detail = "picking up cut End stone";
        return true;
    }

    private Outcome quarryDone(EntityPlayerMPFake player, int have) {
        passes = 0;
        Olympus.LOG.info("event=end_city stage=gathered agent={} blocks={}", player.getScoreboardName(), have);
        if (have < BLOCK_MINIMUM) return fail(player, "not enough blocks to bridge (" + have + ")");
        if (plan != null) return next(Stage.APPROACH, "heading for the ship again");
        // Quarrying leaves pits and stubs that hide the horizon. Look around from the arrival point.
        var home = trail.arrival();
        if (home != null && !EndView.point(player.blockPosition()).equals(home)) {
            sub = new EndMove(trail, EndView.block(home), true, 80);
            return next(Stage.CLOSER, "walking back to open ground to look around");
        }
        return next(Stage.SCAN, "looking for an End city");
    }

    /** Cells around the agent, nearest to the eyes first. The caller keeps the island floor and the support. */
    private static List<int[]> offsets() {
        var list = new ArrayList<int[]>();
        for (int dy : new int[]{0, 1, 2})
            for (int dx = -5; dx <= 5; dx++)
                for (int dz = -5; dz <= 5; dz++)
                    if (Math.abs(dx) + Math.abs(dz) > 0 || dy == 2) list.add(new int[]{dx, dy, dz});
        for (int dy : new int[]{-1, -2})
            for (int dx = -5; dx <= 5; dx++)
                for (int dz = -5; dz <= 5; dz++) list.add(new int[]{dx, dy, dz});
        list.sort((a, b) -> Integer.compare(a[0] * a[0] + a[2] * a[2] + (a[1] - 1) * (a[1] - 1),
                b[0] * b[0] + b[2] * b[2] + (b[1] - 1) * (b[1] - 1)));
        return list;
    }

    /** A standable cell beside the block, at the island's level or the agent's, with seen floor. */
    private static BlockPos stance(EndView view, BlockPos block, BlockPos here, int floorY) {
        BlockPos best = null;
        for (var side : Direction.Plane.HORIZONTAL) {
            for (int y : new int[]{here.getY(), floorY}) {
                var feet = block.relative(side).atY(y);
                if (Math.abs(block.getY() - feet.getY()) > 1) continue;
                if (view.at(feet.getX(), feet.getY(), feet.getZ()) != VoidSafety.Cell.AIR
                        || view.at(feet.getX(), feet.getY() + 1, feet.getZ()) != VoidSafety.Cell.AIR
                        || view.at(feet.getX(), feet.getY() - 1, feet.getZ()) != VoidSafety.Cell.SOLID) continue;
                if (best == null || feet.distManhattan(here) < best.distManhattan(here)) best = feet;
            }
        }
        return best;
    }

    private Outcome scan(EntityPlayerMPFake player) {
        if (!player.onGround()) return Outcome.RUNNING;
        Survival.inputs(player).stopMovement();
        boolean swept = sight.scan(player);
        // Turn the head with the sweep as a player looks around, never into an enderman's eyes.
        float yaw = (stageTicks * 360f / (EndSight.SWEEP / (float) EndSight.RAYS_PER_TICK)) % 360;
        Survival.inputs(player).look(yaw, 4);
        EnderGaze.avert(player);
        if (!swept) return Outcome.RUNNING;
        sweeps++;
        var find = sight.find();
        detail = "looked around: " + find + " (" + sight.distinct() + " city blocks)";
        Olympus.LOG.info("event=end_city stage=look agent={} at={} sweep={} find={} seen={} head={} nearest={}",
                player.getScoreboardName(), player.blockPosition().toShortString(), sweeps, find, sight.summary(),
                sight.head() == null ? "none" : sight.head().toShortString(),
                sight.nearest() == null ? "none" : sight.nearest().toShortString());
        if (find == EndRules.Find.SHIP && sight.head() != null) {
            choosePlan(player);
            Olympus.LOG.info("event=end_city stage=ship agent={} head={} bow={} stance={} seen={}",
                    player.getScoreboardName(), sight.head().toShortString(), sight.bow(),
                    plan.stance().toShortString(), sight.distinct());
            return next(Stage.APPROACH, "crossing to the End ship");
        }
        if ((find != EndRules.Find.NONE || sight.distinct() >= 3) && sight.nearest() != null && closer < 4) {
            // A city or a ship's hull without its head in view. Get within thirty blocks and look again.
            var target = sight.nearest();
            var here = player.blockPosition();
            double distance = Math.hypot(target.getX() - here.getX(), target.getZ() - here.getZ());
            if (distance > 30) {
                closer++;
                double f = (distance - 24) / distance;
                // Keep to the arrival island's level; a closer look only needs to get near the spot.
                int level = trail.arrival() == null ? here.getY() : trail.arrival().y();
                var goal = new BlockPos(here.getX() + (int) Math.round((target.getX() - here.getX()) * f), level,
                        here.getZ() + (int) Math.round((target.getZ() - here.getZ()) * f));
                sub = new EndMove(trail, goal, true, 400, 4);
                return next(Stage.CLOSER, "walking toward the purpur towers");
            }
        }
        if (find == EndRules.Find.NONE && sight.distinct() < 3 && risen < 2) {
            // Nothing in view: build two blocks up for a clearer look over the island.
            risen++;
            sub = new EndMove(trail, player.blockPosition().above(2), false, 6);
            return next(Stage.CLOSER, "climbing for a clearer view");
        }
        if (sweeps >= 3) return fail(player, find == EndRules.Find.NONE ? "no End city in sight" : "cannot see the ship's bow");
        // Same spot again: a finer pass over what was already seen.
        if (find != EndRules.Find.NONE) sight.lookHarder();
        return Outcome.RUNNING;
    }

    private void choosePlan(EntityPlayerMPFake player) {
        var port = EndSight.plan(sight.head(), sight.bow(), false);
        var starboard = EndSight.plan(sight.head(), sight.bow(), true);
        plan = player.blockPosition().distSqr(port.stance()) <= player.blockPosition().distSqr(starboard.stance())
                ? port : starboard;
    }

    private Outcome follow(EntityPlayerMPFake player, Stage then) {
        var result = sub.tick(player);
        detail = sub.detail();
        if (result == Outcome.RUNNING) return result;
        sub.stop(player);
        sub = null;
        if (result == Outcome.FAILED) Olympus.LOG.info("event=end_city stage=closer_stopped agent={} detail={}",
                player.getScoreboardName(), detail);
        sweeps = 0;
        sight.refocus();
        return next(then, "looking around again");
    }

    private Outcome approach(EntityPlayerMPFake player) {
        if (sub == null) sub = new EndMove(trail, plan.stance(), true, 900);
        if (guard(player)) return Outcome.RUNNING;
        var result = sub.tick(player);
        detail = sub.detail();
        if (result == Outcome.RUNNING) return result;
        sub.stop(player);
        String why = sub.detail();
        sub = null;
        if (result == Outcome.SUCCESS) {
            Olympus.LOG.info("event=end_city stage=stance agent={} at={} placed={} ticks={}", player.getScoreboardName(),
                    player.blockPosition().toShortString(), trail.placedCount(), ticks);
            return next(Stage.BREACH, "cutting into the hold");
        }
        if (why.startsWith("out of blocks") && regathers++ < 3) {
            quarryOffsets = null;
            quarryCursor = 0;
            return next(Stage.GATHER, "ran short of blocks; cutting more End stone");
        }
        failure = "could not reach the ship: " + why;
        beginReturn(player);
        return Outcome.RUNNING;
    }

    private Outcome breach(EntityPlayerMPFake player) {
        if (!player.blockPosition().equals(plan.stance())) {
            sub = null;
            return next(Stage.APPROACH, "back to the breach stance");
        }
        if (guard(player)) return Outcome.RUNNING;
        if (sub != null) {
            var result = sub.tick(player);
            detail = sub.detail();
            if (result == Outcome.RUNNING) return result;
            sub.stop(player);
            sub = null;
            if (result == Outcome.FAILED) {
                failure = "breach failed: " + detail;
                beginReturn(player);
            }
            return Outcome.RUNNING;
        }
        if (skippedShulkers == 0 && shulker(player, 8) != null) {
            // The first cut opens the hold to its sentry. Fight it from the stance, then finish the breach.
            afterFight = Stage.BREACH;
            return next(Stage.FIGHT, "fighting the shulker through the breach");
        }
        for (var cell : new BlockPos[]{plan.breachFeet(), plan.breachHead()}) {
            var state = player.level().getBlockState(cell);
            if (state.isAir()) continue;
            if (!EndCut.cuttable(state)) {
                failure = "hull at " + cell.toShortString() + " is not purpur";
                beginReturn(player);
                return Outcome.RUNNING;
            }
            var face = Vec3.atCenterOf(cell).add(plan.into().getOpposite().getUnitVec3().scale(0.499));
            sub = new EndCut(cell, face);
            return Outcome.RUNNING;
        }
        return next(Stage.ENTER, "stepping into the hold");
    }

    private Outcome enter(EntityPlayerMPFake player) {
        if (guard(player)) return Outcome.RUNNING;
        if (sub == null) sub = new EndMove(trail, plan.inside(), false, 12);
        var result = sub.tick(player);
        detail = sub.detail();
        if (result == Outcome.RUNNING) return result;
        sub.stop(player);
        sub = null;
        if (result == Outcome.FAILED) {
            failure = "cannot enter the hold: " + detail;
            beginReturn(player);
            return Outcome.RUNNING;
        }
        return next(Stage.FIGHT, "clearing the hold");
    }

    /** Fight any shulker that can be struck from here, shield up between blows. */
    private Outcome fight(EntityPlayerMPFake player) {
        var shulker = shulker(player, 8);
        var then = afterFight;
        if (shulker == null || stageTicks > 900) {
            lowerShield(player);
            afterFight = Stage.FRAME;
            if (shulker != null) skippedShulkers++;
            return next(then, then == Stage.BREACH ? "finishing the breach" : "taking the elytra");
        }
        Survival.inputs(player).stopMovement();
        if (stageTicks % 200 == 1) Olympus.LOG.info("event=end_city stage=fight agent={} shulker={} distance={} reach={} sight={} peek={}",
                player.getScoreboardName(), shulker.blockPosition().toShortString(),
                Math.round(Math.sqrt(player.distanceToSqr(shulker)) * 100) / 100.0,
                player.isWithinEntityInteractionRange(shulker, 0), player.hasLineOfSight(shulker), Math.round(shulker.getClientPeekAmount(1) * 100) / 100.0);
        if (EntityReach.aim(player, shulker) != null && player.getAttackStrengthScale(0) >= 0.95f) {
            lowerShield(player);
            if (selectWeapon(player) && EntityReach.aim(player, shulker) != null) {
                player.connection.handleAttack(new ServerboundAttackPacket(shulker.getId()));
                player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
            }
            detail = "striking the shulker";
            return Outcome.RUNNING;
        }
        Survival.inputs(player).lookAt(shulker.getBoundingBox().getCenter());
        raiseShield(player);
        detail = "shield up against the shulker";
        return Outcome.RUNNING;
    }

    private Outcome frame(EntityPlayerMPFake player) {
        if (guard(player)) return Outcome.RUNNING;
        if (sub != null) {
            var result = sub.tick(player);
            if (result == Outcome.RUNNING) return result;
            sub.stop(player);
            sub = null;
        }
        // The first blow drops the elytra; keep striking the same, now empty, frame to take it too.
        var frame = frameId == null ? elytraFrame(player, 7) : player.level().getEntity(frameId) instanceof ItemFrame same
                && same.isAlive() && same.distanceToSqr(player) < 49 ? same : null;
        if (frame != null) frameId = frame.getUUID();
        if (frame == null) {
            if (frameHits == 0 && stageTicks < 10) return Outcome.RUNNING;
            return next(Stage.PICKUP, "collecting what fell");
        }
        if (stageTicks > 400) return next(Stage.PICKUP, "cannot reach the frame");
        if (EntityReach.aim(player, frame) == null) {
            // Step one cell deeper into the hold toward the frame and try again.
            var deeper = plan.inside().relative(plan.into());
            if (!player.blockPosition().equals(deeper)) {
                sub = new EndMove(trail, deeper, false, 6);
                return Outcome.RUNNING;
            }
            detail = "cannot reach the frame at " + plan.frame().toShortString();
            return Outcome.RUNNING;
        }
        if (player.getAttackStrengthScale(0) < 0.5f) return Outcome.RUNNING;
        player.connection.handleAttack(new ServerboundAttackPacket(frame.getId()));
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        frameHits++;
        detail = "knocking the elytra out of its frame";
        return Outcome.RUNNING;
    }

    /** Stand where the loose items lie, then wait out the pickup delay. */
    private Outcome pickup(EntityPlayerMPFake player) {
        if (guard(player)) return Outcome.RUNNING;
        if (sub != null) {
            var result = sub.tick(player);
            if (result == Outcome.RUNNING) return result;
            sub.stop(player);
            sub = null;
        }
        var items = player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(6),
                item -> item.isAlive() && player.hasLineOfSight(item)
                        && (item.getItem().is(Items.ELYTRA) || item.getItem().is(Items.ITEM_FRAME)));
        if (items.isEmpty() || stageTicks > 300) return next(Stage.LOOT, "opening the ship's chests");
        var item = items.getFirst();
        var cell = item.blockPosition();
        if (player.blockPosition().equals(cell) || player.distanceToSqr(item) < 1.2) return Outcome.RUNNING;
        var view = new EndView(player, trail);
        if (view.at(cell.getX(), cell.getY() - 1, cell.getZ()) == VoidSafety.Cell.SOLID
                && view.at(cell.getX(), cell.getY(), cell.getZ()) == VoidSafety.Cell.AIR
                && view.at(cell.getX(), cell.getY() + 1, cell.getZ()) == VoidSafety.Cell.AIR) {
            sub = new EndMove(trail, cell, false, 10);
        }
        detail = "picking up the " + id(item.getItem().getItem()).replace('_', ' ');
        return Outcome.RUNNING;
    }

    private Outcome loot(EntityPlayerMPFake player) {
        if (sub != null) {
            var result = sub.tick(player);
            if (result == Outcome.RUNNING) return result;
            sub.stop(player);
            sub = null;
        }
        if (guard(player)) return Outcome.RUNNING;
        if (player.containerMenu instanceof ChestMenu menu) {
            int taken = 0, clicks = 0;
            var offers = new ArrayList<EndLoot.Offer>();
            int size = menu.getRowCount() * 9;
            for (int i = 0; i < size; i++) {
                var stack = menu.getSlot(i).getItem();
                if (!stack.isEmpty()) offers.add(new EndLoot.Offer(i, id(stack.getItem()), stack.getCount(), stack.isEnchanted()));
            }
            for (var offer : EndLoot.order(offers)) {
                if (clicks >= 6) return Outcome.RUNNING;
                int free = freeSlots(player);
                if (!EndLoot.worth(offer, free)) continue;
                var slot = menu.getSlot(offer.slot());
                clicks++;
                if (MenuActions.take(player, slot, MenuActions.read(slot.getItem()))) {
                    taken++;
                    looted += offer.count();
                }
            }
            player.closeContainer();
            Olympus.LOG.info("event=end_city stage=chest agent={} chest={} stacks={}", player.getScoreboardName(),
                    chestIndex, taken);
            chestIndex++;
            return Outcome.RUNNING;
        }
        if (chestIndex >= 2 || stageTicks > 600) {
            beginReturn(player);
            return Outcome.RUNNING;
        }
        var chest = chestIndex == 0 ? plan.leftChest() : plan.rightChest();
        if (!player.level().getBlockState(chest).is(Blocks.CHEST)) {
            chestIndex++;
            return Outcome.RUNNING;
        }
        Survival.inputs(player).setSneaking(false);
        if (player.isShiftKeyDown()) return Outcome.RUNNING;
        if (UseBlock.open(player, chest, Blocks.CHEST)) return Outcome.RUNNING;
        // Both chests flank the cell beneath the frame. Stand there and try once more.
        var between = plan.frame().below();
        if (!player.blockPosition().equals(between)) {
            sub = new EndMove(trail, between, false, 8);
            return Outcome.RUNNING;
        }
        detail = "cannot open the chest at " + chest.toShortString();
        chestIndex++;
        return Outcome.RUNNING;
    }

    private void beginReturn(EntityPlayerMPFake player) {
        if (sub != null) sub.stop(player);
        sub = null;
        lowerShield(player);
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        way = trail.back(EndView.point(player.blockPosition()));
        wayIndex = 0;
        stage = Stage.RETURN;
        stageTicks = 0;
        detail = "walking my own blocks back to the gateway";
        Olympus.LOG.info("event=end_city stage=return agent={} points={} reason={}", player.getScoreboardName(),
                way.size(), failure == null ? "done" : failure);
    }

    private Outcome back(EntityPlayerMPFake player) {
        if (guard(player)) return Outcome.RUNNING;
        if (sub != null) {
            var result = sub.tick(player);
            detail = sub.detail();
            if (result == Outcome.RUNNING) return result;
            sub.stop(player);
            sub = null;
            if (result == Outcome.FAILED) return finish(player, "stuck on the way back: " + detail);
            wayIndex++;
        }
        var here = EndView.point(player.blockPosition());
        while (wayIndex < way.size() && way.get(wayIndex).equals(here)) wayIndex++;
        if (wayIndex >= way.size()) {
            stage = Stage.DONE;
            return finish(player, failure);
        }
        wayIndex = EndRules.straight(way, wayIndex, here);
        var target = way.get(wayIndex);
        sub = new EndMove(trail, EndView.block(target), false, 4 + target.manhattan(here) * 2);
        return Outcome.RUNNING;
    }


    private Outcome next(Stage next, String what) {
        stage = next;
        stageTicks = 0;
        detail = what;
        return Outcome.RUNNING;
    }

    private Outcome finish(EntityPlayerMPFake player, String problem) {
        lowerShield(player);
        var gained = new HashMap<String, Integer>();
        var now = new HashMap<String, Integer>();
        for (var stack : player.getInventory().getNonEquipmentItems())
            if (!stack.isEmpty()) now.merge(id(stack.getItem()), stack.getCount(), Integer::sum);
        for (var e : now.entrySet()) {
            int delta = e.getValue() - before.getOrDefault(e.getKey(), 0);
            if (delta > 0 && !e.getKey().equals("end_stone")) gained.put(e.getKey(), delta);
        }
        var home = trail.arrival();
        double away = home == null ? -1 : Math.sqrt(player.blockPosition().distSqr(EndView.block(home)));
        report = "elytra=" + now.getOrDefault("elytra", 0) + " frame=" + gained.getOrDefault("item_frame", 0)
                + " loot=" + looted + " placed=" + trail.placedCount() + " recovered=" + trail.recoveredCount()
                + " damage=" + Math.round(damage * 10) / 10.0 + hurtSummary() + " ticks=" + ticks + " fromArrival=" + Math.round(away * 10) / 10.0
                + " gained=" + gained;
        Olympus.LOG.info("event=end_city stage=finished agent={} {} problem={}", player.getScoreboardName(), report,
                problem == null ? "none" : problem);
        boolean ok = problem == null && now.getOrDefault("elytra", 0) > before.getOrDefault("elytra", 0) && away >= 0 && away <= 2.5;
        detail = ok ? "brought home an elytra; " + report : "End city trip ended: " + (problem == null ? "no elytra" : problem) + "; " + report;
        return ok ? Outcome.SUCCESS : Outcome.FAILED;
    }

    private Outcome fail(EntityPlayerMPFake player, String reason) {
        detail = reason;
        Olympus.LOG.info("event=end_city stage=refused agent={} reason={}", player.getScoreboardName(), reason);
        return Outcome.FAILED;
    }

    String report() { return report; }

    private String hurtSummary() {
        if (hurt.isEmpty()) return "";
        var parts = new ArrayList<String>();
        hurt.forEach((where, amount) -> parts.add(where + ":" + Math.round(amount * 10) / 10.0));
        return " hurt=" + String.join(",", parts);
    }

    int stageOrdinal() { return stage.ordinal(); }

    Stage stage() { return stage; }

    EndTrail trail() { return trail; }

    // ---- Shulker defense ----

    /** Raise the shield toward an incoming bullet while not already busy cutting. Returns true while guarding. */
    private boolean guard(EntityPlayerMPFake player) {
        var bullets = player.level().getEntitiesOfClass(ShulkerBullet.class, player.getBoundingBox().inflate(5),
                b -> b.isAlive() && player.hasLineOfSight(b));
        if (bullets.isEmpty()) {
            lowerShield(player);
            return false;
        }
        if (sub instanceof EndMove move && move.goal() != null) {
            // Keep crossing: stopping on a bridge is safe, but only blocks while standing.
            if (!player.onGround()) return false;
        }
        var bullet = bullets.getFirst();
        Survival.inputs(player).stopMovement();
        if (sub instanceof EndMove) Survival.inputs(player).setSneaking(true);
        Survival.inputs(player).lookAt(bullet.position());
        raiseShield(player);
        detail = "blocking a shulker bullet";
        return guarding;
    }

    private void raiseShield(EntityPlayerMPFake player) {
        if (!player.getOffhandItem().is(Items.SHIELD)) return;
        if (!guarding || !player.isUsingItem()) {
            player.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, player.getYRot(), player.getXRot()));
            guarding = player.isUsingItem();
        }
    }

    private void lowerShield(EntityPlayerMPFake player) {
        if (guarding && player.isUsingItem() && !player.isRemoved()) {
            player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        }
        guarding = false;
    }

    private static Shulker shulker(EntityPlayerMPFake player, double range) {
        Shulker nearest = null;
        for (var s : player.level().getEntitiesOfClass(Shulker.class, player.getBoundingBox().inflate(range),
                s -> s.isAlive() && player.hasLineOfSight(s))) {
            if (nearest == null || player.distanceToSqr(s) < player.distanceToSqr(nearest)) nearest = s;
        }
        return nearest;
    }

    private static ItemFrame elytraFrame(EntityPlayerMPFake player, double range) {
        for (var frame : player.level().getEntitiesOfClass(ItemFrame.class, player.getBoundingBox().inflate(range),
                f -> f.isAlive() && player.hasLineOfSight(f))) {
            if (frame.getItem().is(Items.ELYTRA)) return frame;
        }
        return null;
    }

    private static boolean selectWeapon(EntityPlayerMPFake player) {
        var inventory = player.getInventory();
        int best = -1;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (stack.is(ItemTags.SWORDS)) { best = i; break; }
            if (best < 0 && stack.is(ItemTags.AXES)) best = i;
        }
        if (best < 0) return true;
        return inventory.getSelectedSlot() == best || Craft.select(player, best);
    }

    private static boolean hasPickaxe(EntityPlayerMPFake player) {
        var stone = Blocks.END_STONE.defaultBlockState();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++)
            if (player.getInventory().getItem(i).isCorrectToolForDrops(stone)) return true;
        return false;
    }

    private static int freeSlots(EntityPlayerMPFake player) {
        int free = 0;
        for (var stack : player.getInventory().getNonEquipmentItems()) if (stack.isEmpty()) free++;
        return free;
    }

    static String id(net.minecraft.world.item.Item item) { return BuiltInRegistries.ITEM.getKey(item).getPath(); }

    @Override public String detail() { return detail; }

    @Override public int step() {
        return switch (stage) {
            case CHECK, GATHER -> 0;
            case SCAN, CLOSER -> 1;
            case APPROACH -> 2;
            case BREACH, ENTER, FIGHT -> 3;
            case FRAME, PICKUP, LOOT -> 4;
            case RETURN, DONE -> 5;
        };
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        if (sub != null) sub.yieldForRetreat(player);
        lowerShield(player);
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        return true;
    }

    /** Combat may move the agent. Re-plan from wherever it stands rather than walking back first. */
    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake player) {
        if (sub != null) sub.stop(player);
        sub = null;
        lowerShield(player);
        if (player.containerMenu != player.inventoryMenu && !player.isRemoved()) player.closeContainer();
        Survival.inputs(player).stopMovement();
    }
}
