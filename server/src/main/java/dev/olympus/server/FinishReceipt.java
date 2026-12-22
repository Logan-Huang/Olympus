package dev.olympus.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** Last confirmed placement, never ownership or permission to interact. Only
 * a verified survival action adds a receipt. Later eye rays can retire one. */
record FinishReceipt(int x, int y, int z, String item, String role, String facing) {
    private static final int LIMIT = Settlement.CAPACITY * 192;
    private static final Codec<FinishReceipt> ROW = RecordCodecBuilder.create(i -> i.group(
            Codec.intRange(-30000000,30000000).fieldOf("x").forGetter(FinishReceipt::x),
            Codec.intRange(-2048,2048).fieldOf("y").forGetter(FinishReceipt::y),
            Codec.intRange(-30000000,30000000).fieldOf("z").forGetter(FinishReceipt::z),
            Codec.string(1,64).fieldOf("item").forGetter(FinishReceipt::item),
            Codec.string(1,16).fieldOf("role").forGetter(FinishReceipt::role),
            Codec.string(0,5).fieldOf("facing").forGetter(FinishReceipt::facing)
    ).apply(i, FinishReceipt::new));
    static final SavedDataType<Archive> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("olympus","finishes"), () -> new Archive(List.of()),
            ROW.listOf(0,LIMIT).fieldOf("placements").xmap(Archive::new, a -> List.copyOf(a.entries.values())).codec(),
            DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    FinishReceipt {
        if (!item.matches("[a-z0-9_]{1,64}") || !Set.of("furniture","floor","path","hedge","flower","trim").contains(role)
                || !Set.of("north","east","south","west","").contains(facing))
            throw new IllegalArgumentException("Invalid finish receipt");
    }

    static Archive archive(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    static void record(ServerPlayer p, BlockPos pos, String role) {
        if (p.level() != p.level().getServer().overworld()) return;
        var state = p.level().getBlockState(pos);
        var facing = state.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING)
                .or(() -> state.getOptionalValue(BlockStateProperties.FACING)).orElse(null);
        var receipt = new FinishReceipt(pos.getX(),pos.getY(),pos.getZ(),
                BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(),role,
                facing != null && facing.getAxis().isHorizontal() ? facing.getName() : "");
        var data = archive(p.level());
        data.entries.putLast(pos.immutable(),receipt);
        if (data.entries.size() > LIMIT) data.entries.pollFirstEntry();
        data.revision++;
        data.setDirty();
    }

    static final class Archive extends SavedData {
        private final LinkedHashMap<BlockPos,FinishReceipt> entries = new LinkedHashMap<>();
        private final ArrayDeque<BlockPos> revisit = new ArrayDeque<>();
        private long revision;

        long revision() { return revision; }

        boolean paid(BlockPos pos, String role, String material) {
            var receipt = entries.get(pos);
            return receipt != null && receipt.role.equals(role)
                    && (material == null || receipt.item.equals(material));
        }

        Archive(List<FinishReceipt> rows) {
            for (var row : rows) entries.put(new BlockPos(row.x,row.y,row.z),row);
        }

        boolean paidFurniture(BlockPos pos) {
            var receipt = entries.get(pos);
            return receipt != null && receipt.role.equals("furniture");
        }

        boolean paidFloor(BlockPos pos) {
            var receipt = entries.get(pos);
            return receipt != null && receipt.role.equals("floor");
        }

        /** A removed fitting no longer produces an eye-ray hit. Check one
         * remembered location per observation, and only through clear space. */
        void revisit(ServerPlayer player) {
            if (entries.isEmpty()) return;
            if (revisit.isEmpty()) revisit.addAll(entries.keySet());
            var at = revisit.remove();
            if (!entries.containsKey(at) || player.blockPosition().distSqr(at) > 16 * 16 || !Protection.permits(player, at))
                return;
            var hit = Sight.ray(player, Vec3.atCenterOf(at));
            if (hit != null && (Sight.hits(hit, at) || hit.getType() == HitResult.Type.MISS))
                seen(at, player.level().getBlockState(at));
        }

        void seen(BlockPos pos, BlockState state) {
            var old = entries.get(pos);
            if (old != null && !BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(old.item)) {
                entries.remove(pos);
                revision++;
                setDirty();
            }
        }

        List<FinishReceipt> forHome(ProjectJournal.Entry home) {
            if (home == null || entries.isEmpty()) return List.of();
            var door = home.cells().stream().filter(b -> b.role() == Blueprint.Role.DOOR).findFirst().orElseThrow();
            var plot = Townscape.Plot.at(home.x(),home.y(),home.z(),home.width(),home.depth(),door);
            return entries.values().stream().filter(row -> {
                if (row.role.equals("floor") || row.role.equals("furniture")) return home.covers(row.x,row.y,row.z);
                int dx=row.x-plot.doorX(), dz=row.z-plot.doorZ();
                int forward=dx*plot.dx()+dz*plot.dz();
                int across=Math.abs(dx*plot.dz()-dz*plot.dx());
                if (row.role.equals("trim")) return forward >= 0 && forward <= 3 && row.y >= home.y()
                        && row.y <= home.y()+Blueprint.MAX_ESTATE_TOP
                        && across <= (plot.dx() == 0 ? home.width() : home.depth())/2+1;
                if (forward < 1 || forward > 3) return false;
                if (row.role.equals("path")) return row.y == home.y()-1 && across == 0;
                return row.y == home.y() && forward >= 2 && across >= 2
                        && across <= (plot.dx() == 0 ? home.width() : home.depth())/2;
            }).toList();
        }
    }
}
