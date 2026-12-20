package dev.olympus.server;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class GalleryBackingTest {
    private static Blueprint.Block beam(int y) {
        return new Blueprint.Block(0,y,0,"oak_log",Blueprint.Role.POST);
    }

    @Test void studioSkirtOrThreePostsCanSupportTheReturnClimb() {
        assertTrue(GalleryFrame.ladderBacking(List.of(beam(0),beam(1),beam(2))));
        for (var item : List.of("oak_planks","cobblestone")) {
            var foot = new Blueprint.Block(0,0,0,item,Blueprint.Role.WALL);
            assertTrue(GalleryFrame.ladderBacking(List.of(foot,beam(1),beam(2))));
            assertFalse(GalleryFrame.ladderBacking(List.of(foot,beam(1))));
            assertFalse(GalleryFrame.ladderBacking(List.of(foot,beam(2),beam(1))));
        }
        assertFalse(GalleryFrame.ladderBacking(List.of(
                new Blueprint.Block(0,0,0,"oak_fence",Blueprint.Role.WINDOW),beam(1),beam(2))));
    }
}
