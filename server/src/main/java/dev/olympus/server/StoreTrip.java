package dev.olympus.server;

import java.util.Map;
import java.util.Set;

/** Somebody of a building site is out for what lies ready in a building of the crew: {@link HouseTrip} for a house from a drawing, {@link RoomTrip} for one of the settlement. */
interface StoreTrip extends Skill {
    /** All that the visit still has to bring. Nobody else goes for these pieces. */
    Map<String, Integer> due();

    default int due(String item) { return due().getOrDefault(item, 0); }

    /** What it has brought. */
    Map<String, Integer> moved();

    /** Items that it was for and found nothing more of, though there was room in the pack. */
    Set<String> lacking();

    /** Whether it got to the boxes, or their books said on the way that somebody else has taken all of it. Otherwise the next one may get in. */
    default boolean empty() { return false; }
}
