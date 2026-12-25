package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FieldMaterialsDigTest {
    /** Counted as what is in the pack in the end. Sixteen ingots in it are no reason not to go down for the other four. */
    @Test void aBatchComesOnTopOfWhatIsInThePack() {
        assertEquals(20, FieldMaterials.dig("iron_ingot", 16, 20));
        assertEquals(32, FieldMaterials.dig("iron_ingot", 16, 40));
        assertEquals(6, FieldMaterials.dig("diamond", 3, 9));
    }

    @Test void anEmptyPackGetsOneBatch() {
        assertEquals(16, FieldMaterials.dig("iron_ingot", 0, 40));
        assertEquals(5, FieldMaterials.dig("coal", 0, 5));
        assertEquals(1, FieldMaterials.dig("coal", 0, 0));
    }
}
