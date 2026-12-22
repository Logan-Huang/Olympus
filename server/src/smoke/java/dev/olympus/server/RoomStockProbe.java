package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.stream.IntStream;

/** Disposable stock fixture. Supply credits come from actual menu operations,
 * never from manually declaring the contents of a box as crew-owned. */
public final class RoomStockProbe {
    private final Agent atlas = new Agent("Atlas","Atlas");
    private Tasks tasks;
    private BlockPos door;
    private List<Interior.Piece> boxes;
    private List<Interior.Piece> expansion;
    private Skill action;
    private BlockPos stove;
    private int phase, ticks;
    private net.minecraft.world.entity.Entity passer;
    private final boolean crowdedKitchen = "blocked".equals(System.getProperty("olympus.test.kitchenMeal"));
    private int stoveBlocked;
    private int wait;

    public boolean tick(ServerPlayer actor) {
        var p = (EntityPlayerMPFake) actor;
        var bag = p.getInventory();
        var level = p.level();
        if (++ticks == 1) {
            tasks = StockProbe.tasks();
            level.getServer().tickRateManager().setTickRate(70);
            var plan = Blueprint.cottage("hearth",7,7,"oak",0);
            door = p.blockPosition().south(3);
            var state = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.SOUTH);
            level.setBlock(door,state,2);
            level.setBlock(door.above(),state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER),2);
            for (int dx=-3; dx<=3; dx++) if (dx!=0) for (int y=0;y<3;y++)
                level.setBlockAndUpdate(door.offset(dx,y,0),Blocks.OAK_PLANKS.defaultBlockState());
            var home = new ProjectJournal.Entry(1,"Hearth house","built",door.getX()-3,door.getY(),door.getZ(),7,7,
                    List.of("Atlas","Hermes","Athena"),plan.blocks(),IntStream.range(0,plan.blocks().size()).boxed().toList());
            tasks.settlement.record(home);
            expansion = Interior.from(home).additions(home);
            if (Boolean.getBoolean("olympus.test.kitchenMeal") || crowdedKitchen) {
                stove = Interior.from(home).pieces().stream().filter(piece -> piece.kind() == Interior.Kind.STOVE)
                        .findFirst().orElseThrow().at();
                level.setBlockAndUpdate(stove, Blocks.FURNACE.defaultBlockState());
                FinishReceipt.record(p, stove, "furniture");
                bag.clearContent();
                bag.setItem(0, new ItemStack(Items.CHICKEN));
                bag.setItem(1, new ItemStack(Items.OAK_PLANKS, 3));
                p.getFoodData().setFoodLevel(11);
                p.getFoodData().setSaturation(0);
                p.setHealth(8);
                return false;
            }
            boxes = Interior.from(home).pieces().stream().filter(b -> b.kind() == Interior.Kind.CHEST
                    || b.kind() == Interior.Kind.PANTRY)
                    .sorted(java.util.Comparator.comparing(b -> b.kind() != Interior.Kind.CHEST)).toList();
            check(boxes.size() == 3 && boxes.getFirst().kind() == Interior.Kind.CHEST, "Missing room bays " + boxes);
            for (var piece : boxes) level.setBlockAndUpdate(piece.at(),
                    (piece.kind()==Interior.Kind.CHEST ? Blocks.CHEST : Blocks.BARREL).defaultBlockState());
            var full = (Container) level.getBlockEntity(boxes.getFirst().at());
            for (int i=0; i<25; i++) full.setItem(i,new ItemStack(Items.WHEAT_SEEDS,64));
            full.setItem(25,new ItemStack(Items.COBBLESTONE,62));
            full.setItem(26,new ItemStack(Items.OAK_PLANKS,2));
            reset(p);
            return false;
        }
        check(ticks < 1700, "Stock timeout phase " + phase + " at " + p.position() + " " +
                (action == null ? "waiting" : action.detail()));
        if (stove != null) {
            if (action == null) {
                if (!p.onGround()) return false;
                check(!Sight.sees(p, stove), "Porch has direct sight of stove");
                action = new FoodTrip(atlas, tasks, tasks.settlement, door.north(), 0, false);
            }
            if (crowdedKitchen && stoveBlocked < 12 && p.getBlockZ() > door.getZ()
                    && p.onGround() && p.getDeltaMovement().horizontalDistance() <= .03
                    && Sight.sees(p, stove) && p.getEyePosition().distanceToSqr(Vec3.atCenterOf(stove)) <= 4.3 * 4.3) {
                if (passer == null) {
                    passer = net.minecraft.world.entity.EntityTypes.ARMOR_STAND.create(level,
                            net.minecraft.world.entity.EntitySpawnReason.EVENT);
                    passer.setNoGravity(true);
                    passer.snapTo(p.getEyePosition().lerp(Vec3.atCenterOf(stove), .5).add(0, -1, 0));
                    check(level.addFreshEntity(passer), "Missing kitchen passerby");
                }
                check(Sight.aim(p, stove, Vec3.atCenterOf(stove)) == null,
                        "Stove obstruction missed at " + p.position() + " wait " + stoveBlocked);
                check(p.containerMenu == p.inventoryMenu
                        && bag.countItem(Items.CHICKEN) == 1, "Used the kitchen through a passerby");
                stoveBlocked++;
            } else if (passer != null) {
                passer.discard();
                passer = null;
            }
            var result = action.tick(p);
            check(passer == null || p.containerMenu == p.inventoryMenu, "Clicked through kitchen passerby");
            if (result == Skill.Outcome.RUNNING) return false;
            action.stop(p);
            check(result == Skill.Outcome.SUCCESS && p.getFoodData().getFoodLevel() > 11, action.detail());
            check(level.getBlockState(stove).is(Blocks.FURNACE) && ((Container)level.getBlockEntity(stove)).isEmpty(),
                    "Oven missing or occupied");
            check(bag.countItem(Items.CHICKEN) + bag.countItem(Items.COOKED_CHICKEN) == 0
                    && bag.countItem(Items.OAK_PLANKS) == 2, "Unexpected kitchen balance");
            check(p.getBlockZ() < door.getZ() && !level.getBlockState(door).getValue(DoorBlock.OPEN), "Door not secured");
            check(!crowdedKitchen || stoveBlocked == 12, "Did not exercise a blocked stove");
            Olympus.LOG.info("KITCHEN_MEAL ticks={} hunger={} door=closed blocked={}", ticks, p.getFoodData().getFoodLevel(), stoveBlocked);
            return true;
        }
        if (action == null) {
            if (!p.onGround()) return false;
            if (phase < 3) {
                var pos = boxes.get(phase).at();
                check(tasks.storage().placed(p,pos),"No witness at " + pos);
                action = new Transfer("oak_planks",bag.countItem(Items.OAK_PLANKS),true,pos,tasks.storage()).shared();
                if (phase == 0) {
                    action = new AtBlock(tasks.claims(), pos, action);
                    passer = net.minecraft.world.entity.EntityTypes.ARMOR_STAND.create(level,
                            net.minecraft.world.entity.EntitySpawnReason.EVENT);
                    passer.setNoGravity(true);
                    passer.snapTo(p.getEyePosition().lerp(Vec3.atCenterOf(pos), 0.4).add(0,-1,0));
                    check(level.addFreshEntity(passer) && Sight.sees(p, pos)
                            && Sight.aim(p, pos, Vec3.atCenterOf(pos)) == null, "Missing chest obstruction");
                }
            } else if (phase == 6) {
                check(tasks.furnishings.needsSpace(p, tasks), "Full chest was not reported");
                var next = tasks.furnishings.plan(atlas, p, tasks, tasks.settlement, false);
                check(next != null && next.goal().objective().startsWith("Make room"), "No household expansion " + next);
                action = next.action();
            } else {
                var job = tasks.furnishings.store(atlas,p,tasks,tasks.settlement);
                check(job != null,"No trip for phase " + phase + " " + tasks.storage().snapshot());
                action = job.action();
                check(tasks.furnishings.store(atlas,p,tasks,tasks.settlement)==null, "Room lock failed");
            }
        }
        if (passer != null && wait == 12) {
            passer.discard();
            passer = null;
        }
        var outcome = action.tick(p);
        if (passer != null) {
            ++wait;
            check(outcome == Skill.Outcome.RUNNING && p.containerMenu == p.inventoryMenu
                    && bag.countItem(Items.OAK_PLANKS) == 7, "Transfer did not wait for a clear crosshair");
        }
        if (outcome==Skill.Outcome.RUNNING) return false;
        action.stop(p);
        check(outcome==Skill.Outcome.SUCCESS && p.containerMenu==p.inventoryMenu, "Phase " + phase
                + " failed " + action.detail() + " at " + p.position());
        if (phase >= 6) {
            var chest = expansion.getFirst().at();
            var bed = expansion.stream().filter(piece -> piece.kind() == Interior.Kind.BED).findFirst().orElseThrow();
            check(level.getBlockState(chest).is(Blocks.CHEST) && level.getBlockState(expansion.get(1).at()).isAir(),
                    "Should install one chest at a time");
            check(level.getBlockState(bed.at()).is(Blocks.BED.red()) && level.getBlockState(bed.head()).is(Blocks.BED.red())
                    && level.getBlockState(bed.at()).getValue(BedBlock.PART) == BedPart.FOOT
                    && level.getBlockState(bed.head()).getValue(BedBlock.PART) == BedPart.HEAD,
                    "Missing or wrong bed");
            check(p.getBlockZ() < door.getZ() && !level.getBlockState(door).getValue(DoorBlock.OPEN), "Door left open");
            var receipt = tasks.storage().remembered(p, chest);
            check(receipt != null && !tasks.furnishings.needsSpace(p, tasks), "Repeated order for new storage");
            if (phase == 6) {
                check(!receipt.opened() && bag.countItem(Items.OAK_PLANKS) == 0
                        && bag.countItem(Blocks.WOOL.red().asItem()) == 0 && bag.countItem(Items.CHEST) == 0
                        && bag.countItem(Blocks.BED.red().asItem()) == 0 && bag.countItem(Items.CRAFTING_TABLE) == 1,
                        "Incorrect payment for household expansion");
            } else {
                var box = (Container)level.getBlockEntity(chest);
                check(tasks.storage().fresh(receipt) && receipt.credited().equals(java.util.Map.of("dirt",128,"birch_planks",64))
                        && box.getItem(0).is(Items.BIRCH_PLANKS) && box.getItem(1).is(Items.DIRT) && box.getItem(2).is(Items.DIRT)
                        && box.countItem(Items.DIRT) == 128 && box.countItem(Items.BIRCH_PLANKS) == 64
                        && (phase != 7 || bag.countItem(Items.DIRT) == 64 && bag.countItem(Items.BIRCH_PLANKS) == 64),
                        "New chest not sorted or credited " + receipt);
                if (phase == 8) {
                    check(bag.countItem(Items.IRON_PICKAXE) == 1 && bag.countItem(Items.STONE_PICKAXE) == 0
                            && box.getItem(3).is(Items.STONE_PICKAXE) && box.getItem(3).getDamageValue() == 7,
                            "Spare tool lost or damaged");
                    Olympus.LOG.info("ROOM_EXPANSION ticks={} chestsAdded=1 redBeds=1 planksSpent=11 woolSpent=3 sorted=192 toolStowed=true doorClosed=true", ticks);
                    return true;
                }
            }
        } else if (phase>=3) {
            if (phase==3) check(bag.countItem(Items.DIRT)==0 && level.getBlockState(door.north().below()).is(Blocks.DIRT)
                    && level.getBlockState(door.north().below(2)).is(Blocks.DIRT), "Unpaid or incomplete doorstep");
            check(p.getBlockZ()<door.getZ() && !level.getBlockState(door).getValue(DoorBlock.OPEN),"Door not secured");
            int total=0;
            for (int i=0; i<3; ++i) {
                var pos=boxes.get(i).at();
                var receipt=tasks.storage().remembered(p,pos);
                var box=(Container)level.getBlockEntity(pos);
                check(receipt!=null && tasks.storage().fresh(receipt),"Stale receipt after visit");
                int boards = i==2 ? phase==3?31:39 : 0;
                check(receipt.credited().getOrDefault("oak_planks",0)==boards
                        && box.countItem(Items.OAK_PLANKS)==boards+(i==0?2:0),"Scattered boards " + receipt);
                if (phase==5) {
                    int stone=i==0?2:i==1?384:0, slate=i==1?448:0;
                    check(receipt.credited().getOrDefault("cobblestone",0)==stone
                            && receipt.credited().getOrDefault("cobbled_deepslate",0)==slate
                            && box.countItem(Items.COBBLESTONE)==stone+(i==0?62:0)
                            && box.countItem(Items.COBBLED_DEEPSLATE)==slate,"Bad overflow " + receipt);
                    if (i == 0) check(box.getItem(26).is(Items.OAK_PLANKS) && box.getItem(26).getCount() == 2,
                            "Moved a private stack");
                    if (i == 1) for (int slot = 0; slot < 13; slot++)
                        check(box.getItem(slot).is(slot < 7 ? Items.COBBLED_DEEPSLATE : Items.COBBLESTONE)
                                && box.getItem(slot).getCount() == 64, "Barrel not sorted");
                    total += stone + slate;
                }
            }
            if (phase==5) {
                check(bag.countItem(Items.COBBLESTONE)==62 && bag.countItem(Items.COBBLED_DEEPSLATE)==64
                        && bag.countItem(Items.WHEAT_SEEDS)==21*64 && total==834,"Stock conservation failed");
                Olympus.LOG.info("ROOM_STOCK ticks={} boxes=3 planks=39 retainedPrivate=2 fullPack=36 deposits=834 " +
                        "slotsFreed=13 overflowVerified=true doorClosed=true",ticks);
            }
        }
        action = null;
        ++phase;
        reset(p);
        return false;
    }

    private void reset(EntityPlayerMPFake p) {
        var bag = p.getInventory();
        bag.clearContent();
        if (phase <= 3) {
            p.snapTo(Vec3.atBottomCenterOf(phase==3 ? door.north(3) : boxes.get(phase).stance()));
            p.connection.resetPosition();
        }
        if (phase<3) bag.setItem(0,new ItemStack(Items.OAK_PLANKS,List.of(7,11,13).get(phase)));
        if (phase==3) {
            p.level().setBlockAndUpdate(door.north().below(),Blocks.AIR.defaultBlockState());
            p.level().setBlockAndUpdate(door.north().below(2),Blocks.AIR.defaultBlockState());
            p.level().setBlockAndUpdate(door.north().below(3),Blocks.DIRT.defaultBlockState());
            bag.setItem(0,new ItemStack(Items.DIRT,2));
        }
        if (phase==4) bag.setItem(0,new ItemStack(Items.OAK_PLANKS,64));
        if (phase==5) for (int i=0; i<36; ++i)
            bag.setItem(i,new ItemStack(i<8?Items.COBBLED_DEEPSLATE:i<15?Items.COBBLESTONE:Items.WHEAT_SEEDS,64));
        if (phase == 6) {
            bag.add(new ItemStack(Items.OAK_PLANKS,11));
            bag.add(new ItemStack(Blocks.WOOL.red().asItem(),3));
            bag.add(new ItemStack(Items.CRAFTING_TABLE));
        }
        if (phase == 7) for (int i=0; i<5; ++i)
            bag.setItem(i,new ItemStack(i<3 ? Items.DIRT : Items.BIRCH_PLANKS,64));
        if (phase == 8) {
            var spare = new ItemStack(Items.STONE_PICKAXE);
            spare.setDamageValue(7);
            bag.setItem(0, new ItemStack(Items.IRON_PICKAXE));
            bag.setItem(1, spare);
        }
    }

    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
}
