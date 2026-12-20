package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/** A manual Atlas in a disposable arena. Production orders receive no fixtures or privileged inputs. */
public final class GunpowderProbe {
    private enum Stage { COLLECT, NO_COMBAT, TOO_CLOSE, BLOCKED, CANCEL, SHOOT }
    private Stage stage = Stage.COLLECT;
    private GunpowderOrder order;
    private ItemEntity owned;
    private Creeper creeper;
    private Mob bystander;
    private ProjectJournal journal;
    private Claims claims;
    private int ticks;
    private boolean partly;
    private Vec3 stand;

    private static void check(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }

    public boolean tick(ServerPlayer actor) {
        var p = (EntityPlayerMPFake) actor;
        var inv = p.getInventory();
        var level = p.level();
        if (++ticks == 1) {
            level.getServer().tickRateManager().setTickRate(70);
            check(inv.isEmpty(), "Expected empty pack");
            var chat = PlayerChat.parse("@Atlas get 5 gunpowder");
            check(chat != null && chat.alias().equals("Atlas") && PlayerChat.gunpowder(chat.body()) == 5,
                    "Explicit count did not parse");
            journal = new ProjectJournal(Path.of("powder-probe", "project.json"));
            claims = new Claims(journal);
            owned = drop(p, -4, 8);
            owned.setThrower(p);
            drop(p, 4, 2);
            drop(p, 9, 3);
            order = new GunpowderOrder(claims, PlayerChat.gunpowder(chat.body()), false);
        }
        check(ticks < 850 && p.isAlive() && p.getHealth() == 20, "Unfinished or unsafe " + stage + " " + order.detail());
        check(owned.isAlive() && owned.getItem().getCount() == 8, "Took a thrown stack");
        var outcome = order.tick(p);
        if (stage == Stage.BLOCKED && bystander == null && p.isUsingItem() && p.getTicksUsingItem() >= 10) {
            bystander = EntityTypes.COW.create(level, EntitySpawnReason.EVENT);
            check(bystander != null, "No cow");
            spawn(p, bystander, 9);
        }
        if (stage == Stage.COLLECT && inv.countItem(Items.GUNPOWDER) == 2 && outcome == Skill.Outcome.RUNNING)
            partly = true;
        if (stage == Stage.CANCEL && p.isUsingItem() && p.getTicksUsingItem() >= 12) {
            order.stop(p);
            check(!p.isUsingItem() && inv.countItem(Items.ARROW) == 8, "A cancelled draw fired");
            stage = Stage.SHOOT;
            order = new GunpowderOrder(claims, 8, true);
            return false;
        }
        if (stage == Stage.SHOOT && creeper.isAlive())
            check(stand.distanceToSqr(p.position()) <= .15, "Approached the live creeper");
        if (outcome == Skill.Outcome.RUNNING) return false;
        order.stop(p);
        if (stage != Stage.COLLECT)
            check(outcome == Skill.Outcome.FAILED, "Claimed eight without enough drops");
        if (stage != Stage.SHOOT && stage != Stage.COLLECT)
            check(inv.countItem(Items.ARROW) == 8 && !p.isUsingItem(), "Fired while unsafe");
        switch (stage) {
            case COLLECT -> {
                check(outcome == Skill.Outcome.SUCCESS && partly && inv.countItem(Items.GUNPOWDER) == 5
                        && order.detail().contains("5/5"), "Unverified five: " + order.detail());
                inv.setItem(1, new ItemStack(Items.BOW));
                inv.setItem(2, new ItemStack(Items.ARROW, 8));
                creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.EVENT);
                check(creeper != null, "Missing creeper");
                spawn(p, creeper, 17);
                stage = Stage.NO_COMBAT;
            }
            case NO_COMBAT -> {
                check(order.detail().contains("disabled"), order.detail());
                creeper.snapTo(p.position().add(7, 0, 0), 90, 0);
                stage = Stage.TOO_CLOSE;
            }
            case TOO_CLOSE -> {
                check(order.detail().contains("hostile"), order.detail());
                creeper.snapTo(p.position().add(17, 0, 0), 90, 0);
                stage = Stage.BLOCKED;
            }
            case BLOCKED -> {
                check(bystander != null && order.detail().contains("bystander"), order.detail());
                bystander.discard();
                stand = p.position();
                stage = Stage.CANCEL;
            }
            case CANCEL -> throw new AssertionError("No draw: " + order.detail());
            case SHOOT -> {
                int used = 8 - inv.countItem(Items.ARROW);
                int count = inv.countItem(Items.GUNPOWDER);
                check(!creeper.isAlive() && used > 0 && used <= 6 && order.detail().contains(count + "/8")
                        && count >= 5 && count < 8 && inv.getItem(1).getDamageValue() == used, order.detail());
                LoggerFactory.getLogger("olympus-test").info(
                        "GUNPOWDER count=5 protectedDrop=8 blocked=true cancelled=true shots={} after={} ticks={}",
                        used, count, ticks);
                journal.close();
                return true;
            }
        }
        order = new GunpowderOrder(claims, 8, stage != Stage.NO_COMBAT);
        return false;
    }

    private static void spawn(ServerPlayer p, Mob mob, int east) {
        mob.setNoAi(true);
        mob.snapTo(p.position().add(east, 0, 0), 90, 0);
        check(p.level().addFreshEntity(mob) && p.hasLineOfSight(mob), "Fixture spawn failed");
    }

    private static ItemEntity drop(ServerPlayer p, int north, int count) {
        var item = new ItemEntity(p.level(), p.getX(), p.getY() + .1, p.getZ() - north,
                new ItemStack(Items.GUNPOWDER, count), 0, 0, 0);
        check(p.level().addFreshEntity(item), "Fixture drop failed");
        return item;
    }
}
