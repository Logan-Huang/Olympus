package dev.olympus.server;

import org.slf4j.LoggerFactory;

/**
 * What has to be written down before the server ends. A step that throws is logged, and the others still run. An error that got
 * out of here would end the stop itself: the server then saves neither its players nor its worlds.
 */
final class LastSteps {
    private LastSteps() {}

    static void run(Runnable... steps) {
        for (var step : steps) {
            try {
                step.run();
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger("olympus").error("event=close_failed", failure);
            }
        }
    }
}
