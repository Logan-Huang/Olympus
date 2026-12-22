package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * Test-only enchanting and brewing fixtures on the flat test plane (phases 210-212). The probe stocks the pack,
 * grants levels, sets fire and lava and creates a mob; everything after an order is the production job or reflex
 * working through real menus, item use and placement.
 */
public final class AlchemyProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    private static final BlockPos START = new BlockPos(8, -60, 8);
    private int ticks, stage, elapsed, deaths = -1, cooldown;
    private Tasks tasks;
    private boolean ordered;
    private int levels, lapis;
    private float lowest = 20;
    private Zombie zombie;
    private Skill drink;
    private final EnchantSupplyProbe shared = Boolean.getBoolean("olympus.test.sharedEnchant") ? new EnchantSupplyProbe() : null;
    private final ObsidianProbe cast = "cast".equals(System.getProperty("olympus.test.sharedEnchant")) ? new ObsidianProbe() : null;

    public boolean tick(MinecraftServer server, Consumer<String> command, int phase) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Atlas");
        require(p != null, "missing worker");
        int died = p.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS));
        if (deaths < 0) deaths = died;
        require(died == deaths && p.isAlive(), "worker died at " + p.position());
        lowest = Math.min(lowest, p.getHealth());
        ticks++;
        if (cooldown > 0) {
            cooldown--;
            return false;
        }
        if (ticks == 1) {
            server.tickRateManager().setTickRate(phase == 212 ? 40 : 75);
            tasks = StockProbe.tasks();
            for (int cx = -1; cx <= 2; cx++) for (int cz = -1; cz <= 2; cz++) server.overworld().getChunk(cx, cz);
            p.snapTo(Vec3.atBottomCenterOf(START), 180, 10);
            p.connection.resetPosition();
            p.getInventory().clearContent();
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            cooldown = 40;
            return false;
        }
        require(++elapsed < 9000, "stalled: " + tasks.report(ATLAS));
        return switch (phase) {
            case 210 -> cast != null ? cast.tick(p, tasks, START, command)
                    : shared != null ? shared.tick(server, command, p, tasks, START) : enchanting(p, server.overworld(), command);
            case 211 -> brewing(p, server.overworld(), command);
            default -> reflexes(p, server.overworld());
        };
    }

    // Phase 210: craft and set up an enchanting table with fifteen shelves, then enchant a sword and worn armor.
    private boolean enchanting(EntityPlayerMPFake p, ServerLevel world, Consumer<String> command) {
        var inv = p.getInventory();
        var table = START.north(2);
        switch (stage) {
            case 0 -> {
                if (elapsed == 1) {
                    // A bench behind the worker, outside the five-by-five patch ahead of it.
                    world.setBlockAndUpdate(START.south(2), Blocks.CRAFTING_TABLE.defaultBlockState());
                    inv.add(new ItemStack(Items.SUGAR_CANE, 3));
                    inv.add(new ItemStack(Items.LEATHER));
                    inv.add(new ItemStack(Items.DIAMOND, 2));
                    inv.add(new ItemStack(Items.OBSIDIAN, 4));
                    inv.add(new ItemStack(Items.BOOKSHELF, 15));
                    inv.add(new ItemStack(Items.DIAMOND_SWORD));
                    inv.add(new ItemStack(Items.LAPIS_LAZULI, 9));
                    p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                    p.setExperienceLevels(40);
                }
                if (!order(command, "enchanting_table")) return false;
                int power = EnchantingSetup.power(p, table);
                LOG.info("ALCHEMY phase=210 stage=table ticks={} report={} table={} power={}", elapsed, tasks.report(ATLAS),
                        world.getBlockState(table).getBlock(), power);
                require(world.getBlockState(table).is(Blocks.ENCHANTING_TABLE), "no table at " + table.toShortString()
                        + ": " + tasks.report(ATLAS));
                require(power == 15, "bookshelves in range " + power);
                int shelves = 0;
                for (var offset : EnchantingTableBlock.BOOKSHELF_OFFSETS)
                    if (world.getBlockState(table.offset(offset)).is(Blocks.BOOKSHELF)) shelves++;
                require(shelves == 15 && inv.countItem(Items.BOOKSHELF) == 0 && inv.countItem(Items.DIAMOND) == 0
                        && inv.countItem(Items.OBSIDIAN) == 0 && inv.countItem(Items.LEATHER) == 0
                        && inv.countItem(Items.SUGAR_CANE) == 0 && inv.countItem(Items.ENCHANTING_TABLE) == 0,
                        "materials not spent: shelves placed " + shelves);
                next("table crafted from cane and leather, 15 shelves placed");
            }
            case 1, 2 -> {
                if (!ordered) {
                    levels = p.experienceLevel;
                    lapis = inv.countItem(Items.LAPIS_LAZULI);
                }
                if (!order(command, "enchant")) return false;
                var piece = stage == 1 ? find(p, Items.DIAMOND_SWORD) : p.getItemBySlot(EquipmentSlot.CHEST);
                LOG.info("ALCHEMY phase=210 stage=enchant{} ticks={} report={} levels={}->{} lapis={}->{} enchanted={}", stage,
                        elapsed, tasks.report(ATLAS), levels, p.experienceLevel, lapis, inv.countItem(Items.LAPIS_LAZULI),
                        piece.isEnchanted());
                require(piece.isEnchanted(), (stage == 1 ? "sword" : "worn chestplate") + " not enchanted: " + tasks.report(ATLAS));
                require(stage == 1 || piece.is(Items.IRON_CHESTPLATE), "chestplate not worn again");
                // Combat and tool choice still take the sword once it is enchanted.
                require(stage == 2 || FieldTools.usable(piece), "enchanted sword no longer usable");
                // Fifteen shelves always offer level 30 in the third slot: three levels and three lapis.
                require(p.experienceLevel == levels - 3 && inv.countItem(Items.LAPIS_LAZULI) == lapis - 3,
                        "unexpected payment");
                require(p.containerMenu == p.inventoryMenu, "menu left open");
                next(stage == 1 ? "diamond sword enchanted" : "worn chestplate enchanted and worn again");
            }
            case 3 -> {
                if (!ordered) {
                    inv.add(new ItemStack(Items.IRON_SWORD));
                    p.setExperienceLevels(0);
                    lapis = inv.countItem(Items.LAPIS_LAZULI);
                }
                if (!order(command, "enchant")) return false;
                String report = tasks.report(ATLAS);
                LOG.info("ALCHEMY phase=210 stage=short ticks={} report={}", elapsed, report);
                require(report.contains("experience level") && !find(p, Items.IRON_SWORD).isEnchanted()
                        && inv.countItem(Items.LAPIS_LAZULI) == lapis, "no clear refusal: " + report);
                next("refused without levels");
            }
            default -> {
                LOG.info("ALCHEMY phase=210 passed ticks={}", ticks);
                return true;
            }
        }
        return false;
    }

    // Phase 211: a refusal that names what is missing, then two brews: one from raw materials with a new stand,
    // one at the same stand on its remaining fuel.
    private boolean brewing(EntityPlayerMPFake p, ServerLevel world, Consumer<String> command) {
        var inv = p.getInventory();
        switch (stage) {
            case 0 -> {
                if (elapsed == 1) {
                    world.setBlockAndUpdate(START.south(2), Blocks.CRAFTING_TABLE.defaultBlockState());
                    // A shallow two-by-two pond six blocks east, in plain view.
                    for (int dx = 6; dx <= 7; dx++) for (int dz = 0; dz <= 1; dz++)
                        world.setBlockAndUpdate(START.offset(dx, -1, dz), Blocks.WATER.defaultBlockState());
                    inv.add(new ItemStack(Items.GLASS_BOTTLE, 3));
                }
                if (!order(command, "brew_strength")) return false;
                String report = tasks.report(ATLAS);
                LOG.info("ALCHEMY phase=211 stage=refusal report={}", report);
                require(report.contains("nether wart") && report.contains("brewing stand") && report.contains("blaze powder")
                        && inv.countItem(Items.GLASS_BOTTLE) == 3, "no clear refusal: " + report);
                next("refused and named the missing ingredients");
            }
            case 1 -> {
                if (!ordered) {
                    inv.clearContent();
                    inv.add(new ItemStack(Items.GLASS, 3));
                    inv.add(new ItemStack(Items.NETHER_WART, 2));
                    inv.add(new ItemStack(Items.SLIME_BALL));
                    inv.add(new ItemStack(Items.REDSTONE));
                    inv.add(new ItemStack(Items.BLAZE_ROD, 2));
                    inv.add(new ItemStack(Items.COBBLESTONE, 3));
                }
                if (!order(command, "brew_long_fire_resistance")) return false;
                int potions = dev.olympus.server.Potions.count(p, "long_fire_resistance");
                BlockPos stand = null;
                for (var pos : BlockPos.betweenClosed(START.offset(-8, -1, -8), START.offset(8, 2, 8)))
                    if (world.getBlockState(pos).is(Blocks.BREWING_STAND)) stand = pos.immutable();
                LOG.info("ALCHEMY phase=211 stage=long_fire_resistance ticks={} report={} potions={} stand={} rods={} powder={} wart={}",
                        elapsed, tasks.report(ATLAS), potions, stand, inv.countItem(Items.BLAZE_ROD),
                        inv.countItem(Items.BLAZE_POWDER), inv.countItem(Items.NETHER_WART));
                require(potions == 3, "potions brewed: " + potions + " " + tasks.report(ATLAS));
                require(stand != null && inv.countItem(Items.BLAZE_ROD) == 0 && inv.countItem(Items.BLAZE_POWDER) == 0
                        && inv.countItem(Items.GLASS) == 0 && inv.countItem(Items.SLIME_BALL) == 0
                        && inv.countItem(Items.REDSTONE) == 0 && inv.countItem(Items.NETHER_WART) == 1
                        && inv.countItem(Items.COBBLESTONE) == 0, "unexpected spending");
                require(p.containerMenu == p.inventoryMenu, "menu left open");
                next("3 long fire resistance from raw materials and a new stand");
            }
            case 2 -> {
                if (!ordered) {
                    inv.add(new ItemStack(Items.MELON_SLICE));
                    inv.add(new ItemStack(Items.GOLD_NUGGET, 8));
                    inv.add(new ItemStack(Items.GLOWSTONE_DUST));
                    inv.add(new ItemStack(Items.GLASS_BOTTLE, 3));
                }
                if (!order(command, "brew_strong_healing")) return false;
                int potions = dev.olympus.server.Potions.count(p, "strong_healing");
                LOG.info("ALCHEMY phase=211 stage=strong_healing ticks={} report={} potions={} kept={}", elapsed,
                        tasks.report(ATLAS), potions, dev.olympus.server.Potions.count(p, "long_fire_resistance"));
                require(potions == 3 && dev.olympus.server.Potions.count(p, "long_fire_resistance") == 3,
                        "potions brewed: " + potions + " " + tasks.report(ATLAS));
                require(inv.countItem(Items.GOLD_NUGGET) == 0 && inv.countItem(Items.MELON_SLICE) == 0
                        && inv.countItem(Items.GLOWSTONE_DUST) == 0 && inv.countItem(Items.NETHER_WART) == 0
                        && inv.countItem(Items.GLASS_BOTTLE) == 0, "unexpected spending");
                next("3 strong healing at the same stand on its remaining fuel");
            }
            default -> {
                LOG.info("ALCHEMY phase=211 passed ticks={}", ticks);
                return true;
            }
        }
        return false;
    }

    // Phase 212: the survival reflex drinks fire resistance in a fire and in lava, not while covered, and healing
    // low in a fight. A planned boss drink comes from Potions.prepare.
    private boolean reflexes(EntityPlayerMPFake p, ServerLevel world) {
        var inv = p.getInventory();
        var feet = p.blockPosition();
        switch (stage) {
            case 0 -> {
                if (elapsed == 1) {
                    inv.add(potion(Potions.FIRE_RESISTANCE));
                    inv.add(potion(Potions.FIRE_RESISTANCE));
                    inv.add(potion(Potions.LONG_FIRE_RESISTANCE));
                    inv.add(potion(Potions.HEALING));
                    inv.add(potion(Potions.STRENGTH));
                    inv.add(new ItemStack(Items.BREAD, 4));
                }
                if (elapsed == 20) {
                    // The exit reflex can leave one flame before ignition. Model an actual long burn.
                    world.setBlockAndUpdate(feet, Blocks.FIRE.defaultBlockState());
                    p.igniteForSeconds(8);
                }
                if (elapsed < 20) return false;
                require(elapsed < 400, "no drink in the fire, health " + p.getHealth());
                if (count(p, "fire_resistance") == 1 && !p.isUsingItem() && p.hasEffect(MobEffects.FIRE_RESISTANCE)) {
                    require(count(p, "long_fire_resistance") == 1, "drank the long bottle in an emergency");
                    LOG.info("ALCHEMY phase=212 stage=fire ticks={} health={} lowest={}", elapsed - 20, p.getHealth(), lowest);
                    extinguish(world, feet);
                    next("fire resistance drunk in a fire");
                }
            }
            case 1 -> {
                if (elapsed == 1) p.igniteForSeconds(8);
                if (elapsed < 80) return false;
                require(count(p, "fire_resistance") == 1 && count(p, "long_fire_resistance") == 1, "a bottle was wasted while covered");
                p.clearFire();
                next("no second bottle while covered");
            }
            case 2 -> {
                if (elapsed == 1) {
                    p.removeEffect(MobEffects.FIRE_RESISTANCE);
                    p.setHealth(p.getMaxHealth());
                    // Test-only: blunt the lava so a slow drink cannot kill the worker. Fire resistance is the reflex's.
                    p.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 200, 1));
                    world.setBlockAndUpdate(feet, Blocks.LAVA.defaultBlockState());
                }
                require(elapsed < 300, "no drink in lava, health " + p.getHealth());
                if (count(p, "fire_resistance") == 0 && !p.isUsingItem() && p.hasEffect(MobEffects.FIRE_RESISTANCE)) {
                    require(count(p, "long_fire_resistance") == 1, "drank the long bottle in an emergency");
                    LOG.info("ALCHEMY phase=212 stage=lava ticks={} health={} lowest={}", elapsed, p.getHealth(), lowest);
                    for (var pos : BlockPos.betweenClosed(START.offset(-6, -1, -6), START.offset(6, 2, 6)))
                        if (world.getBlockState(pos).is(Blocks.LAVA)) world.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                    p.removeEffect(MobEffects.RESISTANCE);
                    next("fire resistance drunk in lava");
                }
            }
            case 3 -> {
                if (elapsed == 1) {
                    p.clearFire();
                    zombie = EntityTypes.ZOMBIE.create(world, EntitySpawnReason.EVENT);
                    require(zombie != null, "zombie creation");
                    zombie.setNoAi(true);
                    zombie.snapTo(p.position().add(5, 0, 0), 90, 0);
                    require(world.addFreshEntity(zombie), "zombie setup");
                    p.setHealth(10);
                    p.getFoodData().setFoodLevel(20);
                    p.getFoodData().setSaturation(5);
                    p.setLastHurtByMob(zombie);
                }
                if (elapsed < 40) {
                    require(count(p, "healing") == 1, "healing drunk at ten health with full food");
                    return false;
                }
                if (elapsed == 40) {
                    p.setHealth(6);
                    p.setLastHurtByMob(zombie);
                }
                require(elapsed < 300, "no healing drink at six health");
                if (count(p, "healing") == 0 && !p.isUsingItem()) {
                    LOG.info("ALCHEMY phase=212 stage=healing ticks={} health={}", elapsed - 40, p.getHealth());
                    require(p.getHealth() >= 10, "healing did not heal: " + p.getHealth());
                    zombie.discard();
                    next("healing drunk at six health in a fight, not at ten");
                }
            }
            case 4 -> {
                if (drink == null) {
                    require(dev.olympus.server.Potions.prepare(p, dev.olympus.server.Potions.Purpose.FIRE) == null,
                            "fire resistance offered while covered");
                    drink = dev.olympus.server.Potions.prepare(p, dev.olympus.server.Potions.Purpose.BOSS);
                    require(drink != null, "no planned strength drink");
                }
                var outcome = drink.tick(p);
                if (outcome == Skill.Outcome.RUNNING) {
                    require(elapsed < 120, "planned drink stalled");
                    return false;
                }
                drink.stop(p);
                LOG.info("ALCHEMY phase=212 stage=boss ticks={} detail={}", elapsed, drink.detail());
                require(p.hasEffect(MobEffects.STRENGTH) && count(p, "strength") == 0 && drink.detail().startsWith("drank"),
                        "strength not drunk: " + drink.detail());
                require(dev.olympus.server.Potions.prepare(p, dev.olympus.server.Potions.Purpose.BOSS) == null, "drink offered twice");
                next("strength drunk before a planned fight");
            }
            default -> {
                LOG.info("ALCHEMY phase=212 passed ticks={} lowest={}", ticks, lowest);
                return true;
            }
        }
        return false;
    }

    /** Issue a work order once and report true when it has finished. */
    private boolean order(Consumer<String> command, String job) {
        if (!ordered) {
            command.accept("work Atlas " + job);
            require(tasks.busy(ATLAS), job + " did not start: " + tasks.report(ATLAS));
            ordered = true;
            return false;
        }
        if (tasks.busy(ATLAS)) {
            if (elapsed % 400 == 0) LOG.info("ALCHEMY job={} ticks={} state={}", job, elapsed, tasks.state(ATLAS));
            return false;
        }
        return true;
    }

    private static ItemStack find(EntityPlayerMPFake p, net.minecraft.world.item.Item item) {
        for (var stack : p.getInventory().getNonEquipmentItems()) if (stack.is(item)) return stack;
        return ItemStack.EMPTY;
    }

    private static ItemStack potion(Holder<Potion> potion) {
        return PotionContents.createItemStack(Items.POTION, potion);
    }

    private static int count(EntityPlayerMPFake p, String kind) {
        return dev.olympus.server.Potions.count(p, kind);
    }

    private static void extinguish(ServerLevel world, BlockPos around) {
        for (var pos : BlockPos.betweenClosed(around.offset(-4, -1, -4), around.offset(4, 2, 4)))
            if (world.getBlockState(pos).is(Blocks.FIRE)) world.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
    }

    private void next(String result) {
        LOG.info("ALCHEMY stage={} ticks={} {}", stage, ticks, result);
        stage++;
        elapsed = 0;
        ordered = false;
        cooldown = 20;
    }

    private void require(boolean valid, String detail) {
        if (!valid) throw new AssertionError("Alchemy " + stage + " " + detail + " after " + elapsed);
    }
}
