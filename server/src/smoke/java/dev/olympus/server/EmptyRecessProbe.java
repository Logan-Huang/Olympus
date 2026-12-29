package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable three-high recess. Default pays for the lift, -PlabCase=denied protects the cap
 * before planning, and -PlabCase=lost holds the actual drop out of the worker's pack. */
public final class EmptyRecessProbe implements SiteLab {
    private static final boolean DENIED = "denied".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean LOST = "lost".equals(System.getProperty("olympus.test.labCase"));
    private static final BlockPos START = new BlockPos(104, 103, 104);
    private static final BlockPos CAP = START.above(3);
    private static final Vec3 AIM = Vec3.atBottomCenterOf(CAP).add(0, 0.05, 0);
    private final Agent worker = new Agent("Atlas", "Atlas");
    private int ticks, staged, damage, age, cut, picked, placed, lifted;
    private CaveAscent ascent;
    private ItemEntity drop;

    @Override public int limit() { return 1_200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            command.accept("spawn Atlas");
            return false;
        }
        var p = SiteStage.player(server, worker);
        if (staged == 0) {
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            stage(p);
            staged = ticks;
            return false;
        }
        check(p != null && Survival.allowed(worker, p) && p.isAlive() && !p.isInLiquid() && !p.isOnFire() && p.getHealth() == 2
                && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage
                && p.getInventory().countItem(Items.ARROW) == 1, "Lost worker, health or arrow");
        if (ascent == null) {
            check(ticks - staged < 100, "Recess did not settle");
            if (!p.onGround() || p.level().getChunkSource().getChunkNow(START.getX() >> 4, START.getZ() >> 4) == null)
                return false;
            check(p.blockPosition().equals(START) && p.getFoodData().getFoodLevel() == 15
                    && LedgeExit.material(p) == null && visible(p) && Protection.permits(p, CAP)
                    && Sight.sees(p, START.below()) && Protection.permits(p, START.below())
                    && CaveAscent.minePassage(p), "Missing dry start or visible permitted cap");
            var tasks = StockProbe.tasks();
            if (DENIED) {
                // With the cap protected, the surrounding banks alone must admit the rescue.
                if (!CaveAscent.enclosed(p)) return false;
                deniedAscent(p, tasks);
                return true;
            }
            denied(p, tasks);
            check(visible(p) && Protection.permits(p, CAP), "Permission did not reset");
            Olympus.LOG.info("RECESS_START at={} hp={} food={} capRise=3 {}",
                    p.blockPosition(), p.getHealth(), p.getFoodData().getFoodLevel(), CaveAscent.landingView(p));
            ascent = CaveAscent.rescue(p, tasks, 0);
            check(ascent != null, "No rescue from the visible passage");
            return false;
        }

