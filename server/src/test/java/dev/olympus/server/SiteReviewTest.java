package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SiteReviewTest {
    @Test void automaticDesignsRespectTheSurveyAndCommission() {
        assertEquals(List.of("hearthwest"), SiteReview.styles("hearthwest", 7, 7, SiteReview.Scope.COMMISSION));
        assertEquals(List.of("hearthwest", "hearth"), SiteReview.styles("hearthwest", 7, 7, SiteReview.Scope.TOWN));
        assertEquals(List.of("tide", "tidewest"), SiteReview.styles("tide", 15, 9, SiteReview.Scope.TOWN));
        assertEquals(List.of("japanese"), SiteReview.styles("japanese", 11, 7, SiteReview.Scope.TOWN));
        for (String style : List.of("hearth", "briarwest", "japanese", "rustic", "greek", "gothic")) {
            var options = SiteReview.styles(style, 7, 7, SiteReview.Scope.SETTLEMENT);
            assertEquals(style, options.getFirst());
            assertTrue(options.size() > 1 && options.size() <= 6);
            assertEquals(options.size(), new HashSet<>(options).size());
            assertTrue(options.stream().allMatch(s -> HouseStyle.accepts(s, 7, 7, "oak", 0)));
        }
    }

    @Test void surroundingsUseOnlyKnownChartPixelsAcrossChunkEdges() {
        int centerX = -9, centerZ = 7;
        var requested = new HashSet<String>();
        var grid = SurveyGrid.sample(centerX, centerZ, (cx, cz) -> {
            assertTrue(requested.add(cx + "," + cz), "Read each tile once");
            if (cx == 0 && cz == 1) return null;
            byte[] pixels = new byte[512];
            for (int i = 0; i < 256; i++) {
                int east = cx * 16 + i % 16 - centerX;
                int south = cz * 16 + i / 16 - centerZ;
                int color = east == -2 ? 12 : east == 2 ? 4 : south == -2 ? 64 : south == 4 ? 65 : 1;
                if (east == 0 && south == 2) continue; // Void.
                int height = color != 1 || east % 2 != 0 || south % 2 != 0 ? -64
                        : east == 12 ? 200 : east / 2 + south / 2 + 12;
                int pixel = (color << 9) | (height + 65);
                pixels[i * 2] = (byte) (pixel >>> 8);
                pixels[i * 2 + 1] = (byte) pixel;
            }
            return Base64.getEncoder().withoutPadding().encodeToString(pixels);
        });
        assertEquals(9, requested.size());
        assertEquals(13, grid.size());
        assertTrue(grid.stream().allMatch(row -> row.length() == 13));
        assertEquals("01234W6L89abz", grid.getFirst());
        assertEquals("TTTTTWTLTTTTT", grid.get(5));
        assertEquals("6789aWcLefghz", grid.get(6));
        assertEquals('?', grid.get(7).charAt(6));
        assertEquals("TTTTTWTLTTTTT", grid.get(8));
        assertTrue(grid.getLast().endsWith("??"));
        assertEquals(169, String.join("", grid).length());
    }

    @Test void unobservedSurroundingsAreOmitted() {
        assertNull(SurveyGrid.sample(0, 0, (cx, cz) -> null));
        assertNull(SurveyGrid.sample(0, 0, (cx, cz) -> Base64.getEncoder().encodeToString(new byte[512])));
    }

    @Test void compareOnlyMeasuredChoicesAndSupportCells() {
        var blueprint = Blueprint.cottage("rustic", 11, 7, "spruce", 0);
        var ground = new GroundPlan(blueprint);
        assertTrue(ground.cut(3, 6, 3));
        assertTrue(ground.dip(4, -2, false, true));
        assertTrue(ground.dip(6, 3, true, true));
        assertTrue(ground.dip(1, 0, true, false));
        var plan = ground.best(0, 0, 11, 7);
        var a = SiteReview.plot(11, 7, 3, 0, 0, 0, plan);
        var b = SiteReview.plot(11, 7, 3, 0, 0, 0, plan.otherSplit());
        assertEquals("???.....???", a.rows().getFirst());
        assertEquals("....F......", b.rows().get(1));
        assertEquals("...3.......", a.rows().getLast());
        assertEquals(".T.........", b.rows().get(3));
        assertEquals("......F....", a.rows().get(6));
        assertEquals("......T....", b.rows().get(6));
        assertEquals(2, plan.otherSplit().choice().supports());
        assertEquals(plan, plan.otherSplit().otherSplit());
        var changes = plan.fit(Blueprint.cottage("nordic", 11, 7, "spruce", 0));
        assertEquals(plan.tiles(), changes.tiles());
        assertEquals(3, changes.choice().cuts());
        var brief = new SiteReview.Brief(11, 7, 0, "spruce", List.of("rustic", "nordic"),
                "early", 0, 0, 0, false, List.of(a, b), null);
        assertNull(brief.surroundings());
        assertTrue(brief.accepts(new Protocol.Design("nordic", 11, 7, "spruce", 0, null, 1)));
        assertFalse(brief.accepts(new Protocol.Design("nordic", 11, 7, "spruce", 0, null, 2)));
        assertFalse(brief.accepts(new Protocol.Design("rustic", 11, 7, "oak", 0, null, 0)));
        assertFalse(brief.accepts(new Protocol.Design("rustic", 11, 7, "spruce", 2, null, 0)));
        assertFalse(brief.accepts(new Protocol.Design("medieval", 11, 7, "spruce", 0, null, 0)));
        assertFalse(brief.accepts(new Protocol.Design("rustic", 11, 7, "spruce", 0, null, null)));
        // A portal can only be voted on when one was offered, and an older controller may leave it out.
        var yes = new Protocol.Design("rustic", 11, 7, "spruce", 0, null, 0, null, null, null, true);
        assertFalse(brief.accepts(yes));
        var offered = new SiteReview.Brief(11, 7, 0, "spruce", List.of("rustic", "nordic"),
                "early", 0, 0, 0, false, List.of(a, b), null, true);
        assertTrue(offered.accepts(yes));
        assertTrue(offered.accepts(new Protocol.Design("rustic", 11, 7, "spruce", 0, null, 0)));
        // Null is left out of the request, so a review without an offer reads as it always did.
        assertNull(brief.portal());
    }
}
