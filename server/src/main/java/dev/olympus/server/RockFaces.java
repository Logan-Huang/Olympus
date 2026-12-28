package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * A load of stone for a building site, from any rock face in view and one step up or down. {@link Quarry} takes only a
 * block with bare air above and a floor of exactly its own height beside it, which leaves out nearly everything on
 * snowy or stepped ground. Every block here is seen by a ray first, mined from where the crosshair reaches it, and paid
 * when its drop is in the pack.
 */
final class RockFaces implements Skill {
    /** Columns looked at in one tick. Three heights and at most four rays for each make 72 rays. A whole look takes 74 ticks. */
    static final int COLUMNS = 6;
    /** One load: what is due and eight more for a furnace, but never fewer than half a stack for all the walking. */
    static int load(int due) { return Math.clamp(due + 8, 32, 64); }
    /** Blocks that would not come out before this place is given up, and ticks for each block of the load. */
    private static final int MISSES = 12, PER_BLOCK = 160;
    /** Walks to rock that somebody on the crew has seen lately, and the longest of them. */
    private static final int REPORTS = 2, FAR = 64;
    /** From here on a pit in the soil is no slower. */
    static final int CLOSE = 24;
    /** Enough for eight stacks of stone, less what is on the way. */
    private static final int COAL = 16;
    private static final int[] STEPS = {0, 1, -1};

    record Face(BlockPos pos, BlockState state, Vec3 point) {}

    private final Claims claims;
    private final int count;
    private final Block source;
    private final Item product;
    private final Set<BlockPos> missed = new HashSet<>();
    private QuarryScan scan;
    /** One for all walks of this errand. */
    private final Downhill slope = new Downhill();
    private BlockPos from;
    private Face face;
    private Skill child;
    private int ticks, start = -1, settle, reports, far = FAR;
    /** Where it set out. The load goes back there, to the bench and to the job it is for. */
    private BlockPos home;
    private boolean homeward, called;
    /** A better pickaxe out of the first stones, or null for the one they came with. */
    private PitPick pick;
    /** Steps towards it: boards, bench, sticks, the pickaxe, and one to pack a bench that was left. */
    private static final int ARMS = 5;
    private int arming;
    /** At the bench for it. */
    private boolean crafting;
    private boolean struck;
    private String detail = "looking for rock";
    /** Why it turned back. */
    private String cause = "";

    RockFaces(Claims claims, int count, boolean slate) {
        this.claims = claims;
        this.count = Math.clamp(count, 1, SupplyPlan.PACK);
        source = slate ? Blocks.DEEPSLATE : Blocks.STONE;
        product = slate ? Items.COBBLED_DEEPSLATE : Items.COBBLESTONE;
    }

    /** Only as far as a pit in the soil is no quicker. */
    RockFaces near() {
        far = CLOSE;
        return this;
    }

    /** The wooden pickaxe takes 28 ticks for a stone, and one of stone 17. */
    RockFaces armed(PitPick pick) {
        this.pick = pick;
        return this;
    }

    /** It has rock before it. The stones of a run lie on the ground until the end of it. */
    boolean struck() { return struck || child instanceof Seam seam && seam.cuts() > 0; }

    /** Home with what there is. */
    void recall() {
        called = true;
        if (child instanceof Seam seam) seam.enough();
    }

    boolean slate() { return source == Blocks.DEEPSLATE; }

    /** A part of this stone that the player sees from here, or null. The block is only read once a ray has hit it. */
    static Face face(EntityPlayerMPFake p, Claims claims, BlockPos pos, Block source) { return face(p, claims, pos, state -> state.is(source)); }

    private static Face face(EntityPlayerMPFake p, Claims claims, BlockPos pos, java.util.function.Predicate<BlockState> source) {
        if (claims.pits.owns(pos) || claims.inYard(pos) || claims.building(pos) || claims.building(pos.above()) || !Protection.permits(p, pos)
                || pos.equals(p.blockPosition().below()) || Craters.homeGround(p.level(), pos)) return null;
        var eye = p.getEyePosition();
        var center = Vec3.atCenterOf(pos);
        for (int i = 0; i < 4; i++) {
            var point = switch (i) {
                case 0 -> center;
                case 1 -> center.add(eye.x < center.x ? -0.47 : 0.47, 0.2, 0);
                case 2 -> center.add(0, 0.2, eye.z < center.z ? -0.47 : 0.47);
                default -> center.add(0, 0.47, 0);
            };
            if (!Sight.hits(Sight.ray(p, point), pos)) continue;
            var state = p.level().getBlockState(pos);
            return source.test(state) ? new Face(pos.immutable(), state, point) : null;
        }
        return null;
    }

