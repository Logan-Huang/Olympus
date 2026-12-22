package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

/**
 * A builder whose bag is full of rubble cannot craft a single stick. Before the first home there is no chest to unload
 * into either, so whole spare stacks of common stone and soil are thrown down, like any player would do.
 */
final class LightLoad implements Skill {
    /** Free slots a builder needs for boards, sticks, stairs, slabs and fences. */
    static final int ROOM = 6;
    private static final Set<String> RUBBLE = Set.of("cobblestone", "cobbled_deepslate", "stone", "deepslate", "dirt", "gravel",
            "andesite", "diorite", "granite", "tuff", "sand", "flint", "netherrack");
    private final Set<String> needed;
    private int thrown, wait;
    private float yaw = Float.NaN;

    LightLoad(Set<String> needed) { this.needed = needed; }

    /**
     * Slots to empty. The largest stack of cobblestone and of dirt stays, and so does all the house itself uses.
     * None when there is room already.
     */
    static List<Integer> spare(List<Stack> bag, Set<String> needed) {
        int free = (int) bag.stream().filter(Stack.EMPTY::equals).count();
        var slots = new ArrayList<Integer>();
        if (free >= ROOM) return slots;
        var kept = new HashMap<String, Integer>();
        for (int i = 0; i < bag.size(); i++) {
            var stack = bag.get(i);
            if (!RUBBLE.contains(stack.id()) || needed.contains(stack.id())) continue;
            var best = kept.get(stack.id());
            // The one worth keeping is the largest. Cobblestone and dirt are useful, the rest is not.
            if (best == null && (stack.id().equals("cobblestone") || stack.id().equals("dirt"))) {
                kept.put(stack.id(), i);
                continue;
            }
            if (best != null && bag.get(best).count() < stack.count()) {
                slots.add(best);
                kept.put(stack.id(), i);
            } else slots.add(i);
        }
        return slots.subList(0, Math.min(slots.size(), ROOM - free));
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (wait-- > 0) return Outcome.RUNNING;
        var spare = spare(MenuActions.inventory(p), needed);
        if (spare.isEmpty() || thrown >= 2 * ROOM) {
            if (thrown > 0) Olympus.LOG.info("event=load_lightened agent={} stacks={}", p.getScoreboardName(), thrown);
            return Outcome.SUCCESS;
        }
        if (!p.onGround() || !Farm.ready(p)) return Outcome.RUNNING;
        if (!Craft.select(p, spare.getFirst())) return Outcome.FAILED;
        // Away from the house and the crew, far enough not to be picked straight up again.
        if (Float.isNaN(yaw)) yaw = p.getYRot() + 180F;
        Survival.inputs(p).look(yaw, -15F);
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS, BlockPos.ZERO, Direction.DOWN, 0));
        thrown++;
        wait = 4;
        return Outcome.RUNNING;
    }

    @Override public String detail() { return "making room in the bag"; }
    @Override public void stop(EntityPlayerMPFake p) {}
}
