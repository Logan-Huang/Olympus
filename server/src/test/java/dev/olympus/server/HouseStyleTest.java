package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.List;

import static dev.olympus.server.Blueprint.Role;
import static org.junit.jupiter.api.Assertions.*;

class HouseStyleTest {
    @ParameterizedTest
    @ValueSource(strings = {"medieval", "rustic", "modern", "nordic", "japanese", "fantasy", "greek", "gothic"})
    void completeEnvelopesHaveLegalSupportsAndSurviveRotations(String style) {
        for (int width : List.of(5, 7)) {
            for (int depth : List.of(5, 6, 7)) {
                var canonical = Blueprint.house(style, width, depth, "spruce", -1);
                assertTrue(canonical.house() && canonical.automatic());
                assertEquals(canonical.blocks().size(), canonical.materials().values().stream().mapToInt(i -> i).sum());
                assertTrue(canonical.materials().get("spruce_log") >= 12);
                assertTrue(canonical.materials().get("spruce_fence") >= 2);
                assertEquals(1, canonical.materials().get("spruce_door"));
                if (!style.equals("modern")) {
                    assertTrue(canonical.materials().containsKey("spruce_slab"));
                    if (!style.equals("japanese")) assertTrue(canonical.materials().containsKey("spruce_stairs"));
                }
                for (var b : canonical.blocks()) {
                    if (b.item().endsWith("_stairs") || b.item().endsWith("_slab")) {
                        assertTrue(b.y() >= 3);
                        assertFalse(canonical.blocks().stream().anyMatch(a -> a.x() == b.x() && a.z() == b.z() && a.y() > b.y()));
                    }
                }
                assertEquals(width / 2, canonical.door().x());
                assertNotEquals(Role.WINDOW, canonical.blocks().stream().filter(b -> b.x() == width / 2
                        && b.z() == canonical.depth() - 1 && b.y() == 1).findFirst().orElseThrow().role());
                for (int turn = 0; turn < 4; turn++) {
                    var rotated = Blueprint.house(style, width, depth, "spruce", turn);
                    assertFalse(rotated.automatic());
                    assertEquals(canonical.blocks(), rotated.rotate(-turn).blocks());
                    assertEquals(canonical.materials(), rotated.materials());
                    var earlier = new HashSet<Blueprint.Block>();
                    for (var block : rotated.blocks()) {
                        if (block.y() > 0) assertTrue(rotated.supports(block).stream().anyMatch(earlier::contains));
                        assertTrue(earlier.add(block));
                    }
                }
            }
        }
    }

    @Test void stylesChangeActualBlocks() {
        var variants = new HashSet<List<Blueprint.Block>>();
        for (String style : HouseStyle.STYLES) {
            if (style.equals("lodge")) {
                assertTrue(variants.add(Blueprint.house(style, 15, 9, "spruce", 0).blocks()));
                continue;
            }
            int side = style.equals("watchtower") ? 7 : 5;
            assertTrue(variants.add(Blueprint.house(style, side, side, "oak", 0).blocks()), style);
        }
        for (String wood : CraftPlan.woods()) {
            assertTrue(Blueprint.house("rustic", 5, 6, wood, 1).blocks().stream().allMatch(b -> b.item().startsWith(wood + "_")));
        }
    }

    @Test void towerAccessAndRailingSurviveEveryOrientation() {
        assertThrows(IllegalArgumentException.class, () -> Blueprint.house("watchtower", 5, 7, "oak", -1));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.house("watchtower", 7, 6, "oak", -1));
        for (int angle = 0; angle < 4; ++angle) {
            var plan = Blueprint.house("watchtower", 7, 7, "spruce", angle);
            assertTrue(plan.tower());
            var layout = new BuildLayout(plan, false);
            assertEquals(3, plan.materials().get("ladder"));
            assertEquals(3, plan.blocks().stream().filter(b -> b.role() == Role.RAILING).count());
            assertTrue(layout.upper(1).isEmpty());
            assertEquals(20, layout.upper(2).size());
            assertTrue(layout.local().blocks().stream().filter(b -> b.role() == Role.LADDER)
                    .allMatch(b -> b.x() == 5 && b.z() == 1 && b.y() >= 0 && b.y() <= 2));
            var damaged = plan.blocks().stream().filter(b -> b.role() != Role.LADDER || b.y() != 1).toList();
            assertThrows(IllegalArgumentException.class, () -> Blueprint.receipt(7, 7, damaged));
        }
    }

    @Test void invalidPromptsCannotChangeTheEnvelope() {
        assertThrows(IllegalArgumentException.class, () -> Blueprint.house("medieval", 6, 7, "oak", -1));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.house("gothic", 5, 8, "oak", -1));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.house("design /give", 5, 7, "oak", 0));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.house("rustic", 5, 5, "../oak", 3));
    }
}
