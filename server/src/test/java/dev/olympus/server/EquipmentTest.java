package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class EquipmentTest {
    @Test void armorTakesPriorityOverTieBreakers() {
        var armor = new Equipment.Rating(6, 0, 0, 200);
        var weaker = new Equipment.Rating(5, 4, 1, 600);
        assertTrue(armor.compareTo(weaker) > 0);
        assertTrue(weaker.compareTo(armor) < 0);
    }

    @Test void sameArmorFavorsToughnessThenKnockbackResistanceThenDurability() {
        var ratings = new Equipment.Rating[] {
                new Equipment.Rating(3, 0, 0, 35),
                new Equipment.Rating(3, 0, 0, 105),
                new Equipment.Rating(3, 0, 0.1, 35),
                new Equipment.Rating(3, 2, 0, 35)
        };
        for (int i = 0; i < ratings.length; i++) {
            for (int j = 0; j < ratings.length; j++) {
                assertEquals(Integer.compare(i, j), Integer.signum(ratings[i].compareTo(ratings[j])));
            }
        }
    }
}
