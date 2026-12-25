package dev.olympus.server;

import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;

/** One scene for a building crew on a disposable world. The scene spawns its own residents. */
public interface SiteLab {
    /** Once each server tick. True once everything the scene checks has been seen. Throws when a check fails. */
    boolean tick(MinecraftServer server, Consumer<String> command);

    /** Server ticks before the scene counts as failed. */
    default int limit() { return 40_000; }

    /** Phase 280 is the two orders at once, 281 a restart in the middle of them or of {@code -PtwinScene}, and 282 the scene
     * that {@code -PsiteLab} names. */
    static SiteLab open(int phase) {
        String name = switch (phase) {
            case 280 -> "TwinSitesProbe";
            // Any scene that needs a restart in the middle can run as the pair -PtwinScene=ClassName.
            case 281 -> System.getProperty("olympus.test.twinScene", "TwinRestartProbe");
            default -> System.getProperty("olympus.test.siteLab", "");
        };
        if (!name.matches("[A-Z][A-Za-z]{2,60}")) throw new IllegalArgumentException("Name a scene with -PsiteLab=ClassName");
        try {
            return (SiteLab) Class.forName("dev.olympus.server." + name).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("No such scene: " + name, e);
        }
    }
}
