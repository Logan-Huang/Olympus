package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * Test-only blaze fixture. A lit portal pair: one on the flat Overworld plane and one in a sealed Nether hall
 * carved by test code. The hall holds a lava lake across the straight way, a lava fall in a far corner and a
 * fortress floor of nether bricks with fences, pillars and a blaze spawner. The worker starts at the Overworld
 * portal with ordinary combat gear. Blazes come from the vanilla spawner and fight with vanilla AI; the trip,
 * the fight and the return are the production job.
 */
public final class BlazeRodsProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    static final BlockPos HOME = new BlockPos(40, -60, 40);
    static final BlockPos AWAY = new BlockPos(5, 15, 5);
    static final BlockPos SPAWNER = new BlockPos(38, 15, 5);
    private static final int FLOOR = 14, CEILING = 27;
    private static final int X0 = -8, X1 = 46, Z0 = -8, Z1 = 18;
    private final int wanted = Integer.getInteger("olympus.test.blazeRods", NetherRules.DEFAULT_RODS);
    private int ticks, deaths = -1, finished, arrived, left, kills;
    private ServerPlayer body;
    private Tasks tasks;
    private float lastHealth = -1, lowest = 20;
    private double damage;
    private String last = "";
    private final java.util.Set<Integer> seenBlazes = new java.util.HashSet<>();
    private final java.util.Map<Integer, Blaze> tracked = new java.util.HashMap<>();
    private final java.util.Set<Integer> rodsSeen = new java.util.HashSet<>();

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(p != null, "missing worker");
        int died = p.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS));
        if (deaths < 0) deaths = died;
        check(died == deaths && p.isAlive() && (body == null || body == p),
                "worker died at " + p.position() + " in " + p.level().dimension().identifier() + " after " + ticks);
        check(++ticks < 38000, "blaze trip stalled: " + (tasks == null ? "" : tasks.state(ATLAS)) + " at " + p.position());
        var nether = server.getLevel(Level.NETHER);
        check(nether != null, "no Nether");
        if (ticks == 1) {
            server.tickRateManager().setTickRate(75);
            nether.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            body = p;
            gate(server.overworld(), HOME, false);
            hall(nether);
            gate(nether, AWAY, true);
            p.snapTo(Vec3.atBottomCenterOf(HOME.north(4)), 0, 0);
            p.connection.resetPosition();
            equip(p);
            tasks = StockProbe.tasks();
            return false;
        }
        if (lastHealth >= 0 && p.getHealth() < lastHealth) damage += lastHealth - p.getHealth();
        lastHealth = p.getHealth();
        lowest = Math.min(lowest, p.getHealth());
        boolean inNether = p.level().dimension() == Level.NETHER;
        if (inNether && arrived == 0) arrived = ticks;
        if (!inNether && arrived > 0 && left == 0) {
            left = ticks;
            if (Boolean.getBoolean("olympus.test.burningReturn")) p.igniteForSeconds(2);
        }
        for (var blaze : nether.getEntitiesOfClass(Blaze.class, new AABB(SPAWNER).inflate(40))) {
            if (seenBlazes.add(blaze.getId())) tracked.put(blaze.getId(), blaze);
        }
        tracked.values().removeIf(blaze -> {
            if (!blaze.isRemoved()) return false;
            if (blaze.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.KILLED) {
                kills++;
                LOG.info("BLAZE died ticks={} at={} by_player={}", ticks, blaze.position(), blaze.getLastHurtByPlayer() != null);
            }
            return true;
        });
        for (var drop : nether.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new AABB(SPAWNER).inflate(48),
                drop -> drop.getItem().is(Items.BLAZE_ROD))) {
            if (rodsSeen.add(drop.getId())) LOG.info("BLAZE rod dropped ticks={} at={}", ticks, drop.position());
        }
        if (inNether && ticks % 400 == 0) {
            var lying = nether.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new AABB(SPAWNER).inflate(48),
                    drop -> drop.getItem().is(Items.BLAZE_ROD));
            LOG.info("BLAZE_FIGHT ticks={} alive={} spawned={} killed={} health={} rods={} dropped={} lying={}",
                    ticks, tracked.size(), seenBlazes.size(), kills, p.getHealth(), p.getInventory().countItem(Items.BLAZE_ROD),
                    rodsSeen.size(), lying.stream().map(d -> d.blockPosition().toShortString()).toList());
        }
        if (ticks == 30) {
            command.accept("combat Atlas true");
            command.accept(wanted == NetherRules.DEFAULT_RODS ? "work Atlas blaze_rods" : "work Atlas blaze_rods " + wanted);
        }
        if (ticks < 40) return false;
        if (tasks.busy(ATLAS)) {
            var state = tasks.state(ATLAS);
            if (!state.equals(last) && !state.startsWith("shielding") && !state.startsWith("shooting")
                    && !state.startsWith("watching") && !state.startsWith("striking") || ticks % 400 == 0)
                LOG.info("BLAZE_RODS ticks={} dim={} at={} state={} rods={} health={} food={}", ticks,
                        p.level().dimension().identifier().getPath(), p.blockPosition().toShortString(), state,
                        p.getInventory().countItem(Items.BLAZE_ROD), p.getHealth(), p.getFoodData().getFoodLevel());
            last = state;
            return false;
        }
        if (finished == 0) {
            finished = ticks;
            int rods = p.getInventory().countItem(Items.BLAZE_ROD);
            LOG.info("BLAZE_RODS done ticks={} nether={} result={} rods={} wanted={} blazes={} killed={} damage={} lowest={} at={} dim={} gold={} arrows={}",
                    ticks - 30, left - arrived, tasks.report(ATLAS), rods, wanted, seenBlazes.size(), kills,
                    Math.round(damage * 10) / 10.0, lowest, p.blockPosition().toShortString(),
                    p.level().dimension().identifier().getPath(), NetherSafety.gold(p), p.getInventory().countItem(Items.ARROW));
            check(p.level().dimension() == Level.OVERWORLD && p.blockPosition().distSqr(HOME) < 64,
                    "not back at the Overworld portal: " + p.position());
            check(rods >= wanted, "brought back " + rods + " of " + wanted + " rods: " + tasks.report(ATLAS));
            check(tasks.report(ATLAS).equals("succeeded brought home " + rods + " blaze rods"),
                    "Missing completion after safe landing: " + tasks.report(ATLAS));
            check(!p.getInBlockState().is(Blocks.NETHER_PORTAL), "Still standing in the portal");
        }
        return ticks > finished + 5;
    }

    private static void equip(ServerPlayer p) {
        var inv = p.getInventory();
        inv.clearContent();
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        // Carried, not worn: the job puts gold on and the shield in the off hand itself.
        inv.add(new ItemStack(Items.DIAMOND_SWORD));
        inv.add(new ItemStack(Items.BOW));
        inv.add(new ItemStack(Items.SHIELD));
        inv.add(new ItemStack(Items.GOLDEN_HELMET));
        inv.add(new ItemStack(Items.ARROW, 64));
        inv.add(new ItemStack(Items.ARROW, 64));
        inv.add(new ItemStack(Items.COOKED_BEEF, 24));
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
    }

    /**
     * A sealed netherrack hall. West: the arrival portal. Middle: a lava lake across the straight line east.
     * North-west corner: a lava fall. East: a nether brick fortress floor with fences, pillars and a blaze spawner.
     */
    private static void hall(ServerLevel nether) {
        for (int cx = (X0 - 1) >> 4; cx <= (X1 + 1) >> 4; cx++) for (int cz = (Z0 - 1) >> 4; cz <= (Z1 + 1) >> 4; cz++)
            nether.getChunk(cx, cz);
        var rack = Blocks.NETHERRACK.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        var bricks = Blocks.NETHER_BRICKS.defaultBlockState();
        for (int x = X0 - 1; x <= X1 + 1; x++) for (int z = Z0 - 1; z <= Z1 + 1; z++) for (int y = FLOOR - 2; y <= CEILING; y++) {
            boolean shell = x < X0 || x > X1 || z < Z0 || z > Z1 || y <= FLOOR || y == CEILING;
            BlockState state = shell ? rack : air;
            if (y == FLOOR && x >= 26 && x <= 44 && z >= -4 && z <= 14) state = bricks;
            nether.setBlock(new BlockPos(x, y, z), state, 2);
        }
        // The lake lies across the straight way from the portal to the fortress, flush with the floor.
        for (int x = 14; x <= 19; x++) for (int z = 1; z <= 9; z++)
            nether.setBlock(new BlockPos(x, FLOOR, z), Blocks.LAVA.defaultBlockState(), 2);
        // Fortress: a fence rail around the floor with a gap facing west, two brick pillars and the spawner.
        var fence = Blocks.NETHER_BRICK_FENCE.defaultBlockState();
        for (int x = 26; x <= 44; x++) for (int z : new int[]{-4, 14}) nether.setBlock(new BlockPos(x, FLOOR + 1, z), fence, 3);
        for (int z = -4; z <= 14; z++) {
            nether.setBlock(new BlockPos(44, FLOOR + 1, z), fence, 3);
            if (z < 2 || z > 8) nether.setBlock(new BlockPos(26, FLOOR + 1, z), fence, 3);
        }
        for (int y = FLOOR + 1; y <= FLOOR + 6; y++) {
            nether.setBlock(new BlockPos(32, y, -1), bricks, 2);
            nether.setBlock(new BlockPos(32, y, 11), bricks, 2);
        }
        nether.setBlock(SPAWNER, Blocks.SPAWNER.defaultBlockState(), 2);
        check(nether.getBlockEntity(SPAWNER) instanceof SpawnerBlockEntity, "no spawner entity");
        ((SpawnerBlockEntity) nether.getBlockEntity(SPAWNER)).setEntityId(EntityTypes.BLAZE, RandomSource.create(11));
        // A lava fall down the far corner wall: lethal and flowing, well off the way east.
        nether.setBlockAndUpdate(new BlockPos(X0, CEILING - 2, Z1), Blocks.LAVA.defaultBlockState());
    }

    /** A four by five obsidian frame along x, flush with the floor, lit by test code. The Overworld side gets a clear yard. */
    private static void gate(ServerLevel level, BlockPos foot, boolean hall) {
        level.getChunk(foot.getX() >> 4, foot.getZ() >> 4);
        if (!hall) for (int z = -6; z <= 6; z++) for (int x = -4; x <= 5; x++) for (int y = -1; y <= 4; y++)
            level.setBlock(foot.offset(x, y, z), y < 0 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
        for (int x = -1; x <= 2; x++) for (int y = -1; y <= 3; y++) {
            boolean frame = x == -1 || x == 2 || y == -1 || y == 3;
            level.setBlock(foot.offset(x, y, 0), frame ? Blocks.OBSIDIAN.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
        }
        level.setBlockAndUpdate(foot, Blocks.FIRE.defaultBlockState());
        check(level.getBlockState(foot).is(Blocks.NETHER_PORTAL), "portal did not ignite at " + foot.toShortString());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
