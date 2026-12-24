package dev.olympus.server;

/** Private provenance metadata for a verified placement. Never holds container contents. */
public interface StorageMark {
    long olympus$placement();
    long olympus$revision();
    boolean olympus$present();
    void olympus$placed(long id);
    void olympus$revise();
    /** The revision, plus one, at which the crew closed a furnace with its own load inside. Zero for none. */
    default long olympus$load() { return 0; }
    default void olympus$load(long revision) {}
}
