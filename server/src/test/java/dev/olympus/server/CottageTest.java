package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import static org.junit.jupiter.api.Assertions.*;

final class CottageTest {
    @Test void measuredKitsAndReachableGableCourses() {
        for (var style : HouseStyle.STYLES) for (int width : List.of(7, 11)) {
            if (!Cottage.supported(style, width, 7) || !HouseStyle.accepts(style, width, 7, "oak", 0)) continue;
            var plan = Blueprint.cottage(style,width,7,"oak",-1);
            assertEquals(6, plan.surveyTop());
            var layout = new BuildLayout(plan,false);
            var first = Blueprint.receipt(width, 7, Cottage.firstEdition(style, width, "oak"));
            assertEquals(first.blocks().size(), plan.blocks().size());
            assertTrue(plan.blocks().stream().anyMatch(b -> b.z() == 0 && b.y() == 3 && b.x() == width / 2
                    && b.role() == Blueprint.Role.WINDOW));
            assertEquals(2, plan.blocks().stream().filter(b -> b.z() == 0 && b.y() == 3
                    && Math.abs(b.x() - width / 2) == 1 && b.role() == Blueprint.Role.POST).count());
            for (var turn : List.of(0, 1, 2, 3)) {
                var previous = first.rotate(turn);
                assertEquals(previous.blocks(),
                        Blueprint.receipt(previous.width(), previous.depth(), previous.blocks()).blocks());
            }
            long lower = plan.blocks().stream().filter(b -> b.y() <= 2 && b.x() != 0 && b.x()!=width-1
                    && (b.role()!=Blueprint.Role.LIGHT || b.x()==width/2)).count();
            assertTrue(plan.blocks().size() >= (width == 7 ? 181 : 300));
            assertEquals(12, plan.blocks().stream().filter(b -> b.y() == 3 && (b.x() == 0 || b.x() == width - 1)
                    && b.z() > 0 && b.item().endsWith("_slab")).count());
            assertEquals(7, plan.blocks().stream().filter(b -> b.x() == width / 2 && b.y() == 6).count());
            assertTrue(plan.blocks().stream().filter(b -> b.role() == Blueprint.Role.WINDOW).count() >= 10);
            var seen = new HashSet<Blueprint.Block>();
            for (int i : List.of(0,1,2)) {
                int logs = HouseTimber.reserve(layout.cost(i),List.of(),i==0).logs();
                assertTrue(logs <= 64, style + " kit " + i);
                if (i > 0 && width == 11 && style.equals("rustic"))
                    assertEquals(i == 1 ? 188 : 215,
                            lower + layout.lower(layout.columns(i).getLast(),Set.of()).size() + layout.upper(i).size());
                for (int x : layout.columns(i)) seen.addAll(layout.lower(x,Set.of()));
                for (var b : HouseWork.roofOrder(layout,i)) {
                    assertTrue(plan.supports(b).stream().anyMatch(seen::contains), style+" at "+b);
                    assertTrue(seen.add(b));
                }
            }
            assertEquals(Set.copyOf(plan.blocks()),seen);
            for (int i=0;i<4;i++) {
                var rotated=plan.rotate(i);
                assertEquals(rotated.blocks(),Blueprint.receipt(rotated.width(),rotated.depth(),rotated.blocks()).blocks());
                assertEquals(plan.blocks(), new BuildLayout(rotated,false).local().blocks());
            }
        }
    }
}
