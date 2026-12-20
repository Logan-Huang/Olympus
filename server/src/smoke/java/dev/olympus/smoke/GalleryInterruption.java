package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static dev.olympus.smoke.ServerScenario.check;

/** Phase 64 only. A deliberately short kit forces real logging while the central strip goes up. */
final class GalleryInterruption {
    private static final int SHORT_KIT = 42;
    private static final List<BlockPos> GROVE = List.of(new BlockPos(-7, -60, -4), new BlockPos(-11, -60, -4));
    private static final BlockPos FIRST = new BlockPos(0, -60, 7);
    private int spawned;
    private int struck;
    private int harvested;
    private float damage;
    private Mob husk;
    private Mob cow;
    private final boolean bystander = Boolean.getBoolean("olympus.test.galleryBystander");

    int logs() { return 128 + SHORT_KIT; }

    void stock(ServerPlayer worker) {
        var name = worker.getGameProfile().name();
        boolean logger = name.equals("AI.Hermes");
        worker.getInventory().add(new ItemStack(Items.BIRCH_LOG, logger ? SHORT_KIT : 64));
        if (name.equals("AI.Atlas")) worker.getInventory().add(new ItemStack(Items.IRON_SWORD));
        if (!logger) return;
        for (var trunk : GROVE) {
            for (int y = 0; y < 4; y++) worker.level().setBlockAndUpdate(trunk.above(y), Blocks.BIRCH_LOG.defaultBlockState());
            worker.level().setBlockAndUpdate(trunk.above(4), Blocks.BIRCH_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1));
        }
    }

    void tick(MinecraftServer server, int ticks) {
        var level = server.overworld();
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        var hermes = server.getPlayerList().getPlayerByName("AI.Hermes");
        harvested = Math.max(harvested, hermes.getInventory().countItem(Items.BIRCH_LOG) - SHORT_KIT);
        if (spawned == 0) {
            if (!level.getBlockState(FIRST).is(Blocks.BIRCH_PLANKS)) return;
            check(harvested < 8 && atlas.onGround(), "Foreman waited for the timber trip");
            husk = EntityTypes.HUSK.create(level, EntitySpawnReason.EVENT);
            check(husk != null, "Missing threat fixture");
            husk.snapTo(atlas.position().add(bystander ? -1.35 : -2.8, 0, 0), -90, 0);
            check(level.addFreshEntity(husk) && atlas.hasLineOfSight(husk), "Unseen threat");
            if (bystander) {
                husk.setNoAi(true);
                cow = EntityTypes.COW.create(level, EntitySpawnReason.EVENT);
                check(cow != null, "Missing bystander");
                cow.setNoAi(true);
                cow.snapTo(husk.position().add(0, 0, 1), 0, 0);
                check(level.addFreshEntity(cow) && husk.getBoundingBox().inflate(1, 0.25, 1).intersects(cow.getBoundingBox()),
                        "Bystander outside sword sweep");
                check(husk.doHurtTarget(level, atlas), "Husk attack rejected");
            } else husk.setTarget(atlas);
            spawned = ticks;
        } else if (struck == 0) {
            check(ticks - spawned < 100, "No response to advancing husk");
            if (husk.getHealth() >= husk.getMaxHealth()) return;
            check(husk.getLastDamageSource(1) != null && husk.getLastDamageSource(1).getDirectEntity() == atlas,
                    "Husk was not struck by the foreman");
            damage = husk.getMaxHealth() - husk.getHealth();
            check(atlas.getAttackStrengthScale(0) < 1, "Attack did not reset cooldown");
            if (bystander) {
                check(atlas.getMainHandItem().isEmpty() && cow.getHealth() == cow.getMaxHealth()
                        && atlas.getInventory().countItem(Items.IRON_SWORD) == 1,
                        "Sweeping weapon used beside an animal");
                cow.discard();
            } else check(atlas.getMainHandItem().is(Items.IRON_SWORD)
                    && atlas.getMainHandItem().getDamageValue() > 0 && damage > 4,
                    "Missing charged sword hit or durability cost");
            struck = ticks;
            husk.discard();
        }
    }

    void verify(MinecraftServer server) throws IOException {
        check(spawned > 0 && struck > spawned && harvested >= 8, "Missing combat or harvested material");
        for (var trunk : GROVE) for (int y = 0; y < 4; y++)
            check(!server.overworld().getBlockState(trunk.above(y)).is(Blocks.BIRCH_LOG), "Unharvested crown");
        // Only this fresh disposable server writes this log. Match the actual job UUID
        // across every stage so replacing a cancelled job cannot satisfy the test.
        var log = Files.readString(Path.of("logs", "latest.log"));
        var job = Pattern.compile("event=task_start id=([0-9a-f-]+) agent=Atlas task=surveying ").matcher(log);
        var early = Pattern.compile("event=early_construction supplied=([12]) crew=3 ").matcher(log);
        check(job.find() && early.find() && early.start() > job.start(), "Missing early construction");
        String id = job.group(1);
        int pause = log.indexOf("event=task_yield agent=Atlas id=" + id, early.end());
        int hit = log.indexOf("event=defense agent=Atlas outcome=HIT", pause);
        int resume = log.indexOf("event=task_resume agent=Atlas id=" + id, hit);
        int end = log.indexOf("event=task_end agent=Atlas id=" + id + " status=succeeded", resume);
        check(pause > 0 && hit > pause && resume > hit && end > resume, "Original building job did not resume");
        LoggerFactory.getLogger("olympus-test").info(
                "GALLERY_INTERRUPTION supplied={}/3 harvested={} started={} responseTicks={} weapon={} damage={} sameJob=true",
                early.group(1), harvested, spawned, struck - spawned, bystander ? "empty-beside-cow" : "iron_sword", damage);
    }
}
