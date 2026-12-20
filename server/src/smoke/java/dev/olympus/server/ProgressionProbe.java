package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.function.Consumer;

/** Controlled supplies and merchants only in a disposable flat world. Orders use production skills. */
public final class ProgressionProbe {
    private int ticks, stage, elapsed;
    private int cooldown;
    private BlockPos base;
    private Villager villager;
    private Piglin piglin;
    private boolean paid, mined, smelted;
    private MerchantOffer offer;
    private int assignments;
    private boolean reclaimed;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var player = server.getPlayerList().getPlayerByName("AI.Hades");
        require(player != null && player.isAlive(), "missing worker");
        var inv = player.getInventory();
        var world = player.level();
        ticks++;
        if (cooldown > 0) { cooldown--; return false; }
        require(++elapsed < (stage == 5 ? 3800 : 1600), "stalled");
        switch (stage) {
            case 0 -> {
                if (elapsed == 1) {
                    server.tickRateManager().setTickRate(75);
                    base = player.blockPosition();
                    player.snapTo(Vec3.atBottomCenterOf(base), 0, 0);
                    player.connection.resetPosition();
                    world.setBlockAndUpdate(base.west(), Blocks.CRAFTING_TABLE.defaultBlockState());
                    world.setBlockAndUpdate(base.east(), Blocks.FURNACE.defaultBlockState());
                    world.setBlockAndUpdate(base.south(), Blocks.ANCIENT_DEBRIS.defaultBlockState());
                    inv.add(new ItemStack(Items.NETHERITE_SCRAP, 3));
                    inv.add(new ItemStack(Items.GOLD_INGOT, 4));
                    inv.add(new ItemStack(Items.DIAMOND_PICKAXE));
                    inv.add(new ItemStack(Items.COAL));
                }
                if (elapsed == 8) command.accept("work Hades netherite");
                mined |= inv.countItem(Items.ANCIENT_DEBRIS) == 1;
                smelted |= inv.countItem(Items.NETHERITE_SCRAP) == 4;
                if (inv.countItem(Items.NETHERITE_INGOT) == 1) {
                    require(mined && smelted && inv.countItem(Items.GOLD_INGOT) == 0
                            && inv.countItem(Items.NETHERITE_SCRAP) == 0 && world.getBlockState(base.south()).isAir(),
                            "missing netherite prerequisites");
                    next("debris mined, smelted and alloyed");
                }
            }
            case 1 -> {
                if (elapsed == 1) {
                    inv.add(new ItemStack(Items.GLASS, 5));
                    inv.add(new ItemStack(Items.OBSIDIAN, 3));
                    inv.add(new ItemStack(Items.NETHER_STAR));
                    command.accept("work Hades beacon");
                }
                if (inv.countItem(Items.BEACON) == 1) {
                    require(inv.countItem(Items.NETHER_STAR) + inv.countItem(Items.GLASS)
                            + inv.countItem(Items.OBSIDIAN) == 0, "beacon payment");
                    next("beacon crafted");
                }
            }
            case 2 -> {
                if (elapsed == 1) {
                    villager = EntityTypes.VILLAGER.create(world, EntitySpawnReason.EVENT);
                    require(villager != null, "villager creation");
                    villager.setNoAi(true);
                    villager.setVillagerData(villager.getVillagerData()
                            .withProfession(world.registryAccess(), VillagerProfession.LIBRARIAN));
                    villager.snapTo(player.position().add(0, 0, 2), 180, 0);
                    var book = new ItemStack(Items.ENCHANTED_BOOK);
                    book.enchant(world.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                            .getOrThrow(Enchantments.MENDING), 1);
                    offer = new MerchantOffer(new ItemCost(Items.EMERALD, 8), Optional.of(new ItemCost(Items.BOOK)),
                            book, 12, 2, 0.2f);
                    var list = new MerchantOffers();
                    list.add(new MerchantOffer(new ItemCost(Items.PAPER, 24), new ItemStack(Items.EMERALD), 16, 2, 0.05f));
                    list.add(offer);
                    villager.setOffers(list);
                    require(world.addFreshEntity(villager), "villager setup");
                    inv.add(new ItemStack(Items.EMERALD, 32));
                    inv.add(new ItemStack(Items.BOOK, 3));
                    command.accept("work Hades mending");
                }
                if (inv.countItem(Items.ENCHANTED_BOOK) > 0) {
                    require(inv.countItem(Items.EMERALD) == 24 && inv.countItem(Items.BOOK) == 2
                            && inv.getNonEquipmentItems().stream().anyMatch(BookOffer::mending)
                            && player.containerMenu == player.inventoryMenu && offer.getUses() == 1,
                            "unexpected spending or outcome");
                    villager.discard();
                    next("one Mending book, exact cost");
                }
            }
            case 3 -> {
                if (elapsed == 1) {
                    inv.add(new ItemStack(Items.OAK_PLANKS, 34));
                    inv.add(new ItemStack(Items.BOOK, 4));
                    inv.add(new ItemStack(Items.TORCH, 2));
                    command.accept("work Hades trading_hall");
                }
                if (inv.countItem(Items.TORCH) == 0 && elapsed > 1) {
                    int stands = 0, lamps = 0, wood = 0;
                    for (var pos : BlockPos.betweenClosed(base.offset(-4, 0, -4), base.offset(4, 2, 4))) {
                        var state = world.getBlockState(pos);
                        if (state.is(Blocks.LECTERN)) stands++;
                        if (state.is(Blocks.TORCH)) lamps++;
                        if (state.is(Blocks.OAK_PLANKS)) wood++;
                    }
                    require(stands == 2 && lamps == 2 && wood == 16 && inv.countItem(Items.BOOK) == 0, "hall incomplete");
                    next("two lecterns crafted, 20 placements");
                }
            }
            case 4 -> {
                if (elapsed == 1) {
                    player.snapTo(Vec3.atBottomCenterOf(base.east(8)), 0, 0);
                    player.connection.resetPosition();
                    player.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.GOLDEN_BOOTS));
                    inv.add(new ItemStack(Items.GOLD_INGOT));
                }
                if (elapsed == 8) {
                    piglin = EntityTypes.PIGLIN.create(world, EntitySpawnReason.EVENT);
                    require(piglin != null, "piglin creation");
                    piglin.setImmuneToZombification(true);
                    piglin.snapTo(player.position().add(0, 0, 2), 180, 0);
                    require(world.addFreshEntity(piglin), "piglin setup");
                    command.accept("work Hades barter");
                }
                if (elapsed >= 8) {
                    paid |= piglin.getOffhandItem().is(Items.GOLD_INGOT) && inv.countItem(Items.GOLD_INGOT) == 0;
                    if (paid && piglin.getOffhandItem().isEmpty() && inv.getNonEquipmentItems().stream()
                            .anyMatch(stack -> !stack.isEmpty() && !stack.is(Items.DIAMOND_PICKAXE)
                                    && !stack.is(Items.NETHERITE_INGOT) && !stack.is(Items.BEACON)
                                    && !stack.is(Items.ENCHANTED_BOOK) && !stack.is(Items.EMERALD)
                                    && !stack.is(Items.OAK_SLAB))) {
                        piglin.discard();
                        next("one ingot, piglin return collected");
                    }
                }
            }
            case 5 -> {
                if (elapsed == 1) {
                    world.clockManager().setTotalTicks(world.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                            .getOrThrow(WorldClocks.OVERWORLD), 3000L);
                    base = base.east(64);
                    player.snapTo(Vec3.atBottomCenterOf(base), 0, 0);
                    player.connection.resetPosition();
                    // One working adult with one approach to a clear workstation. No job or POI assigned.
                    for (var side : new BlockPos[]{base.north(), base.west(), base.east(),
                            base.south(2).west(), base.south(2).east(), base.south(3)}) {
                        world.setBlockAndUpdate(side, Blocks.OAK_FENCE.defaultBlockState());
                    }
                    world.setBlockAndUpdate(base.south().above(2), Blocks.GLASS.defaultBlockState());
                    inv.add(new ItemStack(Items.BOOK));
                    inv.add(new ItemStack(Items.LECTERN));
                    inv.add(new ItemStack(Items.IRON_AXE));
                    villager = EntityTypes.VILLAGER.create(world, EntitySpawnReason.EVENT);
                    require(villager != null, "apprentice creation");
                    villager.snapTo(player.position().add(0, 0, 2), 180, 0);
                    // Keep the booth occupant from stepping into the empty cell between assignments.
                    villager.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)
                            .setBaseValue(0);
                    require(world.addFreshEntity(villager), "apprentice setup");
                }
                if (elapsed == 8) command.accept("work Hades mending");
                boolean librarian = villager.getVillagerData().profession().is(VillagerProfession.LIBRARIAN);
                if (elapsed % 80 == 0) LoggerFactory.getLogger("olympus-test").info(
                        "APPRENTICE assignments={} librarian={} stock={} reclaimed={} player={} villager={}",
                        assignments, librarian, inv.countItem(Items.LECTERN), reclaimed, player.position(), villager.position());
                if (assignments == 1 && !librarian && inv.countItem(Items.LECTERN) == 1
                        && world.getBlockState(base.south()).isAir()) reclaimed = true;
                if (librarian && (assignments == 0 || assignments == 1 && reclaimed)) {
                    // Vanilla takes and releases the profession. Fix only the offers for repeatability.
                    var offers = new MerchantOffers();
                    offers.add(new MerchantOffer(new ItemCost(Items.PAPER, 24), new ItemStack(Items.EMERALD), 16, 2, 0.05f));
                    if (++assignments == 2) offers.add(offer.copy());
                    villager.setOffers(offers);
                }
                if (inv.countItem(Items.ENCHANTED_BOOK) == 2) {
                    require(assignments == 2 && reclaimed && inv.countItem(Items.EMERALD) == 16
                            && inv.countItem(Items.BOOK) == 0 && world.getBlockState(base.south()).is(Blocks.LECTERN)
                            && villager.getVillagerXp() > 0, "unconfirmed reassignment");
                    next("new librarian, recovered lectern, reassigned and traded");
                }
            }
            default -> { return true; }
        }
        return false;
    }

    private void require(boolean valid, String detail) {
        if (!valid) throw new AssertionError("Progression " + stage + " " + detail + " after " + elapsed);
    }

    private void next(String result) {
        LoggerFactory.getLogger("olympus-test").info("PROGRESSION stage={} ticks={} {}", stage, ticks, result);
        stage++;
        elapsed = 0;
        cooldown = 12;
    }
}
