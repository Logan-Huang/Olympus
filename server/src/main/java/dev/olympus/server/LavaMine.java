package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Ten obsidian without a lava pool on the surface, where there is about one to every two hundred chunks. Caves below
 * Y -54 are full of lava, and its surface is level with the floor of a tunnel dug at Y -54. Stair down there, tunnel on
 * until lava comes into view, cool it with a bucket of water, and climb the same stairs home. No cave or lava position
 * is ever looked up: the miner finds what its own tunnel opens.
 */
final class LavaMine implements Skill {
    /** Feet level of the tunnel. Lava here can neither run into it nor drip from its walls. */
    static final int LEVEL = -54;
    private static final int LIMIT = 20 * 60 * 30, ATTEMPTS = 24, POOL = 5, ENOUGH = 4, LEG = 96;

    private final Tasks tasks;
    private final Agent agent;
    private final MineTrail trail = new MineTrail();
    private final List<BlockPos> dry = new ArrayList<>();
    private final OwnSteps<BlockPos> steps = new OwnSteps<>();
    private Skill current;
    private BlockPos mouth, pouring, corner, again, unfit, roundabout, shore;
    private String activity = "getting ready to dig", result;
    private int ticks, jobs, legs, pours, returns, lost, wait, failures, attempts, turns, climbs, sites, slides, carried, deepest = Integer.MAX_VALUE, arrived, blindUntil, approaches, rises, crafts, footholds;
    private int limit = LIMIT;
    private boolean deep;
    private int stock;
    private boolean returning, leaving;

    LavaMine(Tasks tasks, Agent agent) {
        this.tasks = tasks;
        this.agent = agent;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (p.level().dimension() != Level.OVERWORLD) return fail("dig for lava in the Overworld");
        if (mouth == null) mouth = p.blockPosition().immutable();
        // Leaning over the next tread, the body still stands on this one.
        if (p.onGround() && !p.level().getBlockState(p.blockPosition().below()).getCollisionShape(p.level(), p.blockPosition().below()).isEmpty())
            steps.mark(p.blockPosition().immutable());
        if (++ticks > limit && !returning) giveUp(p, "no lava found in half an hour of digging");
        // A slow way down through wet ground is not a search for lava. Down there the miner gets its time for that.
        if (!deep && p.getBlockY() <= LEVEL + 1) {
            deep = true;
            limit = Math.max(limit, ticks + LIMIT * 2 / 3);
        }
        int found = p.getInventory().countItem(Items.OBSIDIAN);
        // Each find buys more time. Nobody goes home with nine of ten to start over from the grass.
        if (found > stock) limit = Math.max(limit, ticks + LIMIT * 2 / 3);
        stock = found;
        if (p.getBlockY() <= deepest - 8) {
            deepest = p.getBlockY();
            attempts = 0;
        }
        // Two caves that each look better from the other one can keep a miner busy for a day.
        if (roundabout == null || roundabout.distSqr(p.blockPosition()) > 64) {
            roundabout = p.blockPosition().immutable();
            arrived = ticks;
        } else if (ticks - arrived == 800 && !returning) {
            Olympus.LOG.info("event=lava_mine agent={} at={} step={} detail=getting nowhere, digging straight on", agent.alias(),
                    p.blockPosition().toShortString(), activity);
            blindUntil = ticks + 1600;
        }
        if (current == null) {
            if (wait > 0) {
                wait--;
                return Outcome.RUNNING;
            }
            if (!p.onGround() || p.isInLiquid()) return Outcome.RUNNING;
            if (++jobs > 2000) return fail("took too many steps underground");
            current = plan(p);
            if (current == null) return result == null ? Outcome.SUCCESS : Outcome.FAILED;
        }
        var outcome = current.tick(p);
        if (outcome == Outcome.RUNNING) return outcome;
        var done = current;
        current = null;
        done.stop(p);
        if (outcome == Outcome.SUCCESS) {
            failures = 0;
            if (done instanceof WalkBack) lost = 0;
            return Outcome.RUNNING;
        }
        failed(p, done);
        return Outcome.RUNNING;
    }

