package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Java reads a class from its file and checks it when something needs it for the first time. A crew that begins to build needs a hundred and twenty of them,
 * {@link SchematicBuild} and its workers alone are 700 kilobytes, and all of that fell into the tick in which the owner ordered the first house. A thread of its own
 * reads them once while the server starts. It runs nothing of them, not even what sets their constants: two threads that set up two classes which need each other
 * would wait for each other for good.
 */
final class ReadAhead {
    private ReadAhead() {}

    static Thread start() {
        var reader = new Thread(ReadAhead::read, "olympus-read-ahead");
        reader.setDaemon(true);
        reader.setPriority(Thread.MIN_PRIORITY);
        reader.start();
        return reader;
    }

    private static void read() {
        long began = System.nanoTime();
        var names = names();
        int failed = 0;
        for (var name : names) if (!check(name)) failed++;
        Olympus.LOG.info("event=read_ahead classes={} failed={} ms={}", names.size(), failed, (System.nanoTime() - began) / 1_000_000);
    }

    /** Whoever needs a class with a fault finds the same one, and at a place where somebody can tell what it was for. */
    static boolean check(String name) {
        try {
            // The first question for its constructors lets Java check the whole class, and nothing of it runs.
            Class.forName(name, false, ReadAhead.class.getClassLoader()).getDeclaredConstructors();
            return true;
        } catch (ClassNotFoundException | LinkageError late) {
            return false;
        }
    }

    /** Every class of this package, without those in the ones below it: a mixin is no class to load. */
    private static List<String> names() {
        var names = new ArrayList<String>();
        for (var root : FabricLoader.getInstance().getModContainer("olympus").orElseThrow().getRootPaths()) {
            try (var files = Files.list(root.resolve("dev").resolve("olympus").resolve("server"))) {
                files.map(file -> file.getFileName().toString()).filter(file -> file.endsWith(".class"))
                        .forEach(file -> names.add("dev.olympus.server." + file.substring(0, file.length() - ".class".length())));
            } catch (IOException missing) {
                Olympus.LOG.warn("event=read_ahead_failed root={}", root.getFileName());
            }
        }
        return names;
    }
}
