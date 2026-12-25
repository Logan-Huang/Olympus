package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.player.Player;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Who is changing the world at this moment. The mixins open a scope around everything vanilla does by itself and around
 * every click of a player. A change outside all of them comes from a command or another mod, so somebody wanted it.
 * Server thread only.
 */
public final class ChangeOrigin {
    public enum By { SOMEONE, PERSON, CREW, BLAST, NATURE, MACHINE }

    // Asked for every resident on every tick, and an id is a hash.
    private static final Set<UUID> CREW = Roster.SLOTS.stream().map(slot -> new Agent(slot, slot).id()).collect(Collectors.toSet());
    private static final By[] SCOPES = new By[256];
    private static int depth;

    private ChangeOrigin() {}

    public static void enter(By by) {
        if (depth < SCOPES.length) SCOPES[depth] = by;
        depth++;
    }

    public static void enter(Player player) {
        enter(resident(player) ? By.CREW : By.PERSON);
    }

    static boolean resident(Player player) { return player instanceof EntityPlayerMPFake && CREW.contains(player.getUUID()); }

    public static void leave() { if (depth > 0) depth--; }

    /** Another mod can cancel a click between the two ends of a scope. Nothing of it lasts beyond the tick. */
    static void reset() { depth = 0; }

    static By now() { return depth == 0 ? By.SOMEONE : SCOPES[Math.min(depth, SCOPES.length) - 1]; }
}
