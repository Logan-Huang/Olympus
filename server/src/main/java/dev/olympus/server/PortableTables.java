package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Tables that somebody has set down for one job and packs again right after it. {@link Claims#bench} lets nobody else work there, so for the others they are no
 * table at all. At 17 lodges of the 26th 34 tries for a shovel ended at one that was gone, some of them with a table of one's own in the pack. One entry for each
 * job at most. Pure.
 */
final class PortableTables {
    private final Map<SharedStations.Station, UUID> owners = new HashMap<>();

    void placed(SharedStations.Station table, UUID owner) { owners.put(table, owner); }

    /** It is in the pack again, or its job is over and it stands there for everybody. */
    void over(SharedStations.Station table, UUID owner) { owners.remove(table, owner); }

    boolean closed(SharedStations.Station table, UUID who) {
        var owner = owners.get(table);
        return owner != null && !owner.equals(who);
    }

    void clear() { owners.clear(); }
}
