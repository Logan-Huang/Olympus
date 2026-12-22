package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** Rebuild the trial's first eight supports below Y44. Both streams and
 * the diorite roof above Athena are generated terrain, opened by her pick. */
final class AthenaPoolProbe {
    private static final Agent ATHENA = new Agent("Athena", "Athena");
    private static final BlockPos LIP = new BlockPos(-61, 48, 41);
    private final boolean north = "athenaNorth".equals(System.getProperty("olympus.test.shaftReturn"));
    private int ticks, started, wet, dry, retries, pinned;
    private boolean matched;
    private Tasks.Completion done;
    private CaveAscent work;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            command.accept("spawn Athena");
            return false;
        }
        if (!(server.getPlayerList().getPlayer(ATHENA.id()) instanceof EntityPlayerMPFake p)) return false;
        var level = p.level();
        var inv = p.getInventory();
        if (started == 0) {
            started = ticks;
            command.accept("mode Athena manual");
            level.getChunkAt(LIP);
            if (Civilization.miner(ATHENA) || !level.getFluidState(LIP.north(2)).isSource()
                    || !level.getFluidState(LIP.west(3).above()).isSource())
                throw new AssertionError("Expected a non-miner under the two natural inlets");
            for (int y = 5; y <= 12; y++)
                level.setBlockAndUpdate(LIP.below(y), Blocks.COBBLESTONE.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(LIP.below(4)));
            p.connection.resetPosition();
            var iron = new ItemStack(Items.IRON_PICKAXE);
            iron.setDamageValue(iron.getMaxDamage() - 78);
            var spare = new ItemStack(Items.STONE_PICKAXE);
            spare.setDamageValue(spare.getMaxDamage() - 34);
            inv.setItem(0, iron);
            inv.setItem(1, spare);
            inv.setItem(2, new ItemStack(Items.CRAFTING_TABLE));
            inv.setItem(3, new ItemStack(Items.OAK_PLANKS, 32));
            inv.setItem(4, new ItemStack(Items.STICK, 2));
            inv.setItem(5, new ItemStack(Items.COBBLESTONE, 24));
            inv.setItem(6, new ItemStack(Items.DIORITE, 8));
            for (int i = 7; i < 33; i++) inv.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setHealth(11.72f);
            p.getFoodData().setFoodLevel(10);
            p.getFoodData().setSaturation(0);
            return false;
        }
        int elapsed = ticks - started;
        if (elapsed < 40) return false;
        var tasks = StockProbe.tasks();
        // A paid seal can block the old checkpoint. Request a new job
        // from the actual landing, without moving the player or refilling.
        if (done != null && dry >= 25 && retries < 3) {
            if (!"failed".equals(done.status()) || !done.detail().startsWith("unsafe return route"))
                throw new AssertionError("Unexpected pool completion " + done);
            Olympus.LOG.info("ATHENA_REPLAN t={} reason={} at={}", elapsed, done.detail(), p.position());
            work = null;
            done = null;
            retries++;
        }
        if (work == null) {
            work = CaveAscent.rescue(p, tasks, (north ? 2 : 1) + retries, true);
            if (work == null) throw new AssertionError("Unable to start " + p.position());
            tasks.start(ATHENA, p, UUID.randomUUID(), work, result -> done = result);
        }
        if (p.isInWater()) { wet++; dry = 0; }
        else if (p.onGround() && wet > 0) dry++;
        if (p.isInWater() && p.blockPosition().equals(LIP)) {
            pinned++;
            int pick = inv.getItem(0).getMaxDamage() - inv.getItem(0).getDamageValue();
            if (pinned == 1) Olympus.LOG.info("ATHENA_POOL t={} at={} work={} pick={}",
                    elapsed, p.position(), tasks.state(ATHENA), pick);
            matched |= pick == (north ? 74 : 71) && tasks.state(ATHENA).contains(north ? "3 steps" : "4 steps");
        }
        if (!p.isAlive() || p.getHealth() < 11.7 || elapsed > 1700 || wet == 0 && (done != null || p.getBlockY() > 55))
            throw new AssertionError("Pool " + p.position() + " wet=" + wet + " job=" + done);
        if (dry < 50 || !p.onGround() || p.isInLiquid() || p.getBlockY() < LIP.getY() + 4) return false;
        int used = p.getStats().getValue(Stats.ITEM_USED, Items.COBBLESTONE);
        // The north inlet first wets the lower step, before she rises to the lip.
        if (!matched || wet < 120 || !north && pinned < 60 || used < (north ? 5 : 6)
                || !level.getFluidState(LIP.north(2)).isSource() || !level.getFluidState(LIP.west(3).above()).isSource()
                || !level.getBlockState(LIP.north()).is(Blocks.COBBLESTONE)
                || !level.getBlockState(LIP.west(north ? 2 : 1).above()).is(Blocks.COBBLESTONE)
                || !north && !level.getBlockState(LIP.west()).is(Blocks.COBBLESTONE)
                || !p.getOffhandItem().is(Items.SHIELD) || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE)
                || inv.countItem(Items.IRON_PICKAXE) != 1 || inv.countItem(Items.STONE_PICKAXE) != 1)
            throw new AssertionError("Unexpected pool exit pinned=" + pinned + " matched=" + matched + " used=" + used);
        Olympus.LOG.info("ATHENA_DRY t={} wet={} pinned={} at={} hp={} retries={} used={}",
                elapsed, wet, pinned, p.position(), p.getHealth(), retries, used);
        return true;
    }
}
