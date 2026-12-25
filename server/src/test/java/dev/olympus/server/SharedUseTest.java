package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SharedUseTest {
    private final SharedUse<String, Object> use = new SharedUse<>();
    private final Object iris = new Object(), atlas = new Object(), packer = new Object();

    @Test void twoAtOneTable() {
        use.join("table", iris);
        use.join("table", atlas);
        assertTrue(use.others("table", iris));
        assertTrue(use.others("table", packer));
        assertFalse(use.others("another", packer));
    }

    @Test void whoeverIsAloneThereMayTakeItDown() {
        use.join("table", iris);
        use.join("table", iris);
        assertFalse(use.others("table", iris));
        assertTrue(use.others("table", packer));
    }

    @Test void afterTheLastOneHasLeftItIsFree() {
        use.join("table", iris);
        use.join("table", atlas);
        use.join("another", iris);
        use.leave(iris);
        assertTrue(use.others("table", packer));
        assertFalse(use.others("another", packer));
        use.leave(atlas);
        assertFalse(use.others("table", packer));
        use.leave(atlas);
    }
}
