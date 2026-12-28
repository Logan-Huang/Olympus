package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

/** The boxes of the Depot at s09-deal5: panes close by, and logs across the room. */
class BoxOrderTest {
    private final BlockPos at = new BlockPos(136, 72, 137), glass = new BlockPos(134, 72, 139), logs = new BlockPos(133, 72, 142);

    private BlockPos first(Predicate<BlockPos> used, BlockPos barred) {
        return List.of(pick(logs, "oak_log", 64), pick(glass, "glass", 32)).stream().min(HomeStores.order(at, used, barred)).orElseThrow().box();
    }

    private static HomeStores.Pick pick(BlockPos box, String item, int count) { return new HomeStores.Pick(box, new HomeChest.Gift(item, count)); }

    @Test void theNearestBoxThatNobodyUses() {
        assertEquals(glass, first(box -> false, null));
        assertEquals(logs, first(glass::equals, null));
        assertEquals(glass, first(box -> true, null));
    }

    @Test void aBoxThatCouldNotBeClickedComesAfterTheOthers() {
        assertEquals(logs, first(box -> false, glass));
        assertEquals(glass, first(logs::equals, glass), "both have to be waited for");
        assertEquals(glass, List.of(pick(glass, "glass", 32)).stream().min(HomeStores.order(at, box -> false, glass)).orElseThrow().box(), "nothing else is left");
    }
}