    private Skill plan(EntityPlayerMPFake p) {
        int have = p.getInventory().countItem(Items.OBSIDIAN);
        if (have >= PortalFrame.OBSIDIAN) returning = true;
        var heading = Civilization.heading(agent, turns);
        if (ShedRubble.needed(p)) {
            activity = "making room in the pack";
            return new ShedRubble(returning ? heading : heading.getOpposite());
        }
        // The last block out of a pit can leave most of the body over lava, and no way anywhere starts there.
        var foothold = footholds < 40 ? Foothold.needed(p) : null;
        if (foothold != null) {
            footholds++;
            activity = "stepping back onto firm ground";
            return foothold;
        }
        if (returning) return home(p);
        if (!FieldKit.diamondPick(p)) return giveUp(p, "need a diamond pickaxe to mine obsidian");
        if (have < PortalFrame.OBSIDIAN && p.getInventory().countItem(Items.WATER_BUCKET) == 0)
            return giveUp(p, "the water bucket is empty");
        var tool = plainPick(p, heading);
        if (tool != null) return tool;
        // The way home needs tools as well.
        if (!FieldKit.diamondPick(p, 150)) return giveUp(p, "the diamond pickaxe is nearly worn out");
        // A shore that paid is worth another pour, from the place it was poured from.
        if (again != null && p.blockPosition().distSqr(again) > 2) {
            activity = "going back to the same lava";
            int there = steps.back().indexOf(again);
            Skill back = there > 0 ? new WalkBack(tasks.claims(), steps.back(), there + 1) : new Walk(again, 0.4, true);
            again = ++returns > 6 ? null : again;
            return back;
        }
        // One block lower the tunnel runs at the height of the lava itself, where it can only pour in. Go back up to dig.
        if (p.getBlockY() < LEVEL && shore == null && again == null && rises < 16) {
            var back = steps.back();
            int up = 0;
            while (up < back.size() && back.get(up).getY() < LEVEL) up++;
            if (up > 0 && up < back.size() && up < 160) {
                rises++;
                Olympus.LOG.info("event=lava_mine_low agent={} at={} back={}", agent.alias(), p.blockPosition().toShortString(), up);
                activity = "going back up to tunnel height";
                return new WalkBack(tasks.claims(), back, up + 1);
            }
        }
        // Lava seen through a gap or across a cave. Dig up to it before looking for any other.
        if (shore != null) {
            int dx = shore.getX() - p.getBlockX(), dz = shore.getZ() - p.getBlockZ();
            if (Math.abs(dx) + Math.abs(dz) > 1 && p.getBlockY() == shore.getY() + 1) {
                activity = "digging up to the lava";
                var way = Math.abs(dx) >= Math.abs(dz) ? dx > 0 ? Direction.EAST : Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH;
                var from = p.blockPosition().immutable();
                int far = Math.max(Math.abs(dx), Math.abs(dz)), side = Math.min(Math.abs(dx), Math.abs(dz));
                trail.retry(from, way);
                // Straight up to it, or as far as the corner from which the other way is the shorter one.
                return new Prospect(tasks, way, false, trail, Prospect.Goal.LAVA).blind(true).seeking(q ->
                        q.blockPosition().distManhattan(from) >= (side == 0 ? far - 1 : Math.max(1, far - side)));
            }
            shore = null;
        }
        if (again != null || pool(p)) {
            again = null;
            pouring = p.blockPosition().immutable();
            carried = have;
            activity = "cooling lava for obsidian";
            return new NetherPortal(tasks, p, NetherPortal.Aim.OBSIDIAN);
        }
        // Caves, water or a lake right under the grass. Leave this hole and start another one further on.
        if (leaving) {
            if (p.blockPosition().distSqr(mouth) > 9 && steps.size() > 1 && lost < 2) {
                activity = "leaving a hole that leads nowhere";
                return new WalkBack(tasks.claims(), steps.back(), 48);
            }
            leaving = false;
            lost = attempts = failures = 0;
            trail.reset();
            unfit = p.blockPosition().immutable();
        }
        if (failures >= 4 && failures % 4 == 0) {
            activity = "trying another way down";
            var back = trail.backtrack(tasks, p);
            return back != null ? back : new Relocate(tasks.claims());
        }
        // Stairs cut into a beach fall in on the miner. Walk to firm ground first.
        if (!trail.active() && p.getBlockY() >= 48 && (unfit != null || !firm(p)) && ++sites <= 16) {
            activity = "looking for firm ground to dig in";
            var left = unfit;
            unfit = null;
            var place = TrekPlan.stop(new TrekPlan.Spot(mouth.getX(), mouth.getZ()), sites - 1, 24, 0);
            return Trek.toward(BlockPos.containing(place.x(), p.getY(), place.z()), 3).wild(tasks.claims())
                    .until(() -> firm(p) && (left == null || left.distSqr(p.blockPosition()) > 200));
        }
        // Down there, a widening square around the stairs: a straight tunnel finds as much, but ends a day's walk from home.
        if (p.getBlockY() <= LEVEL) {
            if (corner == null) corner = p.blockPosition().immutable();
            else if (Math.sqrt(corner.distSqr(p.blockPosition())) >= LEG * (1 + legs / 2)) {
                corner = p.blockPosition().immutable();
                legs++;
                turns++;
            }
            heading = Civilization.heading(agent, turns);
        }
        activity = p.getBlockY() > LEVEL ? "digging down to cave lava" : "tunnelling toward lava";
        return new Prospect(tasks, heading, failures >= 2, trail, Prospect.Goal.LAVA).seeking(this::pool).blind(ticks < blindUntil);
    }

