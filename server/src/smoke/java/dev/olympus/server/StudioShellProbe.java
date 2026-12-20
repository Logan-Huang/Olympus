package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.LoggerFactory;

/** Phase 64 only. Compare paid cells with the initial contract, independently of the final receipts. */
public final class StudioShellProbe {
    private StudioShellProbe() {}

    public static void checkTimber(ServerLevel level, BlockPos origin, String style, int span, String species,
                                   boolean studio, boolean sandstone, boolean slate) {
        var plan = Blueprint.cottage(style, span, span == 15 ? 9 : 7, species, 0);
        if (studio && (sandstone || slate)) plan = StudioHouses.finish(plan,
                new Protocol.Finish(sandstone ? "sandstone" : "mixed", slate ? "cobbled_deepslate" : "mixed"));
        int checked = 0;
        for (var b : plan.blocks()) {
            if (b.role() == Blueprint.Role.LIGHT) continue;
            if (!studio && !b.item().startsWith(species + "_")
                    && !b.item().startsWith(species.equals("birch") ? "spruce_" : "oak_")) continue;
            var pos = origin.offset(b.x(), b.y(), b.z());
            String placed = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
            if (!studio && StudioMasonry.material(placed) && StudioMasonry.roofCut(b)) continue;
            if (!b.item().equals(placed))
                throw new AssertionError("Replaced " + b.item() + " with " + placed + " at " + pos);
            checked++;
        }
        if (checked <= 45) throw new AssertionError("Insufficient paid cells");
        LoggerFactory.getLogger("olympus-test").info("STUDIO_TIMBER primary={} checked={} strict={}", species, checked, studio);
    }
}
