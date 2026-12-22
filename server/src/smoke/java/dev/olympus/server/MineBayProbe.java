package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.HashSet;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Isolated phase 25. A full miner starts at a two-block tunnel face with no chest. */
final class MineBayProbe {
    private static final BlockPos HERE = new BlockPos(12, -53, 12);
    private final Agent miner = new Agent("Hades", "Hades");
    private final MineTrail trail = new MineTrail();
    private final boolean bare = !Boolean.getBoolean("olympus.test.mineBay");
    private final boolean crossing = "crossing".equals(System.getProperty("olympus.test.mineBay"));
    private final boolean shield = crossing || "shield".equals(System.getProperty("olympus.test.mineBay"));
    private final boolean rock = shield || "rock".equals(System.getProperty("olympus.test.mineBay"));
    private int ticks, phase;
    private boolean pickup;
    private Skill work;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null) return false;
        var level = server.overworld();
        var inv = p.getInventory();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(200);
            for (var b : BlockPos.betweenClosed(HERE.offset(-2,-1,-1), HERE.offset(2,2,36))) {
                boolean open = b.getX() == HERE.getX() && b.getZ() >= HERE.getZ()
                        && b.getY() >= HERE.getY() && b.getY() <= HERE.getY()+1;
                level.setBlock(b, (open ? Blocks.AIR : Blocks.DEEPSLATE).defaultBlockState(), 2);
            }
            if (crossing) for (int step = 0; step < 3; ++step)
                for (int side : new int[]{-1, 1})
                    level.setBlock(HERE.south(step).east(side).above(), Blocks.DEEPSLATE_IRON_ORE.defaultBlockState(), 2);
            for (int i = 35; i >= 0; i--) trail.record(HERE.south(i));
            trail.departure(0);
            p.snapTo(Vec3.atBottomCenterOf(HERE), 0, 0);
            p.connection.resetPosition();
            if (!inv.isEmpty()) throw new AssertionError("Unexpected supplies");
            inv.setItem(0, new ItemStack(bare ? Items.GRAVEL : Items.CRAFTING_TABLE));
            inv.setItem(1, new ItemStack(Items.OAK_PLANKS, bare ? 16 : 12));
            inv.setItem(2, new ItemStack(Items.DIAMOND_PICKAXE));
            inv.setItem(3, new ItemStack(Items.STONE_PICKAXE));
            for (int i = 4; i < 33; i++)
                inv.setItem(i, new ItemStack(i < 8 ? Items.COBBLED_DEEPSLATE : i < 11 && !rock ? Items.COAL : Items.GRAVEL, 64));
            inv.setItem(33, new ItemStack(Items.DIAMOND, 2));
            if (shield) {
                p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                for (int i = 4; i < 25; i++) inv.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
                inv.setItem(25, new ItemStack(Items.ANDESITE, 12));
                inv.setItem(26, new ItemStack(Items.DIORITE, 64));
                inv.setItem(27, new ItemStack(Items.GRANITE, 23));
                inv.setItem(28, new ItemStack(Items.TUFF, 59));
            }
        }
        if (ticks < 10) return false;
        if (work == null) {
            work = switch (phase) {
                case 0 -> tasks.mineStore.stash(miner, p, tasks, trail);
                case 1 -> tasks.furnishings.donate(miner, p, tasks, new HomeChest.Gift("diamond", 5));
                case 2 -> tasks.furnishings.withdraw(miner, p, tasks, new HashSet<>(), new StockRun.Need(0, 0, "diamond", 3));
                case 3 -> tasks.craft("unpack_coal", 1);
                case 4, 5 -> FieldKit.plan(miner, p, tasks, net.minecraft.core.Direction.NORTH, trail, false, 0).action();
                case 6 -> new Walk(HERE, 0.3, true);
                default -> throw new AssertionError("Unexpected stage");
            };
            if (work == null) throw new AssertionError("No job for phase " + phase + " " + p.position());
        }
        var result = Solo.tick(work, p);
        if (shield && !p.getOffhandItem().is(Items.SHIELD)) throw new AssertionError("Displaced shield");
        if (!pickup && phase == 0 && p.containerMenu instanceof net.minecraft.world.inventory.ChestMenu) {
            // An unrelated loose item enters the bag before the first deposit click.
            pickup = inv.add(new ItemStack(Items.GRAVEL));
        }
        if (result == Skill.Outcome.FAILED || ticks > 2200)
            throw new AssertionError("Phase " + phase + " " + work.detail() + " " + p.position()
                    + " bench=" + inv.countItem(Items.CRAFTING_TABLE) + " chest=" + inv.countItem(Items.CHEST));
        if (result != Skill.Outcome.SUCCESS) return false;
        work.stop(p);
        work = null;
        // Picking up the table can require a step along the tunnel. Walk
        // back onto the original tread before rechecking the entire bay.
        if (phase == 5 && !p.blockPosition().equals(HERE)) {
            if (!p.blockPosition().equals(HERE.south())) throw new AssertionError("Left the branch");
            phase++;
            return false;
        }
        if (tasks.storage().entries().size() != 1) throw new AssertionError("Wrong chest count");
        var entry = tasks.storage().entries().getFirst();
        var pos = new BlockPos(entry.at().x(), entry.at().y(), entry.at().z());
        var stance = crossing ? HERE.south(3) : HERE;
        if (crossing) {
            for (int step = 0; step < 3; ++step)
                for (int side : new int[]{-1, 1})
                    if (!level.getBlockState(HERE.south(step).east(side).above()).is(Blocks.DEEPSLATE_IRON_ORE))
                        throw new AssertionError("Destroyed seam to make storage");
            if (!p.blockPosition().equals(HERE) || trail.length() != 36) throw new AssertionError("Lost branch");
        }
        if (!tasks.storage().fresh(entry) || !level.getBlockState(pos).is(Blocks.CHEST)
                || !pos.equals(stance.east()) && !pos.equals(stance.west()) || !level.getBlockState(pos.above()).isAir()
                || entry.credited().getOrDefault("cobbled_deepslate", 0) != (shield ? 1280 : 192) || trail.length() != 36
                || !p.blockPosition().equals(HERE) || p.containerMenu != p.inventoryMenu)
            throw new AssertionError("Unexpected bay " + pos + " " + entry + " at " + p.position());
        for (int i = 0; i < 36; i++) {
            var cell = HERE.south(i);
            if (!level.getBlockState(cell).isAir() || !level.getBlockState(cell.above()).isAir()
                    || !level.getBlockState(cell.below()).is(Blocks.DEEPSLATE)) throw new AssertionError("Blocked return");
        }
        if (phase == 0) {
            if (!pickup || !rock && (inv.countItem(Items.COAL_BLOCK) != 19 || inv.countItem(Items.COAL) != 21)
                    || inv.countItem(Items.CRAFTING_TABLE) != 1 || inv.countItem(Items.OAK_PLANKS) != 4
                    || !shield && !p.getOffhandItem().isEmpty() || Prospect.packHeavy(p))
                throw new AssertionError("Did not pack the camp " + MenuActions.inventory(p));
            if (inv.countItem(Items.DIAMOND) != 2) throw new AssertionError("Mining stash took the gems");
            if (shield) {
                if (tasks.storage().space(entry).needsSort() || !entry.credited().equals(java.util.Map.of("cobbled_deepslate", 1280, "andesite", 12,
                        "diorite", 64, "granite", 23, "tuff", 59))) throw new AssertionError("Missing quarry stock " + entry);
                Olympus.LOG.info("MINE_SHIELD ticks={} stored=1438 planksSpent=12 retainedGems=2", ticks);
                return true;
            }
            if (rock) {
                Olympus.LOG.info("MINE_ROCK ticks={} stored=192 planksSpent=12 retainedGems=2", ticks);
                return true;
            }
            inv.add(new ItemStack(Items.DIAMOND, 3));
        } else if (phase == 1 && (entry.credited().getOrDefault("diamond", 0) != 5 || inv.countItem(Items.DIAMOND) != 0))
            throw new AssertionError("Unpaid donation");
        else if (phase == 2) {
            if (entry.credited().getOrDefault("diamond", 0) != 2 || inv.countItem(Items.DIAMOND) != 3)
                throw new AssertionError("Invalid withdrawal");
        } else if (phase == 3) {
            if (inv.countItem(Items.COAL_BLOCK) != 18 || inv.countItem(Items.COAL) != 30)
                throw new AssertionError("Could not recover coal");
            Olympus.LOG.info("MINE_BAY ticks={} at={} stored=192 planksSpent={} coalBlocks=19 coalLoose=21 unpacked=1 gemsStored=2 gemsHeld=3",
                    ticks, pos.toShortString(), bare ? 12 : 8);
            if (!"replace".equals(System.getProperty("olympus.test.mineBay"))) return true;
            var used = inv.getItem(FieldTools.best(p, "pickaxe"));
            used.setDamageValue(used.getMaxDamage() - 5);
            if (!FieldKit.diamondPick(p)) throw new AssertionError("Early replacement");
            used.setDamageValue(used.getMaxDamage() - 4);
            if (FieldKit.diamondPick(p)) throw new AssertionError("Spent pick counted as ready");
        } else if (phase >= 5) {
            if (!FieldKit.diamondPick(p) || inv.countItem(Items.DIAMOND) != 0
                    || inv.countItem(Items.DIAMOND_PICKAXE) != 2 || inv.countItem(Items.CRAFTING_TABLE) != 1
                    || !FieldKit.reserve(p, trail).canWorkBranch()) throw new AssertionError("No working replacement");
            Olympus.LOG.info("MINE_REPLACED ticks={} diamondsSpent=3 cuts={}", ticks, FieldKit.reserve(p, trail).gemCuts());
            return true;
        }
        phase++;
        return false;
    }
}
