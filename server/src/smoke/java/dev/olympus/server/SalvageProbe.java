package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** Disposable server only. Two real deaths, an interrupted route, team and loose pickups. */
public final class SalvageProbe {
    private ServerPlayer dead;
    private BlockPos at;
    private int stage, ticks, waited, stable;
    private ItemEntity personal, addressed, protectedDrop;
    private Vec3 previous;
    private double travel;
    private boolean equipmentFirst;
    private Recovery gearTrip;
    private final boolean hollow = Boolean.getBoolean("olympus.test.dropHollow");
    private final boolean search = Boolean.getBoolean("olympus.test.crewSearch");
    private final boolean hillside = Boolean.getBoolean("olympus.test.hillside");
    private final boolean pocket = Boolean.getBoolean("olympus.test.orePocket");
    private final FieldKilnProbe kilns = Boolean.getBoolean("olympus.test.fieldKilns") ? new FieldKilnProbe() : null;
    private final SlopeDropsProbe steps = hillside && kilns != null ? new SlopeDropsProbe() : null;
    private final WindowTopProbe window = Boolean.getBoolean("olympus.test.windowTop") ? new WindowTopProbe() : null;
    private ItemEntity toolDrop;
    private int blindTicks;
    private final MineDropsProbe mine = System.getProperty("olympus.test.gearRecovery", "").equals("mine") ? new MineDropsProbe() : null;
    private final CampedDropsProbe camp = switch (System.getProperty("olympus.test.gearRecovery", "")) {
        case "camp" -> new CampedDropsProbe(false);
        case "horse" -> new CampedDropsProbe(true);
        default -> null;
    };

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (atlas == null) return false;
        if (window != null) return window.tick((carpet.patches.EntityPlayerMPFake) atlas, StockProbe.tasks());
        if (mine != null) return mine.tick((carpet.patches.EntityPlayerMPFake) atlas, command);
        if (camp != null) return camp.tick((carpet.patches.EntityPlayerMPFake) atlas, command);
        if (Boolean.getBoolean("olympus.test.gearRecovery")) return gearRecovery(atlas, command);
        if (steps != null) return steps.tick((carpet.patches.EntityPlayerMPFake)atlas, StockProbe.tasks());
        if (kilns != null) return kilns.tick((carpet.patches.EntityPlayerMPFake)atlas, StockProbe.tasks());
        if (hillside) return hillside(atlas, command);
        if (pocket) return orePocket(atlas, command);
        if (++ticks > 1800) throw new AssertionError("Salvage timeout stage " + stage);
        var p = server.getPlayerList().getPlayerByName("AI.Hermes");
        if (stage == 0) {
            server.tickRateManager().setTickRate(60);
            command.accept("spawn Hermes");
            stage++;
            return false;
        }
        if (p == null) return false;
        if (stage == 1) {
            if (!atlas.onGround() || !p.onGround()) return false;
            at = atlas.blockPosition();
            p.snapTo(Vec3.atBottomCenterOf(at.west(search ? 32 : 12)));
            p.connection.resetPosition();
            if (search) {
                // A worker behind the embankment cannot see the death pile.
                for (var pos : BlockPos.betweenClosed(at.west(7).north(3), at.west(7).south(3).above(2)))
                    p.level().setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
                p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            }
            command.accept("mode Atlas civilization");
            var pick = new ItemStack(Items.IRON_PICKAXE);
            pick.setDamageValue(17);
            atlas.getInventory().setItem(0, pick);
            atlas.getInventory().setItem(1, new ItemStack(Items.DIAMOND, 3));
            atlas.getInventory().setItem(2, new ItemStack(Items.OAK_LOG, 14));
            atlas.getInventory().setItem(3, new ItemStack(Items.IRON_CHESTPLATE));
            kill(atlas);
            return false;
        }
        if (stage == 2 || stage == 6) {
            if (atlas == dead) return false;
            if (!atlas.isAlive() || !atlas.getInventory().isEmpty() || atlas.distanceToSqr(Vec3.atBottomCenterOf(at)) < 20 * 20)
                throw new AssertionError("Expected a distant empty respawn");
            command.accept("mode Atlas manual");
            previous = null;
            waited = 0;
            stage++;
            return false;
        }
        if (personal != null && (!personal.isAlive() || !addressed.isAlive() || !protectedDrop.isAlive()))
            throw new AssertionError("Took a transfer, private drop or thrown item");
        var bag = p.getInventory();
        if (stage == 3) {
            if (++waited == 85) command.accept("mode Hermes civilization");
            if (waited < 85) return false;
            walked(p);
            if (bag.countItem(Items.DIAMOND) != 3 || bag.countItem(Items.OAK_LOG) != 14
                    || bag.countItem(Items.IRON_PICKAXE) != 1 || bag.countItem(Items.IRON_CHESTPLATE) != 1) return false;
            if (++stable < 4) return false;
            boolean original = false;
            for (var s : bag.getNonEquipmentItems())
                if (s.is(Items.IRON_PICKAXE) && s.getDamageValue() == 17) original = true;
            if (!original || travel < 8 || !atlas.getInventory().isEmpty()) throw new AssertionError("Unverified team pickups");
            if (search) {
                if (travel < 26 || bag.countItem(Items.DIAMOND_PICKAXE) != 1)
                    throw new AssertionError("Did not walk over from out of sight with the better pick");
                Olympus.LOG.info("CREW_SEARCH ticks={} travel={} pickDamage=17 ironChest=1 diamonds=3 logs=14", waited, travel);
                return true;
            }
            command.accept("mode Hermes manual");
            var base = p.blockPosition();
            personal = loose(p, base.west(6), new ItemStack(Items.NETHERITE_PICKAXE));
            personal.setThrower(atlas);
            addressed = loose(p, base.south(7), new ItemStack(Items.DIAMOND, 24));
            addressed.setTarget(UUID.randomUUID());
            protectedDrop = loose(p, base.east(7).south(6), new ItemStack(Items.NETHERITE_SWORD));
            var veto = DropVeto.of(p.level());
            veto.protect(protectedDrop.getUUID(), p.level().getGameTime());
            verifyPersistence(server, veto, protectedDrop.getUUID());
            var tool = new ItemStack(Items.DIAMOND_PICKAXE);
            tool.setDamageValue(29);
            if (hollow) {
                // A two-deep dip across the approach hides the far bank from the bottom.
                var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
                for (int z = 3; z <= 7; z++) for (int x = -10; x <= 10; x++) {
                    var lip = base.north(z).east(x).below();
                    p.level().setBlock(lip, air, 2);
                    if (z > 3 && z < 7) p.level().setBlock(lip.below(), air, 2);
                }
            }
            toolDrop = loose(p, base.north(9), tool);
            loose(p, base.east(4), new ItemStack(Items.COAL, 8));
            waited = stable = 0;
            stage++;
            return false;
        }
        if (stage == 4) {
            if (++waited == 130) command.accept("mode Hermes civilization");
            if (waited < 130) return false;
            walked(p);
            if (hollow && toolDrop.isAlive() && !p.hasLineOfSight(toolDrop)) blindTicks++;
            if (bag.countItem(Items.DIAMOND_PICKAXE) == 1 && bag.countItem(Items.COAL) == 0) equipmentFirst = true;
            if (bag.countItem(Items.DIAMOND_PICKAXE) != 1 || bag.countItem(Items.COAL) != 8) return false;
            if (++stable < 4) return false;
            if (!equipmentFirst || bag.countItem(Items.DIAMOND) != 3 || bag.countItem(Items.NETHERITE_PICKAXE) != 0)
                throw new AssertionError("Missed priority or ownership check");
            if (hollow && blindTicks == 0) throw new AssertionError("Tool never left sight");
            if (hollow) Olympus.LOG.info("SALVAGE_HOLLOW blindTicks={} item=diamond_pickaxe", blindTicks);
            command.accept("mode Hermes manual");
            stage++;
            return false;
        }
        if (stage == 5) {
            command.accept("mode Atlas civilization");
            atlas.getInventory().setItem(0, new ItemStack(Items.DIAMOND_BOOTS));
            atlas.getInventory().setItem(1, new ItemStack(Items.IRON_INGOT, 9));
            kill(atlas);
            return false;
        }
        if (++waited == 60) command.accept("mode Atlas civilization");
        if (waited < 60) return false;
        walked(atlas);
        if (atlas.getInventory().countItem(Items.DIAMOND_BOOTS) != 1
                || atlas.getInventory().countItem(Items.IRON_INGOT) != 9) return false;
        if (++stable < 4) return false;
        if (travel < 21) throw new AssertionError("Did not retry the walk to the known death position");
        Olympus.LOG.info("SALVAGE ticks={} crewStacks=4 looseGearFirst=true coal=8 protected=3 persisted=true retryWalk={}", ticks, travel);
        return true;
    }

    /** A filled pack plus worn equipment scatters 41 stacks into only 36 empty pack slots. */
    private boolean gearRecovery(ServerPlayer p, Consumer<String> command) {
        var pack = p.getInventory();
        if (++ticks > 750) throw new AssertionError("Gear recovery timeout, armor=" + p.getArmorValue()
                + " free=" + pack.getFreeSlot() + " stone=" + pack.countItem(Items.COBBLED_DEEPSLATE));
        if (stage == 0) {
            if (!p.onGround()) return false;
            p.level().getServer().tickRateManager().setTickRate(80);
            command.accept("mode Atlas civilization");
            var pick = new ItemStack(Items.DIAMOND_PICKAXE);
            pick.setDamageValue(191);
            pack.setItem(0, pick);
            for (int i = 1; i < 36; i++) pack.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            for (var item : java.util.List.of(Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS,
                    Items.DIAMOND_HELMET, Items.DIAMOND_BOOTS, Items.SHIELD)) {
                var piece = new ItemStack(item);
                piece.setDamageValue(17);
                p.setItemSlot(item == Items.SHIELD ? EquipmentSlot.OFFHAND : p.getEquipmentSlotForItem(piece), piece);
            }
            p.getRandom().setSeed(123L);
            kill(p);
            if (!pack.isEmpty()) throw new AssertionError("Vanilla death retained inventory");
            return false;
        }
        if (p == dead) return false;
        walked(p);
        var job = StockProbe.tasks().job(new Agent("Atlas", "Atlas"));
        if (gearTrip == null && job instanceof Recovery recovery) gearTrip = recovery;
        if (job != null && job == gearTrip && p.getArmorValue() > 0) equipmentFirst = true;
        if (pack.countItem(Items.COBBLED_DEEPSLATE) != 35 * 64 || p.getArmorValue() < 20
                || !p.getOffhandItem().is(Items.SHIELD)) return false;
        // The final item can enter the pack one tick before the job verifies its pickup.
        if (++stable < 3) return false;
        if (!equipmentFirst || gearTrip == null || !gearTrip.detail().equals("recover 2246/2246") || job == gearTrip)
            throw new AssertionError("Original recovery did not re-equip and finish " +
                    (gearTrip == null ? "missing task" : gearTrip.detail()));
        if (travel < 21 || p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.DIAMOND_PICKAXE) != 1
                || pack.getNonEquipmentItems().stream().noneMatch(s -> s.is(Items.DIAMOND_PICKAXE) && s.getDamageValue() == 191))
            throw new AssertionError("Expected a return on foot and the dropped pick");
        for (var slot : java.util.List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.OFFHAND)) {
            var piece = p.getItemBySlot(slot);
            if (piece.getDamageValue() != 17 || p.getStats().getValue(Stats.ITEM_PICKED_UP, piece.getItem()) != 1)
                throw new AssertionError("Expected the original worn " + slot);
        }
        Olympus.LOG.info("GEAR_RECOVERY ticks={} walked={} armor=20 shield=true pickDamage=191 stacks=41", ticks, travel);
        return true;
    }

    /** A visible gem on a one-block shelf next to a miner in a two-high tunnel. */
    private boolean orePocket(ServerPlayer p, Consumer<String> command) {
        if (++ticks > 450) throw new AssertionError("Stranded gem at " + at + " player=" + p.position());
        if (stage == 0) {
            if (!p.onGround()) return false;
            at = p.blockPosition();
            var rock = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
            p.snapTo(Vec3.atBottomCenterOf(at).add(-.18, 0, 0));
            p.connection.resetPosition();
            for (int x = -2; x <= 2; x++) for (int y = 0; y < 3; y++) for (int z = -1; z <= 1; z++) {
                if (z != 0 || x == -2 || x == 2 || y == 2 || x == 1 && y == 0)
                    p.level().setBlockAndUpdate(at.offset(x, y, z), rock);
            }
            toolDrop = new ItemEntity(p.level(), at.getX() + 1.83, at.getY() + 1.1, at.getZ() + .5,
                    new ItemStack(Items.DIAMOND), 0, 0, 0);
            if (!p.level().addFreshEntity(toolDrop)) throw new AssertionError("Missing gem");
            command.accept("mode Atlas civilization");
            stage++;
            return false;
        }
        walked(p);
        if (p.getInventory().countItem(Items.DIAMOND) != 1) return false;
        if (++stable < 3) return false;
        if (toolDrop.isAlive() || travel < .04 || travel > .45 || p.getBlockX() > at.getX()
                || !p.level().getBlockState(at.east()).is(net.minecraft.world.level.block.Blocks.STONE))
            throw new AssertionError("Invalid pocket pickup");
        Olympus.LOG.info("SALVAGE_POCKET ticks={} travel={} diamond=1", ticks, travel);
        return true;
    }

    private boolean hillside(ServerPlayer p, Consumer<String> command) {
        if (++ticks > 1200) throw new AssertionError("Hillside cleanup timed out after " + travel);
        if (stage == 0) {
            if (!p.onGround()) return false;
            p.level().getServer().tickRateManager().setTickRate(100);
            at = p.blockPosition();
            for (int x=4; x<=18; x++) for (int z=-5; z<=5; z++)
                for (int h=0; h<1+(x-4)/3; h++)
                    p.level().setBlockAndUpdate(at.offset(x,h,z), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
            loose(p, at.offset(3,0,0),new ItemStack(Items.ROTTEN_FLESH,3));
            loose(p, at.offset(6,1,1),new ItemStack(Items.COBBLESTONE,24));
            loose(p, at.offset(9,2,0),new ItemStack(Items.WHEAT_SEEDS,2));
            loose(p, at.offset(12,3,1),new ItemStack(Items.OAK_PLANKS,9));
            loose(p, at.offset(17,5,0),new ItemStack(Items.IRON_PICKAXE));
            command.accept("mode Atlas civilization");
            stage++;
            return false;
        }
        walked(p);
        var bag = p.getInventory();
        if (bag.countItem(Items.ROTTEN_FLESH)!=3 || bag.countItem(Items.COBBLESTONE)!=24
                || bag.countItem(Items.WHEAT_SEEDS)!=2 || bag.countItem(Items.OAK_PLANKS)!=9
                || bag.countItem(Items.IRON_PICKAXE)!=1) return false;
        if (++stable < 4) return false;
        if (travel<14) throw new AssertionError("Didn't climb the bank");
        Olympus.LOG.info("SALVAGE_HILL ticks={} walked={} stacks=5", ticks, travel);
        return true;
    }

    private void verifyPersistence(MinecraftServer server, DropVeto data, UUID id) {
        var dir = server.getWorldPath(LevelResource.ROOT).resolve("veto-test");
        try (var saved = new SavedDataStorage(dir, server.getFixerUpper(), server.registryAccess())) {
            saved.set(DropVeto.TYPE, data);
            saved.saveAndJoin();
        }
        data.setDirty();
        try (var saved = new SavedDataStorage(dir, server.getFixerUpper(), server.registryAccess())) {
            var restored = saved.get(DropVeto.TYPE);
            long now = server.overworld().getGameTime();
            if (restored == null || !restored.contains(id, now) || restored.contains(id, now + 144001))
                throw new AssertionError("Drop protection did not survive save and expire");
        }
    }

    private void kill(ServerPlayer player) {
        dead = player;
        at = player.blockPosition();
        var level = player.level();
        level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
        level.setRespawnData(LevelData.RespawnData.of(level.dimension(), at.east(26), 0, 0));
        if (!player.hurtServer(level, player.damageSources().genericKill(), 1000)) throw new AssertionError("Death rejected");
        travel = 0;
        stable = 0;
        stage++;
    }

    private void walked(ServerPlayer p) {
        if (previous != null) {
            var delta = p.position().subtract(previous);
            if (delta.length() > 0.6) throw new AssertionError("Nonphysical pickup movement");
            travel += delta.horizontalDistance();
        }
        previous = p.position();
    }

    private ItemEntity loose(ServerPlayer p, BlockPos where, ItemStack stack) {
        var drop = new ItemEntity(p.level(), where.getX() + .5, where.getY() + .2, where.getZ() + .5, stack, 0, 0, 0);
        if (!p.level().addFreshEntity(drop)) throw new AssertionError("Missing fixture item");
        return drop;
    }
}
