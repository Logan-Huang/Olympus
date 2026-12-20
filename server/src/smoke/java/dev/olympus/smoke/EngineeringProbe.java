package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated components, portal and mob fixtures. All machine placements and cuts belong to Atlas. */
final class EngineeringProbe {
    private int ticks;
    private int built;
    private int emptied;
    private int attempts;
    private int lastSpawn;
    private BlockPos origin;
    private Mob mob;
    private int killed;
    private boolean entered;
    private boolean pulse;

    boolean tick(MinecraftServer server, Consumer<String> command, int phase) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        var level = p.level();
        var inv = p.getInventory();
        boolean gold = phase == 52;
        boolean fault = phase == 53;
        boolean signal = phase == 50 || fault;
        String order = signal ? "work Atlas redstone" : gold ? "work Atlas gold_farm" : "work Atlas mob_farm";
        if (++ticks == 1) {
            check(inv.isEmpty(), "Unexpected stock");
            server.tickRateManager().setTickRate(80);
            origin = p.blockPosition().north().east(signal ? 1 : 0);
            command.accept(order);
        }
        if (ticks == 10) {
            check(inv.isEmpty() && level.getBlockState(origin).isAir(), "Built without materials");
            if (gold) {
                inv.setItem(0, new ItemStack(Items.BARREL));
                inv.setItem(1, new ItemStack(Items.HOPPER));
                inv.setItem(2, new ItemStack(Items.COBBLESTONE, 12));
                inv.setItem(3, new ItemStack(Items.OAK_FENCE, 5));
                inv.setItem(4, new ItemStack(Items.OAK_TRAPDOOR));
                inv.setItem(5, new ItemStack(Items.TURTLE_EGG));
                inv.setItem(6, new ItemStack(Items.WITHER_ROSE));
                inv.setItem(7, new ItemStack(Items.SOUL_SAND));
                portal(level, origin.south(10));
            } else {
                level.setBlockAndUpdate(p.blockPosition().south(3), Blocks.CRAFTING_TABLE.defaultBlockState());
                inv.setItem(0, new ItemStack(Items.OAK_LOG, signal ? 10 : 12));
                inv.setItem(1, new ItemStack(Items.IRON_INGOT, signal ? 15 : 5));
                inv.setItem(2, new ItemStack(Items.COBBLESTONE, signal ? 8 : 12));
                if (signal) {
                    inv.setItem(3, new ItemStack(Items.STONE, 6));
                    inv.setItem(4, new ItemStack(Items.REDSTONE, 10));
                    inv.setItem(6, new ItemStack(Items.GLOWSTONE));
                } else {
                    inv.setItem(3, new ItemStack(Items.TURTLE_EGG));
                    inv.setItem(4, new ItemStack(Items.SOUL_SAND));
                }
            }
            command.accept(order);
        }
        if (signal && ticks == 25) {
            check(inv.countItem(Items.OAK_LOG) == 10 && inv.countItem(Items.IRON_INGOT) == 15
                    && inv.countItem(Items.REDSTONE) == 10 && level.getBlockState(origin).isAir(),
                    "Incomplete recipe chain spent materials");
            inv.setItem(5, new ItemStack(Items.QUARTZ));
            command.accept(order);
        }
        if (ticks % 100 == 0 && built == 0) command.accept("inspect Atlas");
        check(ticks < 5500 && (built != 0 || ticks < 1200), "No verified output");
        if (ticks < 20) return false;
        if (fault) {
            if (built == 0) {
                if (!level.getBlockState(origin).is(Blocks.BARREL)) return false;
                level.setBlockAndUpdate(origin.east(4), Blocks.REDSTONE_BLOCK.defaultBlockState());
                built = ticks;
            }
            check(container(level, origin).isEmpty() && level.getBlockState(origin.west()).isAir()
                    && inv.countItem(Items.HOPPER) == 3, "Installed a hopper despite the short");
            return ticks - built > 65 && lit(level) && p.containerMenu == p.inventoryMenu;
        }
        if (signal) {
            if (built == 0) {
                if (level.getBlockState(origin).is(Blocks.BARREL) && level.getBlockState(origin.west()).isAir()
                        && container(level, origin).countItem(Items.HOPPER) == 1 && lit(level)) pulse = true;
                if (!level.getBlockState(origin.west().south().above()).is(Blocks.HOPPER)) return false;
                check(pulse && container(level, origin).isEmpty(), "Missing builder's output test or lost hopper");
                check(inv.countItem(Items.IRON_INGOT) == 0 && inv.countItem(Items.REDSTONE) == 0
                        && inv.countItem(Items.OAK_LOG) == 0 && inv.countItem(Items.HOPPER) == 0,
                        "Components not consumed");
                check(!lit(level), "Unexpected signal from empty output");
                container(level, origin.west().above(2)).setItem(0, new ItemStack(Items.RAW_IRON));
                container(level, origin.west().south().above()).setItem(0, new ItemStack(Items.COAL));
                built = ticks;
            }
            if (emptied != 0) return ticks > emptied + 8 && !lit(level);
            if (lit(level) && container(level, origin).countItem(Items.IRON_INGOT) == 1) {
                var outlet = container(level, origin);
                check(outlet.removeItem(0, 1).is(Items.IRON_INGOT), "Unexpected furnace output");
                outlet.setChanged();
                emptied = ticks;
            }
            return false;
        }
        if (built == 0) {
            if (!level.getBlockState(origin.east().above(2)).is(Blocks.TURTLE_EGG)) return false;
            check(inv.countItem(Items.COBBLESTONE) == 0 && inv.countItem(Items.OAK_FENCE) == (gold ? 0 : 2)
                    && inv.countItem(Items.TURTLE_EGG) == 0 && inv.countItem(Items.HOPPER) == 0,
                    "Missing material payment");
            check(level.getBlockState(origin.above(2)).getValue(TrapDoorBlock.OPEN), "Trapdoor closed");
            built = ticks;
        }
        if (ticks == built + 24) {
            command.accept("stop Atlas");
            // Isolate the lure from attack targeting. Keep the loaded arena within simulation distance.
            p.snapTo(Vec3.atBottomCenterOf(origin.south(45)));
            p.connection.resetPosition();
        }
        if (ticks < built + 35) return false;
        check(level.getBlockState(origin.east().above(2)).is(Blocks.TURTLE_EGG), "Lure destroyed");
        if (mob != null) {
            entered |= mob.blockPosition().getX() == origin.getX() && mob.blockPosition().getZ() == origin.getZ()
                    && mob.getY() < origin.getY() + 2;
            if (!mob.isAlive()) {
                check(entered, "Death outside trap");
                killed++;
                mob = null;
            }
        }
        var loot = container(level, gold ? origin.north().below() : origin.north());
        int total = loot.countItem(gold ? Items.GOLD_NUGGET : Items.ROTTEN_FLESH);
        if (killed > 0 && total > 0) {
            LoggerFactory.getLogger("olympus-test").info("COLLECTOR gold={} built={} attempts={} kills={} loot={}",
                    gold, built, attempts, killed, total);
            return true;
        }
        if (mob == null && ticks - lastSpawn > 40 || ticks - lastSpawn > 650) {
            if (mob != null) mob.discard();
            mob = gold ? EntityTypes.ZOMBIFIED_PIGLIN.create(level, EntitySpawnReason.EVENT)
                    : EntityTypes.HUSK.create(level, EntitySpawnReason.EVENT);
            check(mob != null, "Mob fixture unavailable");
            mob.snapTo(Vec3.atBottomCenterOf(origin.west(8)), 0, 0);
            check(level.addFreshEntity(mob), "Spawn rejected");
            entered = false;
            attempts++;
            lastSpawn = ticks;
        }
        return false;
    }

    private static Container container(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof Container container) return container;
        throw new AssertionError("No container at " + pos.toShortString());
    }

    private boolean lit(ServerLevel level) {
        return level.getBlockState(origin.east(3)).getValue(BlockStateProperties.LIT);
    }

    private void portal(ServerLevel level, BlockPos base) {
        for (int x = -1; x <= 2; x++) {
            for (int y = -1; y <= 3; y++) {
                var state = x < 0 || x > 1 || y < 0 || y > 2 ? Blocks.OBSIDIAN.defaultBlockState()
                        : Blocks.NETHER_PORTAL.defaultBlockState().setValue(NetherPortalBlock.AXIS, Direction.Axis.X);
                level.setBlock(base.offset(x, y, 0), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
        check(level.getBlockState(base.above()).is(Blocks.NETHER_PORTAL), "Portal fixture did not form");
    }
}
