package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** Recover from two ridge incidents involving a healthy and an injured walker. */
final class RidgeWalkerProbe {
    private static final BlockPos HOME = new BlockPos(7, 104, -21);
    private final boolean hurt = "ridgeHurt".equals(System.getProperty("olympus.test.shaftReturn"));
    private final boolean powder = "ridgePowder".equals(System.getProperty("olympus.test.shaftReturn"));
    private final String worker = hurt ? "Hephaestus" : "Ares";
    private final BlockPos start = hurt ? new BlockPos(124, 143, -13)
            : powder ? new BlockPos(177, 147, -29) : new BlockPos(179, 151, -29);
    private final float health = hurt ? 4 : 15.92F;
    private final RecoverySearch search = new RecoverySearch();
    private boolean invited;
    private int ticks;
    private Skill job;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn " + worker);
        }
        if (!(server.getPlayerList().getPlayerByName("AI." + worker) instanceof EntityPlayerMPFake p)) return false;
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            var plan = Blueprint.cottage("hearth", 7, 7, "oak", 0);
            var home = new ProjectJournal.Entry(1, "Hearth house", "built", 4, 104, -20, 7, 7,
                    List.of("Atlas", "Hermes", "Athena"), plan.blocks(),
                    IntStream.range(0, plan.blocks().size()).boxed().toList());
            tasks.settlement.record(home);
            var level = p.level();
            level.getChunkAt(start);
            if (powder) {
                for (int j = 0; j < 4; j++) {
                    if (!level.getBlockState(start.above(j)).is(Blocks.POWDER_SNOW))
                        throw new AssertionError("Missing natural powder column at the recorded incident");
                }
            }
            if (hurt) {
                // The last westbound treads turn north beneath a spruce trunk.
                for (int i = 0; i <= 5; i++) {
                    var at = start.south().below(2 + i).east(i);
                    for (int j = 0; j < 3; j++) level.setBlockAndUpdate(at.above(j), Blocks.AIR.defaultBlockState());
                }
                for (int j = 0; j < 3; j++) level.setBlockAndUpdate(start.above(j), Blocks.AIR.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            var pack = p.getInventory();
            var pick = new ItemStack(Items.STONE_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - (hurt ? 8 : 108));
            pack.setItem(0, pick);
            pack.setItem(1, new ItemStack(Items.CRAFTING_TABLE));
            pack.setItem(2, new ItemStack(Items.OAK_PLANKS, hurt ? 2 : 4));
            pack.setItem(3, new ItemStack(Items.STICK, hurt ? 3 : 2));
            if (hurt) pack.setItem(4, new ItemStack(Items.DIAMOND, 2));
            for (int slot = hurt ? 5 : 4; slot < (hurt ? 28 : 23); slot++) pack.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setHealth(health);
            p.getFoodData().setFoodLevel(hurt ? 16 : 15);
        }
        if (ticks < 20) return false;
        if (!p.isAlive() || p.getHealth() < health || !p.getOffhandItem().is(Items.SHIELD)
                || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                || hurt && p.getInventory().countItem(Items.DIAMOND) != 2)
            throw new AssertionError("Lost equipment or health at " + p.position());
        if (powder) {
            if (ticks > 350) throw new AssertionError("Frozen at " + p.position());
            if (p.isInPowderSnow || p.getTicksFrozen() != 0 || !p.onGround() || p.getBlockY() < start.getY() + 4) return false;
            if (p.getInventory().countItem(Items.COBBLESTONE) != 19 * 64 - 4) throw new AssertionError("Unexpected rescue cost");
            Olympus.LOG.info("POWDER_EXIT tick={} at={} hp={}", ticks, p.position(), p.getHealth());
            return true;
        }
        if (p.getTicksFrozen() != 0) throw new AssertionError("Walked into powder during crossing at " + p.position());
        if (ticks == 20) {
            Olympus.LOG.info("RIDGE_START at={} {}", p.blockPosition(), CaveAscent.landingView(p));
            if (!hurt) job = new LoadedReturn(tasks, HOME);
        }
        if (hurt) search.tick(p, tasks, tasks.settlement, false, ticks, ticks);
        else if (Solo.tick(job, p) != Skill.Outcome.RUNNING) throw new AssertionError("Failed at " + p.position() + " " + job.detail());
        if (ticks % 200 == 0) Olympus.LOG.info("RIDGE_STEP tick={} at={} {}", ticks, p.position(), hurt ? search.detail() : job.detail());
        if (p.getBlockX() <= start.getX() - 16 && p.onGround() && p.level().canSeeSky(p.blockPosition())) {
            if (!hurt && p.getInventory().countItem(Items.COBBLESTONE) >= 19 * 64)
                throw new AssertionError("No stone spent on the ridge crossing");
            if (hurt && !p.level().getBlockState(start.above(3)).is(Blocks.SPRUCE_LOG))
                throw new AssertionError("Damaged the tree during the climb");
            if (hurt) search.stop(p);
            else job.stop(p);
            Olympus.LOG.info("RIDGE_RETURN at={} ticks={} hp={}", p.blockPosition(), ticks, p.getHealth());
            return true;
        }
        if (ticks > 2600) throw new AssertionError("Failed landing at " + p.position());
        return false;
    }
}
