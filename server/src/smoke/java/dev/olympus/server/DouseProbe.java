package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * Phase 183, test-only setup. Hades is set alight for fifteen seconds on dry stone with a bucket of water in the pack.
 * He must put himself out within two seconds, take the water back and lose no more than four health. Then gravel comes
 * down beside his head, and he must step out of it. Then sand settles around his legs, and he must dig himself free.
 * Next he stands in a shaft that a lake runs into, has to stop the leak with a stone or two, and then has to tunnel out
 * to a dry side. With most of his body over lava he has to step back onto the stone, and on fire beside
 * lava he has to put himself out without being carried in. An archer down a tunnel has to be walled off.
 * Somebody stands between him and a crafting table, and he has to go round it and make a chest.
 * Last he stands on a
 * single leaf thirteen blocks up, and has to lay stones across to a cliff, and then on one eight blocks up with nothing
 * else in reach, and has to drop.
 */
public final class DouseProbe {
    private int ticks, out = -1, settle, free = -1, flood, sand, side, foot, shore, wall, crowd, perch, drop, tall;
    private net.minecraft.world.entity.monster.skeleton.Skeleton archer;
    private net.minecraft.world.entity.Mob bystander;
    private boolean wet;
    private BlockPos start;
    private float lowest = 20;
    private TreeDescent descent;
    private Skill skill;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = p.level();
        if (++ticks == 1) {
            // Slimes of the flat world would join in.
            level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS, false, server);
            start = p.blockPosition();
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = -1; y <= 3; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), (y < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.WATER_BUCKET));
            p.getInventory().add(new ItemStack(Items.BREAD, 8));
            p.snapTo(Vec3.atBottomCenterOf(start), -90, 0);
            p.connection.resetPosition();
        }
        if (ticks == 20) p.igniteForSeconds(15);
        lowest = Math.min(lowest, p.getHealth());
        require(p.isAlive(), "Burned to death with water in the pack");
        if (ticks < 25) return false;
        if (out < 0 && !p.isOnFire()) out = ticks;
        require(out >= 0 || ticks < 60, "Still burning after two seconds");
        if (ticks < 140) return false;
        if (tall > 0) return trunk(level, p);
        if (drop > 0) return dropped(level, p);
        if (perch > 0) return perched(level, p);
        if (crowd > 0) return crowded(level, p);
        if (wall > 0) return walled(level, p);
        if (shore > 0) return ashore(level, p);
        if (foot > 0) return footed(level, p);
        if (side > 0) return aside(level, p);
        if (flood > 0) return flooded(level, p);
        if (sand > 0) return held(level, p);
        if (settle > 0) return buried(level, p);
        int bucket = p.getInventory().countItem(Items.WATER_BUCKET);
        LoggerFactory.getLogger("olympus-test").info("DOUSE out={} lowest={} buckets={}", out - 20, lowest, bucket);
        require(bucket == 1, "The water stayed behind");
        require(lowest >= 16, "Lost " + (20 - lowest) + " health");
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++)
            require(level.getBlockState(start.offset(x, 0, z)).isAir(), "Something is left at " + x + ", " + z);
        return buried(level, p);
    }

    /** Gravel lands in the next cell while the head leans over the edge of it: neither the eyes nor the feet are inside. */
    private boolean buried(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (settle++ == 0) {
            p.setHealth(20);
            p.snapTo(start.getX() + 0.5, start.getY(), start.getZ() + 0.97, 0, 0);
            p.connection.resetPosition();
            for (int y = 0; y <= 2; y++) level.setBlockAndUpdate(start.offset(0, y, 1), Blocks.GRAVEL.defaultBlockState());
            require(p.isInWall(), "The head is not against the gravel");
            return false;
        }
        if (free < 0 && !p.isInWall()) free = settle;
        if (settle < 40) return false;
        LoggerFactory.getLogger("olympus-test").info("BURIED free={} health={}", free, p.getHealth());
        require(free > 0 && p.getHealth() >= 17, "Still stuck in the gravel, health " + p.getHealth());
        return held(level, p);
    }

    /** Sand has slid into the cell he stands in. His head is free, but his legs are not. */
    private boolean held(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (sand++ == 0) {
            for (int y = 0; y <= 2; y++) level.setBlockAndUpdate(start.offset(0, y, 1), Blocks.AIR.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            level.setBlockAndUpdate(start, Blocks.SAND.defaultBlockState());
            return false;
        }
        if (sand < 60) return false;
        LoggerFactory.getLogger("olympus-test").info("HELD free={} health={}", level.getBlockState(start).isAir(), p.getHealth());
        require(level.getBlockState(start).isAir(), "The legs are still in the sand");
        return flooded(level, p);
    }

    /** A shaft in solid rock. A wall at head height has just been cut, and there is a lake behind it. */
    private boolean flooded(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (flood++ == 0) {
            for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = -1; y <= 6; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), Blocks.STONE.defaultBlockState());
            for (int y = 0; y <= 2; y++) level.setBlockAndUpdate(start.offset(0, y, 0), Blocks.AIR.defaultBlockState());
            for (int x = -4; x <= -2; x++) for (int z = -2; z <= 2; z++) for (int y = 1; y <= 2; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), Blocks.WATER.defaultBlockState());
            p.setHealth(20);
            p.getInventory().add(new ItemStack(Items.COBBLESTONE, 16));
            p.snapTo(Vec3.atBottomCenterOf(start), 90, 0);
            p.connection.resetPosition();
            level.setBlockAndUpdate(start.offset(-1, 1, 0), Blocks.AIR.defaultBlockState());
            return false;
        }
        wet |= p.isInWater();
        // This is about the dam. Climbing out of the shaft is what the watch for holes would do next.
        HoleWatch.clear();
        if (flood < 400) return false;
        int stones = 16 - p.getInventory().countItem(Items.COBBLESTONE);
        LoggerFactory.getLogger("olympus-test").info("FLOODED wet={} still={} stones={} health={}", wet, p.isInWater(), stones, p.getHealth());
        require(wet, "The water never reached the shaft");
        require(!p.isInWater() && level.getFluidState(start).isEmpty(), "The shaft is still flooded");
        require(stones >= 1 && stones <= 4 && p.getHealth() >= 19, "Used " + stones + " stones, health " + p.getHealth());
        return aside(level, p);
    }

    /** The same shaft: nothing over it can be cut without letting the lake back in, so he tunnels off to a side first. */
    private boolean aside(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (side++ == 0) {
            p.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
            skill = new SideCut(new Claims(new ProjectJournal(java.nio.file.Path.of("aside", "project.json"))));
        }
        var result = Solo.tick(skill, (carpet.patches.EntityPlayerMPFake) p);
        if (result == Skill.Outcome.RUNNING && side < 900) return false;
        LoggerFactory.getLogger("olympus-test").info("ASIDE result={} ticks={} at={} health={}", result, side,
                p.blockPosition().subtract(start), p.getHealth());
        skill.stop((carpet.patches.EntityPlayerMPFake) p);
        require(result == Skill.Outcome.SUCCESS && !p.isInWater() && p.blockPosition().distManhattan(start) >= 3 && p.getX() > start.getX() - 1,
                "Did not get away from the water: " + skill.detail());
        return footed(level, p);
    }

    /** Most of the body hangs over a hole with lava in it, with one edge still on the stone. */
    private boolean footed(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (foot++ == 0) {
            for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = -1; y <= 6; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), (y < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            level.setBlockAndUpdate(start.offset(1, -1, 0), Blocks.LAVA.defaultBlockState());
            Survival.inputs((carpet.patches.EntityPlayerMPFake) p).stopMovement();
            p.setDeltaMovement(Vec3.ZERO);
            p.snapTo(start.getX() + 1.1, start.getY(), start.getZ() + 0.5, 90, 0);
            p.connection.resetPosition();
            return false;
        }
        if (foot < 5) return false;
        var fake = (carpet.patches.EntityPlayerMPFake) p;
        if (foot == 5) {
            skill = Foothold.needed(fake);
            require(skill != null, "The overhang was not noticed at " + p.position());
        }
        var result = Solo.tick(skill, fake);
        if (result == Skill.Outcome.RUNNING && foot < 200) return false;
        skill.stop(fake);
        LoggerFactory.getLogger("olympus-test").info("FOOTED result={} ticks={} at={} health={}", result, foot, p.position(), p.getHealth());
        require(result == Skill.Outcome.SUCCESS && p.blockPosition().equals(start) && p.getHealth() == 20, "Not back on the stone");
        level.setBlockAndUpdate(start.offset(1, -1, 0), Blocks.STONE.defaultBlockState());
        return ashore(level, p);
    }

    /** On fire on the shore of a lava pool. The current of his own water must not carry him in. */
    private boolean ashore(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (shore++ == 0) {
            for (int x = 1; x <= 4; x++) for (int z = -2; z <= 2; z++) level.setBlockAndUpdate(start.offset(x, -1, z), Blocks.LAVA.defaultBlockState());
            Survival.inputs((carpet.patches.EntityPlayerMPFake) p).stopMovement();
            p.setDeltaMovement(Vec3.ZERO);
            p.setHealth(20);
            p.snapTo(start.getX() + 0.7, start.getY(), start.getZ() + 0.5, 90, 0);
            p.connection.resetPosition();
            p.igniteForSeconds(15);
            return false;
        }
        require(p.isAlive() && !p.isInLava(), "Carried into the lava");
        if (shore < 120) return false;
        LoggerFactory.getLogger("olympus-test").info("ASHORE at={} fire={} health={}", p.position(), p.isOnFire(), p.getHealth());
        require(!p.isOnFire() && p.getHealth() >= 17 && p.getInventory().countItem(Items.WATER_BUCKET) == 1, "Not put out");
        for (int x = 1; x <= 4; x++) for (int z = -2; z <= 2; z++) level.setBlockAndUpdate(start.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        return walled(level, p);
    }

    /** At the end of a tunnel with an archer down the other end, and too weak to go and fight it. */
    private boolean walled(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (wall++ == 0) {
            tunnel(level, Blocks.STONE);
            Survival.inputs((carpet.patches.EntityPlayerMPFake) p).stopMovement();
            p.setDeltaMovement(Vec3.ZERO);
            p.snapTo(start.getX() + 0.5, start.getY(), start.getZ() + 0.5, -90, 0);
            p.connection.resetPosition();
            p.setHealth(7);
            archer = net.minecraft.world.entity.EntityTypes.SKELETON.create(level, net.minecraft.world.entity.EntitySpawnReason.EVENT);
            require(archer != null, "No skeleton");
            archer.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            archer.setPersistenceRequired();
            archer.snapTo(start.getX() + 9.5, start.getY(), start.getZ() + 0.5, 90, 0);
            require(level.addFreshEntity(archer), "The skeleton did not spawn");
            return false;
        }
        require(p.isAlive(), "Shot dead in the tunnel");
        boolean closed = false;
        for (int x = 1; x <= 2; x++) closed |= level.getBlockState(start.offset(x, 0, 0)).is(Blocks.COBBLESTONE)
                && level.getBlockState(start.offset(x, 1, 0)).is(Blocks.COBBLESTONE);
        if (!closed) {
            require(wall < 160, "The tunnel is still open, health " + p.getHealth());
            return false;
        }
        LoggerFactory.getLogger("olympus-test").info("WALLED ticks={} health={}", wall, p.getHealth());
        require(!p.hasLineOfSight(archer), "The archer still sees him");
        archer.discard();
        tunnel(level, Blocks.AIR);
        p.setHealth(20);
        return crowded(level, p);
    }

    /** One step from the table with somebody planted in between, as a finished builder does. */
    private boolean crowded(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        var fake = (carpet.patches.EntityPlayerMPFake) p;
        if (crowd++ == 0) {
            for (int x = -1; x <= 10; x++) for (int z = -1; z <= 1; z++)
                level.setBlockAndUpdate(start.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(start.offset(2, 0, 0), Blocks.CRAFTING_TABLE.defaultBlockState());
            Survival.inputs(fake).stopMovement();
            p.setDeltaMovement(Vec3.ZERO);
            p.snapTo(start.getX() + 0.5, start.getY(), start.getZ() + 0.5, -90, 0);
            p.connection.resetPosition();
            p.getInventory().add(new ItemStack(Items.OAK_PLANKS, 8));
            bystander = net.minecraft.world.entity.EntityTypes.VILLAGER.create(level, net.minecraft.world.entity.EntitySpawnReason.EVENT);
            require(bystander != null, "No bystander");
            bystander.setNoAi(true);
            bystander.snapTo(start.getX() + 1.5, start.getY(), start.getZ() + 0.5, 90, 0);
            require(level.addFreshEntity(bystander), "The bystander did not spawn");
            skill = new Workbench(new Claims(new ProjectJournal(java.nio.file.Path.of("crowd", "project.json"))),
                    new Craft("chest", 1), start.offset(2, 0, 0), null);
            return false;
        }
        if (crowd < 5) return false;
        var result = Solo.tick(skill, fake);
        require(result != Skill.Outcome.FAILED && crowd < 300, "Kept from the table: " + skill.detail() + " at " + p.position());
        if (result != Skill.Outcome.SUCCESS) return false;
        skill.stop(fake);
        LoggerFactory.getLogger("olympus-test").info("CROWDED ticks={} at={}", crowd, p.position().subtract(Vec3.atLowerCornerOf(start)));
        require(p.getInventory().countItem(Items.CHEST) == 1, "No chest");
        require(bystander.position().distanceTo(Vec3.atBottomCenterOf(start.offset(1, 0, 0))) < 0.6, "The bystander was moved");
        bystander.discard();
        level.setBlockAndUpdate(start.offset(2, 0, 0), Blocks.AIR.defaultBlockState());
        return perched(level, p);
    }

    private void tunnel(net.minecraft.server.level.ServerLevel level, net.minecraft.world.level.block.Block rock) {
        for (int x = -1; x <= 10; x++) for (int z = -1; z <= 1; z++) for (int y = 0; y <= 2; y++)
            level.setBlockAndUpdate(start.offset(x, y, z), (z == 0 && y < 2 && x >= 0 && x < 10 ? Blocks.AIR : rock).defaultBlockState());
    }

    /** The last leaf of a crown, too high to drop from. The top of a cliff is five blocks away and two lower. */
    private boolean perched(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        var leaf = start.above(12);
        if (perch++ == 0) {
            for (int x = -7; x <= 7; x++) for (int z = -5; z <= 5; z++) for (int y = 0; y <= 18; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), (x <= -5 && y <= 10 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            level.setBlockAndUpdate(leaf, Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DISTANCE, 1));
            p.setHealth(20);
            p.snapTo(Vec3.atBottomCenterOf(leaf.above()), 0, 0);
            p.connection.resetPosition();
            descent = new TreeDescent(new Claims(new ProjectJournal(java.nio.file.Path.of("perch", "project.json"))));
            return false;
        }
        if (perch < 10) return false;
        var result = Solo.tick(descent, (carpet.patches.EntityPlayerMPFake) p);
        if (result == Skill.Outcome.RUNNING && perch < 600) return false;
        LoggerFactory.getLogger("olympus-test").info("PERCHED result={} ticks={} at={} health={}", result, perch,
                p.blockPosition().subtract(start), p.getHealth());
        require(result == Skill.Outcome.SUCCESS && p.getX() < start.getX() - 4, "Still up there: " + descent.detail());
        require(p.getHealth() == 20, "Fell, health " + p.getHealth());
        return dropped(level, p);
    }

    /** The same leaf eight blocks up, and nothing to walk or build to. He drops, and it costs him five health. */
    private boolean dropped(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        var leaf = start.above(7);
        if (drop++ == 0) {
            for (int x = -7; x <= 7; x++) for (int z = -5; z <= 5; z++) for (int y = 0; y <= 18; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(leaf, Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DISTANCE, 1));
            p.snapTo(Vec3.atBottomCenterOf(leaf.above()), 0, 0);
            p.connection.resetPosition();
            descent = new TreeDescent(new Claims(new ProjectJournal(java.nio.file.Path.of("perch", "project.json"))));
            return false;
        }
        if (drop < 10) return false;
        var result = Solo.tick(descent, (carpet.patches.EntityPlayerMPFake) p);
        if (result == Skill.Outcome.RUNNING && drop < 600) return false;
        LoggerFactory.getLogger("olympus-test").info("DROPPED result={} ticks={} at={} health={}", result, drop,
                p.blockPosition().subtract(start), p.getHealth());
        require(result == Skill.Outcome.SUCCESS && p.getBlockY() == start.getY(), "Still up there: " + descent.detail());
        require(p.getHealth() >= 14, "Fell too far, health " + p.getHealth());
        return trunk(level, p);
    }

    /** A giant spruce with a wide crown at 24 blocks: a side branch near the edge, the trunk three steps in. */
    private boolean trunk(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        int crown = 24;
        if (tall++ == 0) {
            for (int x = -7; x <= 7; x++) for (int z = -5; z <= 5; z++) for (int y = 0; y <= 30; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), Blocks.AIR.defaultBlockState());
            for (int y = 0; y <= crown + 4; y++) for (int x = 0; x <= 1; x++) for (int z = 0; z <= 1; z++)
                level.setBlockAndUpdate(start.offset(x, y, z), Blocks.SPRUCE_LOG.defaultBlockState());
            for (int x = -3; x <= 4; x++) for (int z = -3; z <= 4; z++) if (level.getBlockState(start.offset(x, crown, z)).isAir())
                level.setBlockAndUpdate(start.offset(x, crown, z), Blocks.SPRUCE_LEAVES.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DISTANCE, 1));
            // Two logs of a branch with nothing under them.
            for (int y = 1; y <= 2; y++) level.setBlockAndUpdate(start.offset(4, crown + y, 0), Blocks.SPRUCE_LOG.defaultBlockState());
            p.setHealth(20);
            p.snapTo(Vec3.atBottomCenterOf(start.offset(3, crown + 1, 0)), 0, 0);
            p.connection.resetPosition();
            descent = new TreeDescent(new Claims(new ProjectJournal(java.nio.file.Path.of("perch", "project.json"))));
            return false;
        }
        if (tall < 10) return false;
        var result = Solo.tick(descent, (carpet.patches.EntityPlayerMPFake) p);
        if (result == Skill.Outcome.RUNNING && tall < 4000) return false;
        LoggerFactory.getLogger("olympus-test").info("TRUNK result={} ticks={} at={} health={}", result, tall,
                p.blockPosition().subtract(start), p.getHealth());
        require(result == Skill.Outcome.SUCCESS && p.getBlockY() <= start.getY() + 1, "Still up there: " + descent.detail());
        require(p.getHealth() >= 17, "Fell, health " + p.getHealth());
        return true;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
