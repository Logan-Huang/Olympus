package dev.olympus.server;

import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The two shores of a generated world where six of the crew stood, by the height of the highest block of each column. The sea ends at 62. */
class DryGroundTest {
    private record Coast(int west, int north, List<String> rows) implements HolePlan.Ground {
        private int top(int x, int z) {
            if (z < north || z >= north + rows.size() || x < west) return 0;
            var row = rows.get(z - north).trim().split(" +");
            return x - west >= row.length || row[x - west].equals("~") ? 0 : Integer.parseInt(row[x - west]);
        }
        @Override public Kind kind(At at) {
            int top = top(at.x(), at.z());
            return top == 0 ? at.y() <= 62 ? Kind.WET : Kind.OPEN : at.y() <= top ? Kind.FIRM : Kind.OPEN;
        }
        /** By hand, and never where water would come in. */
        @Override public int cut(At at) {
            for (var side : HolePlan.Side.values()) if (kind(at.relative(side)) == Kind.WET) return HolePlan.NEVER;
            return kind(at.above()) == Kind.WET ? HolePlan.NEVER : 20;
        }
        @Override public boolean gift(At at) { return kind(at) == Kind.FIRM; }
        @Override public boolean loose(At at) { return false; }
    }

    private static final Coast FIRST = new Coast(138, 114, List.of(
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~",
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~",
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~",
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~",
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~ 64 65 65",
            " ~  ~  ~  ~  ~  ~  ~ 62 65 67 68 68 68",
            " ~  ~  ~  ~  ~  ~ 62 65 67 69 70 70 70",
            " ~  ~  ~  ~ 63 65 66 67 69 70 70 70 70",
            " ~  ~ 64 65 67 68 68 69 70 70 71 70 70",
            " ~ 65 67 68 69 69 70 70 70 70 71 71 70",
            "64 67 70 70 71 71 71 71 71 71 71 71 71",
            "65 68 70 71 71 71 71 71 71 71 71 71 71",
            "66 69 71 71 71 71 71 71 71 71 71 71 70"));
    private static final Coast SECOND = new Coast(154, 110, List.of(
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~",
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~",
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~",
            " ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~  ~",
            " ~  ~  ~  ~ 64 64 65 65 64 64  ~  ~  ~  ~",
            " ~  ~ 64 65 66 67 68 67 67 66 66 65 64 63",
            " ~ 65 67 68 69 69 70 69 69 69 68 68 67 66",
            "65 67 68 69 69 69 70 70 69 69 69 68 68 68",
            "68 68 69 69 69 70 70 70 70 69 69 69 69 69",
            "69 69 70 70 70 70 70 70 70 70 70 70 70 70",
            "70 70 70 70 70 70 70 70 70 70 70 70 70 71"));

    private static void ledge(Coast coast, int x, int y, int z) {
        var at = new At(x, y, z);
        assertFalse(HolePlan.pocket(coast, at).hole(), "with the sea for ground it is open country");
        var dry = new DryGround(coast);
        var pocket = HolePlan.pocket(dry, at);
        assertTrue(pocket.hole());
        for (int supply : new int[] {0, 6}) {
            var plan = new HolePlan(dry, supply, 0, 0, 1).above(y + 1).find(at, pocket);
            assertTrue(plan != null && plan.open(), at + " with " + supply + " blocks");
            assertTrue(plan.steps().getLast().to().y() > y, "up the bank");
            assertTrue(plan.steps().stream().noneMatch(step -> coast.kind(step.to()) == Kind.WET), "and not through the water");
        }
    }

    @Test void aLedgeAtTheFootOfABankIsAHoleOnceTheSeaIsNoGround() {
        ledge(FIRST, 144, 63, 120);
        ledge(FIRST, 142, 64, 121);
        ledge(FIRST, 145, 63, 119);
        ledge(FIRST, 141, 66, 122);
        ledge(SECOND, 160, 66, 114);
        ledge(SECOND, 158, 65, 114);
    }

    /** Four blocks higher the same coast is open country with and without the sea. */
    @Test void upTheBankNobodyIsHeld() {
        assertFalse(HolePlan.pocket(new DryGround(FIRST), new At(146, 71, 124)).hole());
        assertFalse(HolePlan.pocket(new DryGround(SECOND), new At(160, 71, 118)).hole());
    }

    /** Off a sandbank the way is a swim. Nobody piles blocks up there. */
    @Test void aSandbankIsNoLedge() {
        var bank = new Coast(0, 0, List.of("~ ~ ~ ~ ~ ~", "~ ~ 62 62 ~ ~", "~ ~ 62 63 ~ ~", "~ ~ ~ ~ ~ ~", "~ ~ ~ 70 70 70"));
        var at = new At(2, 63, 1);
        var dry = new DryGround(bank);
        for (int supply : new int[] {0, 6}) {
            var plan = new HolePlan(dry, supply, 0, 0, 1).above(at.y() + 1).find(at, HolePlan.pocket(dry, at));
            assertTrue(plan == null || !plan.open(), "with " + supply + " blocks");
        }
    }
}
