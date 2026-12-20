package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.item.Items;

/** Craft eyes of ender in the inventory grid from carried pearls, powder and rods. Never more than asked. */
final class EnderEyes extends JobSteps {
    static final int DEFAULT = 12;
    private final Tasks tasks;
    private final int goal;
    private int start = -1;
    private boolean powdered, crafted;

    EnderEyes(Tasks tasks, int goal) {
        if (goal < 1 || goal > 64) throw new IllegalArgumentException("Request 1 to 64 eyes of ender.");
        this.tasks = tasks;
        this.goal = goal;
    }

    /** Pearls, powder and rods still missing for {@code eyes} more eyes; empty if none. */
    static String missing(int eyes, int pearls, int powder, int rods) {
        var parts = new java.util.ArrayList<String>();
        if (pearls < eyes) parts.add((eyes - pearls) + " ender pearl" + (eyes - pearls == 1 ? "" : "s"));
        int rodsNeeded = (Math.max(0, eyes - powder) + 1) / 2;
        if (rods < rodsNeeded) parts.add((rodsNeeded - rods) + " blaze rod" + (rodsNeeded - rods == 1 ? "" : "s"));
        return String.join(" and ", parts);
    }

    @Override Skill next(EntityPlayerMPFake p) {
        int eyes = Progression.count(p, Items.ENDER_EYE);
        if (start < 0) start = eyes;
        int want = goal - (eyes - start);
        if (want <= 0) return null;
        int pearls = Progression.count(p, Items.ENDER_PEARL);
        int powder = Progression.count(p, Items.BLAZE_POWDER);
        int rods = Progression.count(p, Items.BLAZE_ROD);
        if (crafted) return fail("crafted " + (eyes - start) + "/" + goal + " eyes; the grid did not take the rest");
        var lacking = missing(want, pearls, powder, rods);
        if (!lacking.isEmpty()) return fail("need " + lacking + " for " + want + " more eyes of ender");
        if (powder < want && !powdered) {
            powdered = true;
            return tasks.craft("blaze_powder", (want - powder + 1) / 2);
        }
        crafted = true;
        return tasks.craft("ender_eye", want);
    }

    @Override String name() { return "eyes of ender"; }

    @Override public int step() { return powdered ? crafted ? 2 : 1 : 0; }
}
