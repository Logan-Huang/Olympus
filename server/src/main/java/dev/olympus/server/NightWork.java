package dev.olympus.server;

/**
 * A job that belongs to the night, such as hunting creepers, skeletons or spiders for their drops.
 * An agent on one never heads home or to bed for the evening, and it keeps working while others sleep.
 */
interface NightWork {
    /**
     * True when the job needs the agent to skip sleep altogether. Phantoms only appear for a player who
     * has not rested for three in-game days, so a phantom membrane order keeps its agent out of bed for
     * as long as it runs, even when the owner goes to sleep. The agent's own rest counter is the vanilla
     * {@code time_since_rest} statistic: see {@link Routine#sinceRest}.
     */
    default boolean sleepless() { return false; }
}
