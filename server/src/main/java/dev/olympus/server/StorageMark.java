package dev.olympus.server;

/** Private provenance metadata for a verified placement. Never holds container contents. */
public interface StorageMark {
    long olympus$placement();
    long olympus$revision();
    boolean olympus$present();
    void olympus$placed(long id);
    void olympus$revise();
}
