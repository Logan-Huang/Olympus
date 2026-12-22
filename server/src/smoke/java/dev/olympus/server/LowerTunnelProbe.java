package dev.olympus.server;

import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Trial 14 recorded two miners walking the same horizontal run one block
 * apart vertically. Model the lower floor with and without a saved route. */
final class LowerTunnelProbe {
    private static final Agent RUNNER = new Agent("Hermes", "Hermes");
    private static final BlockPos START = new BlockPos(-26, -58, 36);
    private final String variant = System.getProperty("olympus.test.shaftReturn", "");
    private int ticks;
    private boolean invited;

    boolean selected() { return variant.equals("hermesFloor") || variant.equals("hermesLost"); }

    private static BlockPos floor(int z) {
        return new BlockPos(-26, -58 + Math.max(0, z - 83), z);
    }

    void prepare(MinecraftServer server) {
        if (variant.equals("hermesLost")) return;
        var path = new ArrayList<FieldNotes.Point>();
        for (int z = 93; z >= START.getZ(); z--) {
            var foot = floor(z);
            if (z >= 37 && z <= 83) foot = foot.above();
            path.add(new FieldNotes.Point(foot.getX(), foot.getY(), foot.getZ()));
        }
        var notes = new FieldNotes(1, path, List.of(), 0, true, 0, null, 0, List.of());
        try {
            Files.writeString(server.getWorldPath(LevelResource.ROOT).resolve("olympus-field-notes.json"),
                    new Gson().toJson(Map.of(RUNNER.id(), notes)), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) { throw new AssertionError(e); }
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Hermes");
        }
        var p = server.getPlayerList().getPlayer(RUNNER.id());
        if (p == null) return false;
        var inv = p.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            command.accept("mode Hermes manual");
            var level = server.overworld();
            for (int z = 30; z <= 94; z++) {
                var foot = floor(z);
                level.getChunkAt(foot);
                for (int x = -1; x <= 1; x++) for (int y = -1; y <= 3; y++) {
                    if (Protection.blocked(level, foot.offset(x, y, 0))) continue;
                    boolean tunnel = x == 0 && y >= 0 && y < 3 && z != 30 && z != 94;
                    level.setBlock(foot.offset(x, y, 0), (tunnel ? Blocks.AIR : Blocks.DEEPSLATE).defaultBlockState(), 2);
                }
            }
            p.snapTo(Vec3.atBottomCenterOf(START), 0, 0);
            p.connection.resetPosition();
            var stone = new ItemStack(Items.STONE_PICKAXE);
            var iron = new ItemStack(Items.IRON_PICKAXE);
            stone.setDamageValue(stone.getMaxDamage() - 31);
            iron.setDamageValue(iron.getMaxDamage() - 85);
            inv.add(stone);
            inv.add(iron);
            inv.add(new ItemStack(Items.DIAMOND));
            inv.add(new ItemStack(Items.CRAFTING_TABLE));
            inv.add(new ItemStack(Items.STICK, 2));
            for (int i = 5; i < 34; i++) inv.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        }
        if (ticks == 20) command.accept("mode Hermes civilization");
        if (ticks > 1400 || !p.isAlive() || p.getBlockY() < -58)
            throw new AssertionError("Stranded at " + p.blockPosition());
        if (ticks < 20 || !p.onGround() || !p.blockPosition().equals(floor(92))) return false;
        if (inv.countItem(Items.DIAMOND) != 1 || inv.countItem(Items.COBBLED_DEEPSLATE) != 29 * 64
                || inv.getItem(0).getDamageValue() != inv.getItem(0).getMaxDamage() - 31
                || inv.getItem(1).getDamageValue() != inv.getItem(1).getMaxDamage() - 85)
            throw new AssertionError("Lost the diamond or changed the existing passage");
        Olympus.LOG.info("LOWER_TUNNEL variant={} t={} at={} diamond=1", variant, ticks, p.blockPosition().toShortString());
        return true;
    }
}
