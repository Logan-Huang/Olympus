package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.function.Consumer;

/**
 * Test-only: a flat field at midnight with the daylight cycle held. One enderman at a time is spawned 16 to 20
 * blocks from the worker with real mob AI. The worker roofs a stance with its own cobblestone, provokes,
 * fights from under the roof and collects the pearls its kills drop.
 */
public final class EnderPearlProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent HADES = new Agent("Hades", "Hades");
    static final int GOAL = 2;
    static final BlockPos START = new BlockPos(40, -60, 40);
    private int ticks, stage, mark, spawned;
    private Tasks tasks;
    private float lowest = 20;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        check(p != null, "missing worker");
        check(p.isAlive(), "worker died at " + p.position());
        check(++ticks < 30000, "pearl hunt stalled: " + (tasks == null ? "" : tasks.state(HADES)) + " at " + p.position());
        var level = server.overworld();
        lowest = Math.min(lowest, p.getHealth());
        if (ticks == 1) {
            server.tickRateManager().setTickRate(60);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(WorldClocks.OVERWORLD), 18000);
            check(p.teleportTo(level, START.getX() + 0.5, START.getY(), START.getZ() + 0.5, Set.of(), 0, 0, true), "move failed");
            p.connection.resetPosition();
            var inv = p.getInventory();
            inv.clearContent();
            inv.add(new ItemStack(Items.IRON_SWORD));
            inv.add(new ItemStack(Items.COBBLESTONE, 16));
            inv.add(new ItemStack(Items.BREAD, 8));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            tasks = StockProbe.tasks();
            return false;
        }
        switch (stage) {
            case 0 -> {
                if (ticks < 40 || !p.onGround()) return false;
                command.accept("combat Hades true");
                command.accept("work Hades ender_pearls " + GOAL);
                check(tasks.busy(HADES), "hunt did not start: " + tasks.report(HADES));
                stage = 1;
                mark = ticks;
            }
            case 1 -> {
                if (!tasks.busy(HADES)) {
                    int pearls = p.getInventory().countItem(Items.ENDER_PEARL);
                    int cobble = p.getInventory().countItem(Items.COBBLESTONE);
                    LOG.info("ENDER_PEARLS ticks={} pearls={} goal={} spawned={} health={} lowest={} roof={} result={}",
                            ticks - mark, pearls, GOAL, spawned, p.getHealth(), lowest, 16 - cobble, tasks.report(HADES));
                    check(tasks.report(HADES).startsWith("succeeded"), "hunt failed: " + tasks.report(HADES));
                    check(pearls >= GOAL, "only " + pearls + " pearls");
                    check(16 - cobble == EnderHunt.ROOF, "roof used " + (16 - cobble) + " blocks");
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                        check(!level.getBlockState(START.offset(dx, 2, dz)).isAir(), "roof missing over " + START.offset(dx, 2, dz));
                    stage = 2;
                    mark = ticks;
                    return false;
                }
                // Keep one live enderman nearby once the roof is up. Real AI does the rest.
                boolean roofed = !level.getBlockState(START.offset(-1, 2, -1)).isAir();
                var alive = level.getEntitiesOfClass(Enderman.class, p.getBoundingBox().inflate(64), e -> e.isAlive());
                if (roofed && alive.isEmpty() && spawned < 14 && ticks % 40 == 0) {
                    double a = spawned * 2.1;
                    var at = START.offset((int) Math.round(Math.cos(a) * 18), 0, (int) Math.round(Math.sin(a) * 18));
                    var enderman = EntityTypes.ENDERMAN.spawn(level, at, EntitySpawnReason.EVENT);
                    check(enderman != null, "enderman spawn failed");
                    spawned++;
                    LOG.info("ENDER_PEARLS_SPAWN n={} at={} tick={}", spawned, at.toShortString(), ticks - mark);
                }
                if ((ticks - mark) % 600 == 0)
                    LOG.info("ENDER_PEARLS_PROGRESS ticks={} state={} health={} at={}", ticks - mark, tasks.state(HADES), p.getHealth(), p.position());
                if ((ticks - mark) % 100 == 0)
                    for (var e : alive)
                        LOG.info("ENDER_PEARLS_ENDERMAN ticks={} id={} at={} distance={} creepy={} target={} navDone={} health={} seen={}",
                                ticks - mark, e.getId(), e.position(), String.format("%.2f", p.distanceTo(e)), e.isCreepy(),
                                e.getTarget() == null ? "-" : e.getTarget().getScoreboardName(), e.getNavigation().isDone(),
                                e.getHealth(), p instanceof carpet.patches.EntityPlayerMPFake fake && EnderHunt.visible(fake, e));
            }
            default -> {
                return ticks > mark + 5;
            }
        }
        return false;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
