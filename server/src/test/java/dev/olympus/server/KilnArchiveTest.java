package dev.olympus.server;

import com.mojang.serialization.JsonOps;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KilnArchiveTest {
    @Test void furnacesOfASiteSurviveARestart() {
        var archive = new KilnArchive(List.of());
        archive.add(new BlockPos(7, 65, -4), new BlockPos(20, 65, 0), new BlockPos(8, 65, -4));
        archive.add(new BlockPos(1, 65, 1), new BlockPos(1, 65, 1), new BlockPos(2, 65, 1));
        archive.remove(new BlockPos(1, 65, 1));
        var saved = KilnArchive.CODEC.encodeStart(JsonOps.INSTANCE, archive).getOrThrow();
        assertEquals(List.of(new KilnArchive.Stand(new BlockPos(7, 65, -4), new BlockPos(20, 65, 0), new BlockPos(8, 65, -4))),
                KilnArchive.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow().stands());
    }

    @Test void theOldestGoesFirstWhenTheListIsFull() {
        var archive = new KilnArchive(List.of());
        for (int i = 0; i <= KilnArchive.LIMIT; i++) archive.add(new BlockPos(i, 65, 0), BlockPos.ZERO, BlockPos.ZERO);
        assertEquals(KilnArchive.LIMIT, archive.stands().size());
        assertEquals(1, archive.stands().getFirst().at().getX());
    }
}