    /** Cobbled stone and a little wood make a pickaxe for plain rock. The diamond one is for the obsidian. */
    private Skill plainPick(EntityPlayerMPFake p, Direction heading) {
        if (crafts >= 24 || FieldKit.diamondPick(p, FieldKit.PICK_RESERVE) || Prospect.stone(p) < 3) return null;
        var inv = p.getInventory();
        int planks = 0, logs = 0;
        for (int i = 0; i < 36; i++) {
            var stack = inv.getItem(i);
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) planks += stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.LOGS)) logs += stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.PICKAXES) && !stack.is(Items.DIAMOND_PICKAXE)
                    && stack.isCorrectToolForDrops(Blocks.STONE.defaultBlockState()) && FieldKit.usesLeft(stack) > 8) return null;
        }
        boolean bench = inv.countItem(Items.CRAFTING_TABLE) > 0;
        int need = (inv.countItem(Items.STICK) >= 2 ? 0 : 2) + (bench ? 0 : 4);
        if (planks + 4 * logs < need) return null;
        crafts++;
        activity = "making a stone pickaxe";
        if (planks < need) return tasks.craft("planks", 1);
        if (inv.countItem(Items.STICK) < 2) return tasks.craft("sticks", 1);
        // A plain craft refuses a tool below the best one carried.
        return Workshop.gift(tasks, p, heading, "stone_pickaxe", trail);
    }

    private static boolean loose(EntityPlayerMPFake p, BlockPos pos) {
        return p.level().getBlockState(pos).getBlock() instanceof FallingBlock;
    }

    private static boolean firm(EntityPlayerMPFake p) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var state = p.level().getBlockState(p.blockPosition().offset(dx, -1, dz));
            if (state.getBlock() instanceof FallingBlock || !state.getFluidState().isEmpty()) return false;
        }
        return true;
    }

    /** Back over the miner's own steps, or up new stairs if those are lost. */
    private Skill home(EntityPlayerMPFake p) {
        activity = "climbing home with " + p.getInventory().countItem(Items.OBSIDIAN) + " obsidian";
        if (p.blockPosition().distSqr(mouth) <= 9) return null;
        // The way in is known to be safe. New stairs may run into lava nobody can see.
        if (lost < 4 && steps.size() > 1) return new WalkBack(tasks.claims(), steps.back(), 48);
        if (!ClimbOut.needed(p, mouth)) return null;
        if (++climbs > 3) {
            result = "could not climb out of the mine";
            return null;
        }
        return new ClimbOut(tasks, mouth);
    }

    private void failed(EntityPlayerMPFake p, Skill done) {
        failures++;
        Olympus.LOG.info("event=lava_mine agent={} at={} step={} detail={}", agent.alias(), p.blockPosition().toShortString(),
                activity, done.detail());
        wait = Math.min(40, 5 * failures);
        if (done instanceof NetherPortal) {
            // The same shore is good for another pour as long as it pays.
            if (p.getInventory().countItem(Items.OBSIDIAN) > carried && ++pours < 4) again = pouring;
            else if (p.getBlockY() == LEVEL && approaches < 4 && ((NetherPortal) done).outOfReach(p.blockPosition()) instanceof BlockPos seen) {
                approaches++;
                shore = seen;
            } else {
                dry.add(pouring);
                pours = approaches = 0;
                turns++;
            }
            failures = 0;
            return;
        }
        if (activity.equals("making a stone pickaxe")) {
            crafts += 3;
            failures = 0;
            return;
        }
        // Other lava is nearer than the one it was digging up to, or the way is barred. Look at it from here.
        if (shore != null) {
            shore = null;
            failures = 0;
            return;
        }
        if ((done instanceof Walk || done instanceof WalkBack) && again != null) {
            dry.add(again);
            again = null;
            pours = 0;
            return;
        }
        if (returning || leaving) {
            lost++;
            return;
        }
        // Not one step down from here: a beach, a river bank or a cave under the grass. Try another place, not another side.
        if (done instanceof Prospect && !trail.active() && p.getBlockY() >= 48) unfit = p.blockPosition().immutable();
        // Gravel keeps coming down until the pocket over the tunnel is empty. That is shovel work, not a dead end.
        var heading = Civilization.heading(agent, turns);
        var ahead = p.blockPosition().relative(heading);
        if (done instanceof Prospect && slides < 40 && (loose(p, ahead) || loose(p, ahead.above()))) {
            slides++;
            failures = 0;
            wait = 10;
            trail.retry(p.blockPosition(), heading);
            return;
        }
        if (++attempts >= 10 && p.getBlockY() >= 40 && sites < 16) leaving = true;
        else if (attempts >= ATTEMPTS) giveUp(p, "gave up digging after " + ATTEMPTS + " failed steps: " + done.detail());
        else if (failures % 2 == 0) turns++;
    }

    /** Come home before saying so. Nobody is left at the bottom of a mine. */
    private Skill giveUp(EntityPlayerMPFake p, String reason) {
        result = reason;
        returning = true;
        failures = 0;
        return home(p);
    }

    /** Several lava sources in view, level with the ground underfoot. */
    private boolean pool(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        if (dry.stream().anyMatch(at -> at.distSqr(feet) < 36)) return false;
        int found = 0;
        for (int dx = -POOL; dx <= POOL; dx++) for (int dz = -POOL; dz <= POOL; dz++) {
            var pos = feet.offset(dx, -1, dz);
            var state = p.level().getBlockState(pos);
            if (!state.is(Blocks.LAVA) || !state.getFluidState().isSource()) continue;
            // Four in view, or one at the feet: the end of a tunnel shows little more than that.
            if (Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(pos).add(0, 0.85, 0), Sight.RANGE, ClipContext.Fluid.ANY), pos)
                    && (++found >= ENOUGH || Math.abs(dx) + Math.abs(dz) == 1)) return true;
        }
        return false;
    }

    private Outcome fail(String reason) {
        result = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() {
        return result != null && current == null ? result : activity + (current == null ? "" : " · " + current.detail());
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        // Pouring keeps its place. Everything else starts again from what the world shows, so half a step may be dropped.
        if (current instanceof NetherPortal) return current.yieldForRetreat(p);
        if (p.containerMenu != p.inventoryMenu) return false;
        if (current != null) current.stop(p);
        current = null;
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (current != null) current.stop(p);
        current = null;
        Survival.inputs(p).stopMovement();
    }
}
