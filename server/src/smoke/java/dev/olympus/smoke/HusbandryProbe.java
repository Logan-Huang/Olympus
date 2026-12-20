package dev.olympus.smoke;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated pond, ordinary crafting inputs, wild animals and melee opponents. No production hooks. */
final class HusbandryProbe {
    private enum Stage { CAST, CANCEL, CATCH, NAMED, WOLF, CAT, PARROT, CRITICAL, AUTOMATIC }
    private Stage stage = Stage.CAST;
    private int ticks;
    private TamableAnimal pet;
    private Mob enemy;
    private int before;
    private float health;
    private boolean airborne;
    private double takeoff;
    private boolean cast;
    private int noLine;
    private float critical;
    private Mob sheep;
    private Mob named;
    private boolean falling;
    private int smith;
    private int smithSettled;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(p != null && p.isAlive(), "No living worker");
        if (Boolean.getBoolean("olympus.test.hunt")) {
            var pack = p.getInventory();
            if (smith > 0) {
                check(++smith < 420, "The iron pickaxe order did not return its bench");
                if (pack.countItem(Items.IRON_PICKAXE) != 1 || pack.countItem(Items.CRAFTING_TABLE) != 1 || ++smithSettled < 12) return false;
                check(pack.countItem(Items.IRON_INGOT) == 0 && pack.countItem(Items.STICK) == 0, "Unpaid iron pickaxe");
                LoggerFactory.getLogger("olympus-test").info("SMITH verified ticks={} pick=1 ironSpent=3 sticksSpent=2 benchPacked=true", smith);
                return true;
            }
            if (++ticks == 1) {
                server.tickRateManager().setTickRate(70);
                pack.add(new ItemStack(Items.STONE_AXE));
                var level = p.level();
                named = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
                sheep = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
                named.setCustomName(Component.literal("Protected"));
                named.setNoAi(true);
                sheep.setNoAi(true);
                named.snapTo(p.position().add(1, 0, -2), 0, 0);
                sheep.snapTo(p.position().add(5, 0, 0), 0, 0);
                check(level.addFreshEntity(named) && level.addFreshEntity(sheep), "No herd");
                command.accept("combat Atlas true");
                command.accept("mode Atlas civilization");
            }
            check(ticks < 390, "No witnessed hunting drop");
            check(named.getHealth() == named.getMaxHealth(), "Named sheep was harmed");
            if (p.fallDistance > 0 && p.getDeltaMovement().y < 0) falling = true;
            if (sheep.isAlive() || pack.countItem(Items.MUTTON) == 0) return false;
            check(falling && pack.getNonEquipmentItems().stream().anyMatch(s -> s.is(net.minecraft.tags.ItemTags.WOOL))
                    && pack.getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.STONE_AXE) && s.getDamageValue() > 0),
                    "No descending hit, wool or tool wear");
            LoggerFactory.getLogger("olympus-test").info("HUNT verified ticks={} mutton={} wool=true namedUnhurt=true", ticks, pack.countItem(Items.MUTTON));
            command.accept("mode Atlas manual");
            pack.add(new ItemStack(Items.IRON_INGOT, 3));
            pack.add(new ItemStack(Items.STICK, 2));
            pack.add(new ItemStack(Items.CRAFTING_TABLE));
            command.accept("work Atlas iron_pickaxe");
            smith = 1;
            return false;
        }
        check(++ticks < (stage == Stage.CATCH ? 5200 : stage == Stage.CAST ? 600 : 500),
                "Timed out in " + stage + " at " + p.position());
        var inv = p.getInventory();
        var level = p.level();
        switch (stage) {
            case CAST -> {
                if (ticks == 1) {
                    server.tickRateManager().setTickRate(75);
                    check(inv.isEmpty(), "Unexpected inventory");
                    var here = p.blockPosition();
                    level.setBlockAndUpdate(here.west(2), Blocks.CRAFTING_TABLE.defaultBlockState());
                    for (int y = -2; y <= -1; y++) for (int x = -5; x <= 5; x++) for (int z = 2; z <= 10; z++)
                        level.setBlockAndUpdate(here.offset(x, y, z), Blocks.WATER.defaultBlockState());
                    inv.setItem(0, new ItemStack(Items.STICK, 3));
                    inv.setItem(1, new ItemStack(Items.STRING, 2));
                    command.accept("work Atlas fish");
                }
                if (p.fishing != null && p.fishing.isInWater()) {
                    check(inv.countItem(Items.STICK) == 0 && inv.countItem(Items.STRING) == 0
                            && inv.countItem(Items.FISHING_ROD) == 1, "Expected crafted rod");
                    command.accept("stop");
                    advance(Stage.CANCEL);
                }
            }
            case CANCEL -> {
                if (ticks < 5) break;
                check(p.fishing == null && p.getStats().getValue(Stats.CUSTOM, Stats.FISH_CAUGHT) == 0,
                        "Cancelled cast still active");
                command.accept("resume");
                command.accept("work Atlas fish");
                advance(Stage.CATCH);
            }
            case CATCH -> {
                cast |= p.fishing != null && p.fishing.isInWater();
                noLine = p.fishing != null ? 0 : noLine + 1;
                check(noLine < 100, "Cast ended without fish");
                if (inv.countItem(Items.COD) + inv.countItem(Items.SALMON)
                        + inv.countItem(Items.TROPICAL_FISH) + inv.countItem(Items.PUFFERFISH) == 0) break;
                check(cast && p.fishing == null && p.getStats().getValue(Stats.CUSTOM, Stats.FISH_CAUGHT) == 1,
                        "Fish pickup lacks vanilla evidence");
                advance(Stage.NAMED);
            }
            case NAMED -> {
                if (ticks == 8) {
                    pet = EntityTypes.WOLF.create(level, EntitySpawnReason.EVENT);
                    check(pet != null, "No wolf fixture");
                    pet.setCustomName(Component.literal("QA.Reserved"));
                    pet.setNoAi(true);
                    pet.snapTo(p.position().add(1.65, 0, 0), 0, 0);
                    check(level.addFreshEntity(pet), "No named wolf");
                    inv.setItem(6, new ItemStack(Items.BONE, 16));
                    command.accept("work Atlas tame_wolf");
                }
                if (ticks < 25) break;
                check(!pet.isTame() && inv.countItem(Items.BONE) == 16, "Touched a named animal");
                pet.discard();
                advance(Stage.WOLF);
            }
            case WOLF, CAT, PARROT -> {
                Item bait = stage == Stage.WOLF ? Items.BONE : stage == Stage.CAT ? Items.COD : Items.WHEAT_SEEDS;
                if (ticks == 5) {
                    pet = switch (stage) {
                        case WOLF -> EntityTypes.WOLF.create(level, EntitySpawnReason.EVENT);
                        case CAT -> EntityTypes.CAT.create(level, EntitySpawnReason.EVENT);
                        default -> EntityTypes.PARROT.create(level, EntitySpawnReason.EVENT);
                    };
                    check(pet != null, "No fixture in " + stage);
                    pet.setNoAi(true);
                    pet.getRandom().setSeed(20261217L);
                    pet.snapTo(p.position().add(0, 0, stage == Stage.WOLF ? -4 : -1.65), 0, 0);
                    check(level.addFreshEntity(pet), "Cannot place animal");
                    inv.setItem(6, new ItemStack(bait, 32));
                    before = inv.countItem(bait);
                    command.accept(switch (stage) {
                        case WOLF -> "work Atlas tame_wolf";
                        case CAT -> "work Atlas tame_cat";
                        default -> "work Atlas tame_parrot";
                    });
                }
                if (ticks < 5 || !pet.isTame()) break;
                check(pet.isOwnedBy(p) && inv.countItem(bait) < before, "Tame without cost or ownership");
                pet.discard();
                advance(stage == Stage.WOLF ? Stage.CAT : stage == Stage.CAT ? Stage.PARROT : Stage.CRITICAL);
            }
            case CRITICAL -> {
                if (ticks == 5) {
                    inv.setItem(7, new ItemStack(Items.IRON_AXE));
                    command.accept("combat Atlas true");
                }
                if (ticks < 40) break;
                if (ticks == 40) {
                    // A solid backstop keeps the melee opponent in reach after normal knockback.
                    var wall = p.blockPosition().west();
                    for (int y = 0; y < 3; y++) level.setBlockAndUpdate(wall.above(y), Blocks.STONE.defaultBlockState());
                    takeoff = p.getY();
                    enemy = husk(p, 1.5, false);
                    check(p.hurtServer(level, p.damageSources().mobAttack(enemy), 1), "Fixture hit denied");
                }
                airborne |= !p.onGround() && p.getY() - takeoff > 1 && p.fallDistance > 0;
                if (enemy.getHealth() >= enemy.getMaxHealth()) break;
                critical = enemy.getMaxHealth() - enemy.getHealth();
                check(airborne && critical > 9 && enemy.getLastDamageSource(1).getDirectEntity() == p
                        && p.getMainHandItem().is(Items.IRON_AXE) && p.getMainHandItem().getDamageValue() > 0,
                        "No critical axe damage, measured " + critical);
                enemy.discard();
                advance(Stage.AUTOMATIC);
            }
            case AUTOMATIC -> {
                if (ticks < 50) break;
                if (ticks == 50) {
                    enemy = husk(p, 2.8, true);
                    health = p.getHealth();
                }
                if (enemy.getHealth() >= enemy.getMaxHealth()) break;
                check(p.getHealth() >= health && enemy.getLastDamageSource(1).getDirectEntity() == p,
                        "Expected defense against an advancing threat before injury");
                enemy.discard();
                command.accept("combat Atlas false");
                LoggerFactory.getLogger("olympus-test").info(
                        "HUSBANDRY rod=crafted cancelled=true fish=1 namedSkipped=true wolf=true cat=true parrot=true criticalDamage={} auto=true",
                        critical);
                return true;
            }
        }
        return false;
    }

    private void advance(Stage next) {
        stage = next;
        ticks = 0;
    }

    private static Mob husk(ServerPlayer p, double distance, boolean chase) {
        var husk = EntityTypes.HUSK.create(p.level(), EntitySpawnReason.EVENT);
        check(husk != null, "Missing melee opponent");
        husk.setNoAi(!chase);
        husk.snapTo(p.position().add(distance, 0, 0), 90, 0);
        check(p.level().addFreshEntity(husk), "No melee opponent");
        if (chase) husk.setTarget(p);
        return husk;
    }
}