        age++;
        var result = Solo.tick(ascent, p);
        var stats = p.getStats();
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT);
        int collected = stats.getValue(Stats.ITEM_PICKED_UP, Items.DIRT);
        int used = stats.getValue(Stats.ITEM_USED, Items.DIRT);
        int held = p.getInventory().countItem(Items.DIRT);
        boolean open = p.level().getBlockState(CAP).isAir();
        boolean support = p.level().getBlockState(START).is(Blocks.DIRT);
        if (open && mined == 1 && cut == 0) cut = age;
        if (collected == 1 && held == 1 && !support && picked == 0) picked = age;
        if (support && used == 1 && held == 0 && placed == 0) placed = age;
        if (support && p.onGround() && p.blockPosition().equals(START.above()) && lifted == 0) lifted = age;
        if (LOST) {
            checkFooting(p, cut == 0 ? 0 : 1);
            if (cut != 0 && drop == null) delayDrop(p);
            check(cut == 0 ? visible(p) : open, "Unexpected cap change");
            if (result == Skill.Outcome.RUNNING && age < 200 && (cut == 0 || age - cut < 30)) return false;
        } else if (result == Skill.Outcome.RUNNING && age < 400) return false;

        var feet = p.blockPosition();
        Olympus.LOG.info("RECESS_RESULT age={} result={} detail={} feet={} hp={} mined={} collected={} used={} held={} "
                        + "cutAt={} pickedAt={} placedAt={} liftedAt={} capOpen={} support={}",
                age, result, ascent.detail(), feet, p.getHealth(), mined, collected, used, held,
                cut, picked, placed, lifted, open, support);
        ascent.stop(p);
        if (LOST) {
            check(result == Skill.Outcome.FAILED && ascent.detail().endsWith("no dirt collected for the first lift")
                    && cut > 0 && age - cut == 30 && picked == 0 && placed == 0 && lifted == 0
                    && drop != null && drop.isAlive() && drop.hasPickUpDelay() && drop.getItem().is(Items.DIRT)
                    && drop.getItem().getCount() == 1 && Protection.permits(p, CAP), "Missing bounded pickup failure");
            Olympus.LOG.info("RECESS_LOST wait={} drop={} unmoved=true", age - cut, drop.getId());
            return true;
        }
        check(result == Skill.Outcome.SUCCESS, "Rescue stopped at tick " + age + " " + ascent.detail());
        check(cut > 0 && picked > cut && placed > picked && lifted >= placed && lifted < age
                && mined == 1 && collected == 1 && used == 1 && held == 0 && open && support,
                "Missing cut, pickup, paid lift or grounded step");
        check(p.onGround() && feet.getY() == START.getY() + 2 && !feet.equals(START.above(2))
                && p.level().getBlockState(feet.below()).is(Blocks.STONE), "Did not reach the dry rim");
        return true;
    }

    /** Disposable fault injection only. Keep the single fresh vanilla drop loose for the entire wait. */
    private void delayDrop(EntityPlayerMPFake p) {
        var drops = p.level().getEntitiesOfClass(ItemEntity.class, new AABB(CAP).inflate(0.5),
                d -> d.isAlive() && d.getItem().is(Items.DIRT));
        if (drops.isEmpty() && age == cut) return;
        check(drops.size() == 1 && drops.getFirst().getItem().getCount() == 1
                && drops.getFirst().getAge() <= 1 && drops.getFirst().hasPickUpDelay(), "Missing fresh dirt drop");
        drop = drops.getFirst();
        drop.setPickUpDelay(100);
        Olympus.LOG.info("RECESS_DROP cutAt={} drop={} pickupDelay=100", cut, drop.getId());
    }

    private void checkFooting(EntityPlayerMPFake p, int expectedCuts) {
        var stats = p.getStats();
        check(p.onGround() && p.blockPosition().equals(START) && p.getY() == START.getY()
                && p.level().getBlockState(START.below()).is(Blocks.DIRT) && p.level().getBlockState(START).isAir()
                && stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT) == expectedCuts
                && stats.getValue(Stats.BLOCK_MINED, Blocks.STONE) == 0
                && stats.getValue(Stats.BLOCK_MINED, Blocks.COBBLESTONE) == 0
                && stats.getValue(Stats.ITEM_PICKED_UP, Items.DIRT) == 0
                && stats.getValue(Stats.ITEM_USED, Items.DIRT) == 0 && LedgeExit.material(p) == null
                && p.getHealth() == 2 && stats.getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage
                && p.getInventory().countItem(Items.ARROW) == 1, "Unexpected movement, damage, cut or dirt credit");
    }

    private void stage(EntityPlayerMPFake p) {
        var level = p.level();
        level.getChunkAt(START);
        // Cobble at foot height is not a natural stair to excavate. The stone rim is two
        // blocks up, one normal jump from the paid lift. Only the cap can supply dirt.
        for (var at : BlockPos.betweenClosed(START.offset(-4, -1, -4), START.offset(4, 1, 4))) {
            int y = at.getY() - START.getY();
            var block = y < 0 ? Blocks.DIRT : at.atY(START.getY()).equals(START) ? Blocks.AIR
                    : y == 0 ? Blocks.COBBLESTONE : Blocks.STONE;
            level.setBlock(at, block.defaultBlockState(), 2);
        }
        level.setBlock(CAP, Blocks.DIRT.defaultBlockState(), 2);
        SiteStage.put(p, START);
        check(p.getInventory().isEmpty(), "Expected fresh worker");
        SiteStage.give(p, "arrow", 1);
        p.setHealth(2);
        p.getFoodData().setFoodLevel(15);
        p.getFoodData().setSaturation(0);
        damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
    }

    private static boolean visible(EntityPlayerMPFake p) {
        var hit = Sight.ray(p, AIM, 4, ClipContext.Fluid.ANY);
        return Sight.hits(hit, CAP) && hit.getDirection() == Direction.DOWN && p.level().getBlockState(CAP).is(Blocks.DIRT);
    }

    private static void protectCap(EntityPlayerMPFake p) {
        var areas = new ArrayList<>(Protection.areas());
        int x = CAP.getX(), y = CAP.getY(), z = CAP.getZ();
        areas.add(new ProtectedArea(p.level().dimension().identifier().toString(), x, y, z, x, y, z));
        Protection.configure(areas);
        check(visible(p) && !Protection.permits(p, CAP), "Denied cap missing or unprotected");
    }

    /** Deny the cap before the planner sees the passage. The enclosed bank must refuse immediately. */
    private void deniedAscent(EntityPlayerMPFake p, Tasks tasks) {
        var saved = Protection.areas();
        try {
            protectCap(p);
            ascent = CaveAscent.rescue(p, tasks, 0);
            check(ascent != null, "Missing whole ascent attempt");
            var result = Solo.tick(ascent, p);
            check(result == Skill.Outcome.FAILED && visible(p) && !Protection.permits(p, CAP),
                    "Protected ascent " + result + " " + ascent.detail());
            checkFooting(p, 0);
        } finally {
            Protection.configure(saved);
            if (ascent != null) ascent.stop(p);
        }
        check(saved.equals(Protection.areas()) && Protection.permits(p, CAP), "Protection did not reset");
        Olympus.LOG.info("RECESS_PROTECTED age=1 detail={} capIntact=true restored=true", ascent.detail());
    }

    /** Revoke just the witnessed target before the first swing. No inventory or terrain reset. */
    private static void denied(EntityPlayerMPFake p, Tasks tasks) {
        var cut = Excavate.rescue(tasks.claims(), CAP, p.level().getBlockState(CAP), AIM, -1);
        var saved = Protection.areas();
        try {
            protectCap(p);
            var result = Solo.tick(cut, p);
            check(result == Skill.Outcome.FAILED && cut.detail().equals("unsafe or reserved cut") && visible(p)
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT) == 0
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.DIRT) == 0
                    && p.getStats().getValue(Stats.ITEM_USED, Items.DIRT) == 0 && LedgeExit.material(p) == null,
                    "Protected cut changed the recess or inventory " + cut.detail());
            Olympus.LOG.info("RECESS_DENIED result={} reason={} capIntact=true", result, cut.detail());
        } finally {
            Protection.configure(saved);
            cut.stop(p);
        }
    }
}
