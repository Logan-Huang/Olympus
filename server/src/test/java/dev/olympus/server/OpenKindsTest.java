package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OpenKindsTest {
    private final OpenKinds open = new OpenKinds();
    private final Set<String> wall = new HashSet<>(List.of("oak_log", "glass"));
    private int looks;

    private boolean fit(int now, String... pack) {
        return open.fit(now, kinds -> {
            looks++;
            kinds.addAll(wall);
        }, List.of(pack)::contains);
    }

    @Test void onlySomebodyWithAPieceForAFreeCellLooksForAPlace() {
        assertTrue(fit(7, "dirt", "glass"));
        assertFalse(fit(7, "dirt", "oak_planks"));
        assertFalse(fit(7));
        assertEquals(1, looks, "once for the whole crew");
    }

    @Test void theNextTickLooksAgain() {
        assertFalse(fit(7, "oak_planks"));
        wall.remove("glass");
        wall.add("oak_planks");
        assertTrue(fit(8, "oak_planks"));
        assertFalse(fit(8, "glass"), "the last pane is in or taken");
        assertEquals(2, looks);
    }
}
