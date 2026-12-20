package dev.olympus.server;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HighHallTest {
    @Test void raisedHomesPreserveOldReceiptsAcrossEveryRotation() {
        for (int width : new int[]{7,11}) for (var style : HouseStyle.STYLES) {
            if (!HouseStyle.accepts(style, width, 7, "birch", 0) || style.equals("watchtower")) continue;
            var legacy = Blueprint.receipt(width, 7, HouseStyle.generate(style, width, 7, "birch"))
                    .onFootings(List.of(new Blueprint.Block(1, -1, 3, "oak_planks", Blueprint.Role.FOUNDATION)));
            for (int rotation = 0; rotation < 4; rotation++) {
                var old = legacy.rotate(rotation);
                assertFalse(old.raised());
                var plan = old.raiseHome();
                assertTrue(plan.raised());
                assertSame(plan, plan.raiseHome());
                assertEquals(old.door(), plan.door());
                assertEquals(old.blocks().stream().filter(b -> b.y() < 0).toList(),
                        plan.blocks().stream().filter(b -> b.y() < 0).toList());
                var receipt = Blueprint.receipt(plan.width(), plan.depth(), plan.blocks());
                assertTrue(receipt.raised());
                var local = new BuildLayout(receipt, false).local();
                assertEquals(legacy.raiseHome().blocks(), local.blocks());
                int deck = 0;
                for (var b : local.blocks()) {
                    if (b.y() == 3 && b.x() > 0 && b.x() < width - 1) ++deck;
                    if (b.y() == 2 && b.z() > 0 && b.z() < 6 && b.x() > 0 && b.x() < width - 1) {
                        assertEquals(11, width);
                        assertTrue(b.z() <= 3 || b.x() == 1 || b.x() == 9, "Low main hall");
                    }
                }
                assertEquals(7 * (width - 2), deck);
            }
        }
    }

    @Test void smallSheltersAndExactTimberFramesRemainUnmodified() {
        var starter = Blueprint.starter("oak");
        assertEquals(32, starter.blocks().size());
        assertFalse(starter.raised());
        assertThrows(IllegalArgumentException.class, starter::raiseHome);
        var exact = Blueprint.framed(7, 7, HouseStyle.generate("rustic", 7, 7, "oak"));
        assertTrue(exact.imported());
        assertFalse(exact.raised());
        assertThrows(IllegalArgumentException.class, exact::raiseHome);
    }
}