    private Outcome finish(EntityPlayerMPFake p, String why) {
        stop(p);
        // Near a building site the load goes where the site wants it, and without one the pit begins from here.
        if (far == FAR && !homeward && !home.closerThan(p.blockPosition(), 12)) {
            homeward = true;
            cause = why + ", ";
            detail = "back from the rock, " + why;
            child = new Walk(home, 4).surfaceTrip(p.blockPosition());
            return Outcome.RUNNING;
        }
        int got = Math.max(0, p.getInventory().countItem(product) - start);
        detail = "rock " + got + "/" + count + " " + cause + why;
        return got > 0 ? Outcome.SUCCESS : Outcome.FAILED;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (start < 0) {
            start = p.getInventory().countItem(product);
            home = p.blockPosition().immutable();
        }
        if (homeward) {
            if (child != null && Farm.ready(p) && child.tick(p) == Outcome.RUNNING) return Outcome.RUNNING;
            return finish(p, "back");
        }
        if (++ticks > 200 + PER_BLOCK * count) return finish(p, "timeout");
        // At the own bench the hands are not free for anything else, and that is no reason to go.
        if (!Farm.ready(p) && !(crafting && p.containerMenu != p.inventoryMenu)) return finish(p, "unsafe or busy");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            boolean cut = child instanceof Seam;
            crafting = false;
            struck |= struck();
            child = null;
            if (cut) {
                if (result == Outcome.FAILED) missed.add(face.pos());
                face = null;
                scan = null;
                settle = 3;
            } else if (face == null) scan = null;
            else {
                // Look again from here. What was a face from over there may be round a corner now.
                var again = face(p, claims, face.pos(), source);
                if (again == null || !inReach(p, again)) missed.add(face.pos());
                face = again != null && inReach(p, again) ? again : null;
            }
            return Outcome.RUNNING;
        }
        if (settle-- > 0 || !p.onGround()) return Outcome.RUNNING;
        int got = p.getInventory().countItem(product) - start;
        if (pick != null && arming < ARMS) {
            child = pick.beside(p, !called && got < count);
            if (child != null) {
                arming++;
                crafting = true;
                detail = "making a stone pickaxe";
                return Outcome.RUNNING;
            }
        }
        if (got >= count) return finish(p, "done");
        if (called && got > 0) return finish(p, "the site waits for it");
        if (missed.size() >= MISSES) return finish(p, "no way to more of it");
        if (p.getInventory().getFreeSlot() < 0) return finish(p, "no room for more");
        if (face == null) {
            if (scan == null) {
                scan = new QuarryScan();
                from = p.blockPosition().immutable();
                // From here that would be a look at nothing but grass.
                if (got == 0 && reports == 0 && report(p, QuarryScan.RADIUS)) return Outcome.RUNNING;
            }
            for (int i = 0; i < COLUMNS && face == null; i++) {
                if (scan.exhausted()) {
                    return got == 0 && reports < REPORTS && report(p, 0) ? Outcome.RUNNING : finish(p, "no rock in sight");
                }
                var offset = scan.next();
                for (int dy : STEPS) {
                    var pos = from.offset(offset.x(), dy, offset.z());
                    if (!missed.contains(pos) && (face = face(p, claims, pos, source)) != null) break;
                }
            }
            if (face == null) return Outcome.RUNNING;
        }
        detail = "rock " + got + "/" + count + " at " + face.pos().toShortString();
        child = inReach(p, face) ? new Seam(claims, cut(face), first(p, count - got), Set.of(product, Items.COAL), this::cut)
                : new Walk(face.pos().atY(p.getBlockY()), 1.8).surfaceTrip(p.blockPosition());
        return Outcome.RUNNING;
    }

    /** On to rock that somebody has seen lately, further away than so many blocks. */
    private boolean report(EntityPlayerMPFake p, int least) {
        var seen = far == CLOSE ? claims.vision.rock(p, claims) : claims.vision.locate(p, source == Blocks.DEEPSLATE ? "deepslate" : "stone", claims);
        if (seen == null || claims.pits.owns(seen) || claims.inYard(seen) || !seen.closerThan(p.blockPosition(), far) || seen.closerThan(p.blockPosition(), least)) return false;
        reports++;
        detail = "walking to rock seen at " + seen.toShortString();
        child = new Walk(seen.atY(p.getBlockY()), 3).surfaceTrip(p.blockPosition()).overland(slope);
        return true;
    }

    /** Only the stones for the better pickaxe, as long as it can be made. */
    private int first(EntityPlayerMPFake p, int due) {
        int have = p.getInventory().countItem(Items.COBBLESTONE);
        return pick != null && arming < ARMS && have < PitPick.STONES && pick.soon(p) ? PitPick.STONES - have : due;
    }

    private Excavate cut(Face face) { return new Excavate(claims, face.pos(), face.state(), face.point()); }
    private Excavate cut(EntityPlayerMPFake p, BlockPos pos) {
        // The coal beside it is what this stone burns with.
        boolean coal = p.getInventory().countItem(Items.COAL) < COAL && FieldTools.level(p, "pickaxe") > 0;
        var seen = missed.contains(pos) ? null : face(p, claims, pos, state -> state.is(source) || coal && (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)));
        return seen != null && inReach(p, seen) ? cut(seen) : null;
    }

    private static boolean inReach(EntityPlayerMPFake p, Face face) { return p.getEyePosition().distanceTo(face.point()) <= 4.25; }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "quarry"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
    }
}
