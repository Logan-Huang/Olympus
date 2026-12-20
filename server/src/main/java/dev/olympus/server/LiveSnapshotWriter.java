package dev.olympus.server;

import com.google.gson.Gson;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ArrayBlockingQueue;

/** A single writer and a single pending frame. A slow disk cannot queue work on the server. */
final class LiveSnapshotWriter<T> {
    private record Update<T>(T value, boolean last) {}
    private final ArrayBlockingQueue<Update<T>> pending = new ArrayBlockingQueue<>(1);
    private final Thread worker;

    LiveSnapshotWriter(Path file) {
        worker = Thread.ofVirtual().name("Olympus snapshot writer").start(() -> run(file.toAbsolutePath()));
    }

    // Called exclusively on the server thread. The writer only removes entries.
    void publish(T value) { enqueue(new Update<>(value, false)); }

    private void enqueue(Update<T> frame) {
        pending.poll();
        pending.offer(frame);
    }

    void discard() {
        worker.interrupt();
    }

    void finish(T offline) {
        enqueue(new Update<>(offline, true));
        try {
            worker.join(2_000);
            if (worker.isAlive()) LoggerFactory.getLogger("olympus").warn("event=snapshot_shutdown_timeout");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void run(Path file) {
        var json = new Gson();
        boolean reported = false;
        while (true) {
            Update<T> frame;
            try {
                frame = pending.take();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                write(file, json, frame.value());
                reported = false;
            } catch (IOException | RuntimeException failure) {
                if (!reported) LoggerFactory.getLogger("olympus").warn("event=snapshot_write_failed type={}",
                        failure.getClass().getSimpleName());
                reported = true;
            }
            if (frame.last()) return;
        }
    }

    private static void write(Path file, Gson json, Object frame) throws IOException {
        var temp = Files.createTempFile(file.getParent(), ".olympus-live-", ".tmp");
        try {
            try (var out = Files.newBufferedWriter(temp)) {
                json.toJson(frame, out);
            }
            replace(() -> Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @FunctionalInterface
    interface Replace { void move() throws IOException; }

    // A Windows reader can briefly block replacement. An inbox reply may be the last
    // update, so retry the same complete file on the writer thread for up to 62 ms.
    static void replace(Replace operation) throws IOException {
        for (int delay = 2; ; delay *= 2) {
            try {
                operation.move();
                return;
            } catch (AccessDeniedException busy) {
                if (delay > 32) throw busy;
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw busy;
                }
            }
        }
    }
}
