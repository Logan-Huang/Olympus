package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * A load of stone out of a {@link StonePit} beside a building site: go down where there is stone already, or dig a stair on
 * the nearest level or rising ground outside of everything that somebody lives in, take the whole load in the room at its
 * foot and come up the same way. A block is only read after a ray from the eyes has met it.
 */
final class PitLoad implements Skill {
    private enum Stage { GO, LOOK, DIG, UP, LID, HOME }
    private enum Seen { OPEN, HIDDEN, BLOCK }
    /** @param before what the view ends at when this cell is hidden */
    private record Look(Seen seen, BlockState state, Vec3 point, BlockPos before) {}

    private static final double REACH = 4.25;
    /** Ground looked at around the feet, and how much of it in one tick. A whole look takes 15 ticks. */
    private static final int AROUND = 9, LOOKS = 24;
    /** Faces of the room tried with a ray in one tick, places to stand before somebody gives up, walks that may fail. */
    private static final int FACES = 16, STANCES = 6, MISSES = 6;
    /** Ticks to find a pit, to get to one place, in the pit without a new opening or stone, and with a fair load without another stone. While it gets deeper no clock runs. */
    private static final int WAY = 1600, ONE_WAY = 500, IDLE = 700, DRY = 300, WAIT = 200;
    /** Other places to look at before the ground here is no good. */
    private static final int PLACES = 4;
    /** Fewer cells to stand on than this in a whole look are no ground at all. */
    private static final int ICE = 10;
    private static final int COAL = 16;
    /** Tries for a better pickaxe, and blocks of walls that somebody has put up beside an open pit before it is closed for them. */
    private static final int ARMS = 2, WALL = 4;
    /** So close to the middle of a site somebody is back. */
    private static final int BACK = 20;
    /** Looks at a bench that stands in the way, one a second, before this is no place to dig. */
    private static final int BENCHES = 20;
    /** Granite and the like that one load may dig through to get at more stone. */
    private static final int VEINS = 24;

    private final Claims claims;
    /** One for all walks of this errand, or each of them could lead three blocks deeper into a hole. */
    private final Downhill slope = new Downhill();
    private final BlockPos site;
    private final int count;
    private final BooleanSupplier more;
    private final PitPick pick;
    private final Map<NavigationRoute.Cell, NavigationRoute.Surface> ground = new HashMap<>();
    /** What the crew has seen round the site. */
    private PitGround round;
    /** Whether the place on the way to was chosen by that, and not just some blocks off. */
    private boolean known;
    /** Whose ground the last pit would have been in. */
    private String owner;
    /** Where sand or gravel lies on top. */
    private final Set<NavigationRoute.Cell> sandy = new HashSet<>();
    /** Where water or lava shows. */
    private final java.util.Set<NavigationRoute.Cell> ponds = new HashSet<>();
    private final Set<BlockPos> stood = new HashSet<>(), avoid = new HashSet<>(), burrowed = new HashSet<>();
    private final List<BlockPos> taken = new ArrayList<>();
    /** Soil on the way that comes off now. It is part of the lid as soon as it is gone. */
    private final Set<BlockPos> turf = new HashSet<>();
    private Stage stage = Stage.GO;
    private StonePit pit;
    private BlockPos from, place, target;
    private Skill child;
    private boolean loose, entered, covering, stuck, below, arming, mending, poor, called, cleared;
    /** Ticks on the way to the pit, at the stair, at the stone, on the stair and at the lid. */
    private int way, shaft, stone, steps, shutting;
    /** The ticks at the stone once more: cutting, picking up, walking, at the bench and the light, waiting, and choosing the next block. */
    private final int[] room = new int[6];
    private int limit, start = -1, ticks, looked, places, misses, hidden, settle, going, idle, dry, had, dug, unlit, unarmed, benches;
    private BlockPos seen, gap;
    /** The choice of a place for the stair out of one look, a few of them in each tick. */
    private StonePit best;
    private double least;
    private int compared, firm, even, crowded, claimed, disturbed, unsafe, veins, blocked, under;
    private List<BlockPos> walls, fields;
    private String detail = "on the way to the stone pit", why = "", missed = "";

    /**
     * @param site middle of the site. No stair leads towards it
     * @param more whether the site will need stone after this load. The last one to leave closes the ground otherwise
     * @param pick a better pickaxe out of what a worker carries, or null when nobody digs any more
     */
    PitLoad(Claims claims, BlockPos site, int count, BooleanSupplier more, PitPick pick) {
        this.pick = pick;
        this.claims = claims;
        this.site = site.immutable();
        this.count = Math.clamp(count, 1, SupplyPlan.PACK);
        this.more = more;
    }

    /** Only closes the ground over a pit that nobody needs any more. */
    static PitLoad cover(EntityPlayerMPFake p, Claims claims, BlockPos site, StonePit pit) {
        pit.enter(p.getUUID(), now(p));
        var last = new PitLoad(claims, site, 1, () -> false, null);
        last.pit = pit;
        last.covering = true;
        last.stage = Stage.LID;
        pit.close("nobody needs it any more");
        return last;
    }

    /** Whether this only closes a pit that nobody needs any more. */
    boolean covering() { return covering; }

    /** What the ground is closed with. Stones are better than a hole. */
    static String lid(EntityPlayerMPFake p, StonePit pit) {
        return StonePit.lid(pit.lid().size(), p.getInventory().countItem(Items.DIRT), stock(p));
    }

    /** Whose ground this is when nobody may dig here, and null when somebody may. Coordinates only. */
    private static String owner(EntityPlayerMPFake p, Claims claims, BlockPos site, BlockPos pos) {
        return claims.inYard(pos) ? "yard" : claims.building(pos) ? "building" : claims.nearSettlement(pos, site) ? "settlement"
                : !Protection.permits(p, pos) ? "protected" : Craters.homeGround(p.level(), pos) ? "home" : null;
    }

    private boolean free(EntityPlayerMPFake p, BlockPos pos) { return owner(p, claims, site, pos) == null; }

    /** A hole that is still open around a site where nobody works any more, for whoever has time and the soil for it. */
    static Skill idle(Tasks tasks, EntityPlayerMPFake p) {
        if (p.level() != p.level().getServer().overworld() || !p.onGround() || !Farm.ready(p)) return null;
        var claims = tasks.claims();
        var pit = claims.pits.left(p.getUUID(), p.blockPosition(), site -> !claims.inYard(site) && !tasks.homes.running(site), now(p));
        if (pit == null || !Protection.permits(p, pit.mouth())) return null;
        // Whoever has nothing for the lid digs up some soil first, a block at a time and never close to the hole.
        return lid(p, pit) == null ? SchematicSupply.dig(tasks, p, pit.mouth(), pit.mouth(), null) : cover(p, claims, pit.mouth(), pit);
    }

    /** Up with what there is. The room stays open for the next one. */
    void recall() {
        called = true;
        if (child instanceof Seam seam) seam.enough();
    }

    private static int now(EntityPlayerMPFake p) { return p.level().getServer().getTickCount(); }

    private static int stock(EntityPlayerMPFake p) { return p.getInventory().countItem(Items.COBBLESTONE); }
    private int stones(EntityPlayerMPFake p) { return stock(p); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (start < 0) {
            start = stones(p);
            from = p.blockPosition().immutable();
            // The crews build in the overworld only. The pits are known by their place there.
            boolean here = p.level() == p.level().getServer().overworld();
            if (!here || !covering && FieldTools.level(p, "pickaxe") <= 0) {
                why = here ? "no pickaxe" : "not in the overworld";
                stage = Stage.HOME;
            }
        }
        ticks++;
        if (stage.ordinal() < Stage.DIG.ordinal()) way++;
        else if (stage == Stage.DIG && !pit.ready()) shaft++;
        else if (stage == Stage.DIG && p.getBlockY() <= pit.floor(pit.foot())) {
            stone++;
            room[child instanceof Seam seam ? seam.gathering() ? 1 : 0 : child instanceof Excavate ? 0 : child instanceof Walk || child instanceof StairWalk ? 2
                    : child != null ? 3 : settle > 0 ? 4 : 5]++;
        }
        else if (stage.ordinal() <= Stage.UP.ordinal()) steps++;
        else if (stage == Stage.LID) shutting++;
        if (pit != null) pit.enter(p.getUUID(), now(p));
        // Said all the way up. Whoever pushes against a colleague on the stair is busy with that for a while.
        if (stage == Stage.UP && pit != null && p.getBlockY() < pit.mouth().getY()) pit.rises(p.getUUID(), p.blockPosition(), now(p));
        if (pit != null && p.onGround() && p.getBlockY() < pit.mouth().getY()) skylight(p);
        if (stage == Stage.GO) going++;
        else if (stage == Stage.DIG) {
            int now = stones(p), deep = pit.openings();
            // A stair gets on with every block. In the room only stones count, and not granite or earth.
            idle = now > had || !pit.ready() && deep > dug ? 0 : idle + 1;
            dry = now > had || child instanceof Seam || !pit.ready() ? 0 : dry + 1;
            had = now;
            dug = deep;
        }
        if (child instanceof Seam seam) {
            opened(p);
            if (pit.blocks(p.getUUID(), p.blockPosition(), now(p))) seam.enough();
            // Nobody goes on digging where water or lava has come in.
            if (pit.closed() != null) {
                child.stop(p);
                child = null;
                taken.clear();
                return Outcome.RUNNING;
            }
        }
        if (child != null) {
            var result = child.tick(p);
            // Nobody knows how high the ground is over there. Above or below it is there.
            boolean there = stage == Stage.GO && place != null && p.onGround() && (StonePit.flat(p.blockPosition(), place) <= 3 || arrived(p));
            boolean late = stage == Stage.GO && place == null && going > WAY;
            if (result == Outcome.RUNNING && !there && !late) return result;
            child.stop(p);
            finished(p, there ? Outcome.SUCCESS : result);
            child = null;
            return Outcome.RUNNING;
        }
        if (settle > 0) {
            settle--;
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (gap != null && (stage == Stage.DIG || stage == Stage.UP)) {
            // The missing tread goes back in, out of the pack. Nobody cuts anything for it, and with an empty pack it stays as it is.
            var with = stones(p) > 0 ? "cobblestone" : p.getInventory().countItem(Items.DIRT) > 0 ? "dirt" : null;
            if (with != null && p.level().getBlockState(gap).isAir()) {
                child = new Place(claims, with, gap);
                mending = true;
            }
            gap = null;
            if (mending) return Outcome.RUNNING;
        }
        // Before anybody digs on or leaves, so that no dark room stays behind.
        if (stage == Stage.DIG && pit.ready() && p.getBlockY() == pit.floor(pit.foot()) && Farm.ready(p)) {
            if (unlit < STANCES) child = PitLight.next(p, claims, pit);
            if (child == null && unarmed < ARMS) {
                child = pick.next(p, pit);
                if (child == null) child = pick.tidy(p);
                arming = child != null;
            }
            if (child != null) return Outcome.RUNNING;
        }
        if (stage.ordinal() < Stage.UP.ordinal()) {
            if (!Farm.ready(p) || p.getHealth() <= 8) up("unsafe");
            else if (going > WAY || idle > IDLE) up("no time left");
            else if (stones(p) - start >= count) up("done");
            else if (poor(dry, stones(p) - start)) {
                // With others at work it may be their stones, and this one does not come back here for a while. Alone it is the pit.
                if (pit.users() > 1) pit.lost(p.getUUID(), now(p));
                else if (dry > 2 * DRY || pit.face().isEmpty()) pit.close("hardly any stone");
                up("no more stone close by");
            }
            else if (called && stones(p) > start) up("the site waits for it");
            else if (p.getInventory().getFreeSlot() < 0) up("no room for more");
            // That is not the pit's fault. With the next pickaxe the same worker goes on here.
            else if (FieldTools.level(p, "pickaxe") <= 0) up("the pickaxe is worn out");
            else if (misses >= MISSES) {
                // The next one may do better. This one does not try here again.
                if (pit != null) pit.lost(p.getUUID(), now(p));
                up(missed);
            }
            else if (pit != null && pit.closed() != null) {
                poor = true;
                up(pit.closed());
            }
        }
        return switch (stage) {
            case GO -> go(p);
            case LOOK -> look(p);
            case DIG -> pit.ready() ? room(p) : stair(p, -1);
            case UP -> leave(p);
            case LID -> cover(p);
            case HOME -> finish(p);
        };
    }

    /** Sand on the grass over the stair comes down when somebody digs under it. One look up from each step for each worker, four rays at most. */
    private void skylight(EntityPlayerMPFake p) {
        int step = pit.step(p.blockPosition());
        if (step == under || step <= StonePit.HEAD || !pit.onStair(p.blockPosition())) return;
        under = step;
        var turf = pit.turf(step);
        if (step > pit.foot() && pit.foot() > 0 || pit.lid().contains(turf) || see(p, turf).seen() != Seen.OPEN) return;
        pit.uncovered(turf);
        keep(p);
    }

    /** Nobody digs here again, and the next pit keeps its distance. */
    private void bad(String why) {
        pit.close(why);
        claims.pits.refuse(pit.mouth());
    }

    private void up(String why) {
        this.why = why;
        stage = Stage.UP;
    }

    /**
     * Whether a load ends although it is not complete. Granite and earth can go on for long, and with a load worth the way nobody looks behind it.
     * @param dry ticks in the room without another stone, and not at work on one
     */
    static boolean poor(int dry, int got) { return dry > DRY && got >= SupplyPlan.HANDFUL || dry > 2 * DRY; }

    /** Through the room, by the cells that the crew itself has opened. A search for a way led out over the stair and the grass, 23 blocks for two. */
    private void inside(EntityPlayerMPFake p, BlockPos to) {
        target = to;
        var lead = pit.way(p.blockPosition(), to::equals);
        if (lead.isEmpty()) settle = 5;
        else child = StairWalk.inside(pit, lead);
    }

    private void walk(BlockPos to, double radius) {
        target = to;
        child = new Walk(to, radius);
    }

    private void finished(EntityPlayerMPFake p, Outcome result) {
        if (child instanceof Walk || child instanceof StairWalk) {
            if (result != Outcome.FAILED) return;
            misses++;
            missed = "no way to " + target.toShortString() + ", " + child.detail();
            // It may have come in long after somebody has cut there.
            if (pit != null && stage != Stage.GO && wet(p, target)) bad("water or lava at " + target.toShortString());
            if (stage == Stage.GO && place != null) refuse();
            // One failure may be somebody in the way. After two this worker looks for ground of its own.
            if (stage == Stage.GO && pit != null && misses >= 2) {
                pit.lost(p.getUUID(), now(p));
                pit.leave(p.getUUID());
                pit = null;
                misses = 0;
            }
            // Somebody stands in the way. A moment later the stair is free.
            if (stage == Stage.DIG || stage == Stage.UP) settle = 20;
            // Gravel may have come down on a step that was open before, or somebody has dug one away.
            if (child instanceof StairWalk stair && stair.broken() != null) {
                if (stair.gap()) gap = stair.broken().below();
                else if (PitPick.bench(p.level().getBlockState(stair.broken())) && benched(p)) misses--;
                else if (pit.inRoom(stair.broken())) pit.filled(stair.broken());
                else pit.again(pit.step(stair.broken()));
            }
            else if (stage == Stage.DIG && !pit.ready() && pit.step(target) > 0) pit.again(pit.step(target));
            return;
        }
        if (stage == Stage.LID) {
            if (result == Outcome.SUCCESS) {
                pit.covered(target);
                keep(p);
                misses = 0;
            } else {
                misses++;
                settle = 10;
                missed = child.detail() + " at " + target.toShortString();
            }
            return;
        }
        if (mending) {
            mending = false;
            settle = 5;
            return;
        }
        if (arming) {
            arming = false;
            pit.unbenched(p.getUUID());
            if (result == Outcome.FAILED) {
                unarmed++;
                Olympus.LOG.info("event=stone_pit_bench agent={} at={} reason=\"{}\"", p.getScoreboardName(), p.blockPosition().toShortString(), child.detail());
            }
            settle = 1;
            return;
        }
        if (child instanceof Place || child instanceof Craft) {
            // The light. It is no reason to leave the stone.
            if (result == Outcome.FAILED) unlit++;
            settle = 1;
            return;
        }
        settle = loose ? 10 : 1;
        // Sand from above is looked at again when it has come down.
        if (!loose) opened(p);
        else if (result == Outcome.SUCCESS && p.level().getBlockState(target).isAir()) turfed(p, target);
        if (result == Outcome.FAILED && (child instanceof Seam seam ? seam.crowded() : child instanceof Excavate cut && cut.crowded())) {
            // Somebody works or stands in between. The clock for a load without a stone still runs.
            settle = 15;
        } else if (result == Outcome.FAILED) {
            misses++;
            missed = "could not cut " + target.toShortString() + ", " + child.detail();
            if (pit.ready()) avoid.add(target);
            else settle = 20;
        } else misses = 0;
        loose = false;
        taken.clear();
        stood.clear();
        burrowed.clear();
    }

    /** Notes what this worker has just cut, at most the sixteen blocks of one run, and looks for water and lava behind it. */
    private void opened(EntityPlayerMPFake p) {
        boolean first = !pit.dug();
        for (var pos : taken) if (!pit.isOpen(pos) && p.level().getBlockState(pos).isAir()) {
            pit.opened(pos);
            turfed(p, pos);
            if (flooded(p, pos)) bad("water or lava at " + pos.toShortString());
        }
        if (first && pit.dug()) keep(p);
    }

    /** Turf that this worker has cut belongs to the lid. */
    private void turfed(EntityPlayerMPFake p, BlockPos pos) {
        if (!turf.remove(pos)) return;
        pit.uncovered(pos);
        keep(p);
    }

    /** For the save of the world, at most 32 pits. */
    private void keep(EntityPlayerMPFake p) { PitArchive.of(p.level()).holes(claims.pits.holes()); }

    private Outcome go(EntityPlayerMPFake p) {
        pit = claims.pits.near(p.getUUID(), p.blockPosition(), pos -> free(p, pos), now(p));
        if (pit != null) {
            place = null;
            // The place in it is taken from now on.
            pit.enter(p.getUUID(), now(p));
            if (pit.mouth().closerThan(p.blockPosition(), 2.5) || pit.isOpen(p.blockPosition())) {
                entered = true;
                // Somebody may have built there since the first step.
                if (claims.vision.made(pit.ground(StonePit.BESIDE), kind -> StonePits.house(kind) && !kind.equals("cobblestone")).size() >= WALL)
                    bad("somebody has built beside " + pit.mouth().toShortString());
                stage = Stage.DIG;
                return Outcome.RUNNING;
            }
            target = pit.mouth();
            child = new Walk(target, 1).surfaceTrip(p.blockPosition());
            return Outcome.RUNNING;
        }
        if (place == null && places <= PLACES) {
            if (round == null) round = new PitGround(site, p.blockPosition());
            if (!round.look(claims::sighted)) {
                detail = "thinking where to dig";
                return Outcome.RUNNING;
            }
            var way = round.best(one -> !claims.pits.isRefused(one.mouth()) && suits(p, new StonePit(one.mouth(), one.ahead())));
            if (way == null && !round.over()) return Outcome.RUNNING;
            known = way != null;
            if (known) {
                detail = "on the way to the stone pit";
                place = way.mouth();
                limit = going + ONE_WAY;
                if (seen == null) seen = p.blockPosition().immutable();
            }
        }
        if (seen == null && !free(p, p.blockPosition())) seen = p.blockPosition().immutable();
        if (seen == null) {
            // Whoever stands on ice need not walk far to know that there is no ground here.
            detail = "looking for ground to dig in";
            stage = Stage.LOOK;
            seen = p.blockPosition().immutable();
            return Outcome.RUNNING;
        }
        if (place == null) {
            detail = "on the way to the stone pit";
            place = claims.pits.place(p.blockPosition(), pos -> free(p, pos));
            limit = going + ONE_WAY;
        }
        if (place == null || places > PLACES) {
            why = "no ground for a pit";
            stage = Stage.HOME;
            return Outcome.RUNNING;
        }
        if (StonePit.flat(p.blockPosition(), place) <= 3 || arrived(p)) {
            stage = Stage.LOOK;
            seen = p.blockPosition().immutable();
            looked = 0;
            ground.clear();
            sandy.clear();
            ponds.clear();
            detail = "looking for ground to dig in";
        } else {
            target = place.atY(p.getBlockY());
            child = new Walk(target, 3).surfaceTrip(p.blockPosition()).overland(slope);
        }
        return Outcome.RUNNING;
    }

    /** On the way to the place as well: the first free ground is as good, somebody else has a pit open, or this is no way. */
    private boolean arrived(EntityPlayerMPFake p) {
        if (going > limit || going % 10 == 0 && claims.pits.near(p.getUUID(), p.blockPosition(), pos -> free(p, pos), now(p)) != null) return true;
        return !known && StonePit.flat(seen, p.blockPosition()) > AROUND && free(p, p.blockPosition());
    }

    /** Nobody else digs there, and the ground belongs to nobody. */
    private boolean suits(EntityPlayerMPFake p, StonePit fresh) {
        return claims.pits.apart(fresh) && StonePit.outline(fresh.mouth(), fresh.ahead()).stream().allMatch(pos -> free(p, pos));
    }

    private void refuse() {
        if (place != null) claims.pits.refuse(place);
        place = null;
        places++;
        misses = 0;
        stage = Stage.GO;
    }

    /** Level ground for the stair, seen from here: some blocks of soil or rock ahead, no bank to fall out of and no water. */
    private Outcome look(EntityPlayerMPFake p) {
        // Somebody else was faster.
        if (claims.pits.near(p.getUUID(), p.blockPosition(), pos -> free(p, pos), now(p)) != null) {
            stage = Stage.GO;
            return Outcome.RUNNING;
        }
        int wide = 2 * AROUND + 1;
        var terrain = new NavigationTerrain(p);
        for (int i = 0; i < LOOKS && looked < wide * wide; i++, looked++) {
            var cell = new NavigationRoute.Cell(seen.getX() + looked % wide - AROUND, seen.getZ() + looked / wide - AROUND);
            var top = terrain.at(cell);
            ground.put(cell, top);
            if (!top.usable()) {
                var hit = Sight.ray(p, new Vec3(cell.x() + 0.5, seen.getY() - 0.6, cell.z() + 0.5), Sight.RANGE, ClipContext.Fluid.ANY);
                if (hit != null && hit.getType() == HitResult.Type.BLOCK && !p.level().getFluidState(hit.getBlockPos()).isEmpty())
                    ponds.add(new NavigationRoute.Cell(hit.getBlockPos().getX(), hit.getBlockPos().getZ()));
            }
            if (top.usable() && Excavate.loose(p.level().getBlockState(new BlockPos(cell.x(), (int) Math.floor(top.y()) - 1, cell.z())))) sandy.add(cell);
        }
        if (looked < wide * wide) {
            compared = firm = even = crowded = claimed = disturbed = unsafe = 0;
            least = Double.MAX_VALUE;
            best = null;
            walls = fields = null;
            return Outcome.RUNNING;
        }
        // At most 13 times 13 places and four ways to look, once in a look, and seven of the places in a tick.
        for (int i = 0; i < 7 && compared < 169; i++) {
            int dx = compared / 13 - 6, dz = compared++ % 13 - 6;
            var surface = ground.get(new NavigationRoute.Cell(seen.getX() + dx, seen.getZ() + dz));
            // Under a little snow the ground is as good.
            if (!surface.usable() || surface.y() - Math.floor(surface.y()) > 0.3) continue;
            var mouth = new BlockPos(seen.getX() + dx, (int) Math.floor(surface.y()), seen.getZ() + dz);
            if (!diggable(p, mouth)) continue;
            firm++;
            for (var ahead : Direction.Plane.HORIZONTAL) {
                double cost = Math.hypot(dx, dz) + (StonePit.flat(site, mouth.relative(ahead, 8)) < StonePit.flat(site, mouth) ? 6 : 0)
                        - 2 * rise(mouth, ahead);
                var fresh = new StonePit(mouth, ahead);
                if (cost >= least || !level(p, fresh)) continue;
                even++;
                if (!claims.pits.apart(fresh)) {
                    crowded++;
                    continue;
                }
                var whose = StonePit.outline(mouth, ahead).stream().map(pos -> owner(p, claims, site, pos)).filter(java.util.Objects::nonNull).findFirst();
                if (whose.isPresent()) {
                    claimed++;
                    owner = whose.get();
                    continue;
                }
                if (walls == null) {
                    var around = new net.minecraft.world.phys.AABB(seen).inflate(StonePit.DEEPEST + StonePit.LENGTH + StonePit.BESIDE + 6);
                    walls = claims.vision.made(around, StonePits::house);
                    fields = claims.vision.made(around, StonePits::field);
                }
                if (walls.stream().anyMatch(pos -> fresh.disturbs(pos, true)) || fields.stream().anyMatch(pos -> fresh.disturbs(pos, false))) {
                    disturbed++;
                    continue;
                }
                // Somebody at work there would have to go first.
                if (Place.occupied(p, mouth.relative(ahead)) || Place.occupied(p, mouth.relative(ahead, 2))) continue;
                if (slides(fresh) || floods(fresh) || !fresh.under(lowest(fresh))) {
                    unsafe++;
                    continue;
                }
                // Under the first branches of a tree nobody sees the step.
                if (see(p, mouth.above(2)).seen() == Seen.BLOCK || see(p, mouth.above(2).relative(ahead)).seen() == Seen.BLOCK) continue;
                least = cost;
                best = fresh;
            }
        }
        if (compared < 169) return Outcome.RUNNING;
        if (best != null && !claims.pits.apart(best)) {
            // Somebody has begun a pit there in the meantime.
            least = Double.MAX_VALUE;
            best = null;
            compared = 0;
            return Outcome.RUNNING;
        }
        if (best == null) {
            long usable = ground.values().stream().filter(NavigationRoute.Surface::usable).count();
            Olympus.LOG.info("event=stone_pit_refused agent={} at={} firm={} even={} pits={} claimed={} by={} made={} unsafe={} water={} seen={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), firm, even, crowded, claimed, claimed > 0 ? owner : "nobody", disturbed, unsafe, ponds.size(), usable);
            // Ice all around. The next look will hardly be better, and after that one it is enough.
            if (usable < ICE) places += PLACES - 1;
            refuse();
            return Outcome.RUNNING;
        }
        claims.pits.add(best, site);
        best.enter(p.getUUID(), now(p));
        stage = Stage.GO;
        Olympus.LOG.info("event=stone_pit agent={} mouth={} ahead={}", p.getScoreboardName(), best.mouth().toShortString(), best.ahead());
        return Outcome.RUNNING;
    }

    private static boolean diggable(EntityPlayerMPFake p, BlockPos feet) {
        var floor = p.level().getBlockState(feet.below());
        return Excavate.soil(floor) || Excavate.loose(floor) || Excavate.stairRock(floor);
    }

    /** How far the ground climbs that way, up to four blocks. Into a hill the rock comes sooner. */
    private int rise(BlockPos mouth, Direction ahead) {
        int most = 0;
        for (int step = 4; step <= 8; step++) {
            var pos = mouth.relative(ahead, step);
            var surface = ground.get(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            if (surface != null && surface.usable()) most = Math.max(most, (int) surface.y() - mouth.getY());
        }
        return Math.min(most, 4);
    }

    /** Sand over the room comes down through all that is dug under it, and nobody down there sees the hole in the grass. Over the stair it is closed again. */
    private boolean slides(StonePit pit) { return covers(pit, sandy, StonePit.ROOF + 1, 0); }

    /** Water beside the stair or over the room finds its way in. */
    private boolean floods(StonePit pit) { return covers(pit, ponds, -1, 1); }

    private static boolean covers(StonePit pit, java.util.Set<NavigationRoute.Cell> bad, int from, int beside) {
        if (bad.isEmpty()) return false;
        for (int step = from; step <= 2 * AROUND; step++) for (int lane = StonePit.LEFT - beside; lane <= StonePit.RIGHT + beside; lane++) {
            var pos = pit.tread(step, lane);
            if (bad.contains(new NavigationRoute.Cell(pos.getX(), pos.getZ()))) return true;
        }
        return false;
    }

    /** The lowest ground over the room as far as it shows. */
    private int lowest(StonePit pit) {
        int low = pit.mouth().getY();
        for (int step = StonePit.ROOF; step <= 2 * AROUND; step++) for (int lane = StonePit.LEFT; lane <= StonePit.RIGHT; lane++) {
            var pos = pit.tread(step, lane);
            var surface = ground.get(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            if (surface != null && surface.usable()) low = Math.min(low, (int) Math.floor(surface.y()));
        }
        return low;
    }

    /** The first steps are plain ground that somebody has seen, nothing goes down on the way and no water is beside it. */
    private boolean level(EntityPlayerMPFake p, StonePit pit) {
        int y = pit.mouth().getY();
        for (int step = -1; step <= AROUND; step++) for (int lane = -1; lane <= 2; lane++) {
            var pos = pit.tread(step, lane);
            var surface = ground.get(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            boolean near = step <= StonePit.HEAD + 2, stair = step > 0 && step <= StonePit.HEAD && lane == 0;
            if (surface == null && !near) continue;
            if (surface == null || surface == NavigationRoute.Surface.DANGER) return false;
            if (!surface.usable()) {
                if (stair) return false;
            } else if (step > 0 && lane >= 0 && lane <= 1 && surface.y() < y - 1 || stair && !diggable(p, pos.atY((int) Math.floor(surface.y() + 0.1)))) return false;
        }
        return true;
    }

    /** What a look at this cell shows from here. A few points of it, because the middle may hide behind an edge. */
    private static Look see(EntityPlayerMPFake p, BlockPos pos) {
        var eye = p.getEyePosition();
        var center = Vec3.atCenterOf(pos);
        BlockPos before = null;
        for (int i = 0; i < 4; i++) {
            var point = switch (i) {
                case 0 -> center;
                case 1 -> center.add(0, 0.47, 0);
                case 2 -> center.add(eye.x < center.x ? -0.47 : 0.47, 0.2, 0);
                default -> center.add(0, 0.2, eye.z < center.z ? -0.47 : 0.47);
            };
            var hit = Sight.ray(p, point);
            if (hit == null) continue;
            if (Sight.hits(hit, pos)) return new Look(Seen.BLOCK, p.level().getBlockState(pos), point, null);
            if (hit.getType() == HitResult.Type.MISS) return new Look(Seen.OPEN, null, null, null);
            if (i == 0) before = hit.getBlockPos().immutable();
        }
        return new Look(Seen.HIDDEN, null, null, before);
    }

    /** Whether there is water or lava between here and this cell, or in it. */
    private static boolean soaked(EntityPlayerMPFake p, BlockPos pos) {
        var hit = Sight.ray(p, Vec3.atCenterOf(pos), Sight.RANGE, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.BLOCK && !p.level().getFluidState(hit.getBlockPos()).isEmpty();
    }

    /** Whether water or lava shows here or right under it. */
    private static boolean wet(EntityPlayerMPFake p, BlockPos pos) {
        for (var at : List.of(pos, pos.below()))
            if (Sight.hits(Sight.ray(p, Vec3.atCenterOf(at), Sight.RANGE, ClipContext.Fluid.ANY), at) && !p.level().getFluidState(at).isEmpty()) return true;
        return false;
    }

    /** A fresh opening that water or lava shows in. Six short rays. */
    private static boolean flooded(EntityPlayerMPFake p, BlockPos opening) {
        for (var way : Direction.values()) {
            var beside = opening.relative(way);
            var hit = Sight.ray(p, Vec3.atCenterOf(opening).add(way.getUnitVec3().scale(0.55)), Sight.RANGE, ClipContext.Fluid.ANY);
            if (Sight.hits(hit, beside) && !p.level().getFluidState(beside).isEmpty()) return true;
        }
        return false;
    }

    /** @param side where the worker stands to it: the step before on the way down, and the one behind it for whoever has to get out */
    private Outcome stair(EntityPlayerMPFake p, int side) {
        int step = pit.front();
        if (step > StonePit.DEEPEST) {
            bad("no rock under " + pit.mouth().toShortString());
            return Outcome.RUNNING;
        }
        detail = side < 0 ? "digging down to the rock, step " + step : "clearing the stair, step " + step;
        for (var pos : pit.cells(step)) {
            var look = see(p, pos);
            if (look.seen() == Seen.OPEN) {
                // A look goes right through a pond.
                if (soaked(p, pos)) {
                    bad("water or lava at " + pos.toShortString());
                    return Outcome.RUNNING;
                }
                pit.opened(pos);
                turfed(p, pos);
                continue;
            }
            // Nobody cuts the first step while standing on it or on its edge.
            boolean edge = step == 1 && side < 0 && !centered(p, pit.mouth(), 0.3);
            // Somebody else does. They go on sooner or later, and that is nobody's fault.
            if (!edge && step <= 2 && side < 0 && Place.occupied(p, pos.above()) && ++blocked <= 40) {
                settle = 10;
                return Outcome.RUNNING;
            }
            if (look.seen() == Seen.BLOCK && !edge && p.getEyePosition().distanceTo(look.point()) <= REACH) {
                hidden = 0;
                if (PitPick.bench(look.state()) && benched(p)) return Outcome.RUNNING;
                if (!p.level().getFluidState(pos).isEmpty() || !Excavate.allowed(p, pos, look.state())) {
                    bad(look.state().getBlock().getName().getString() + " in the way at " + pos.toShortString());
                    return Outcome.RUNNING;
                }
                if (Excavate.stairRock(look.state()) && pos.equals(pit.tread(step, 0).above(StonePit.HEAD - 1))) {
                    pit.foot(step);
                    keep(p);
                }
                if (Excavate.over(p.getBoundingBox(), pos)) {
                    // Half over the next step already, as after a push. Nobody cuts away what is under their own feet.
                    walk(pit.tread(step + side, 0), 0.15);
                    return Outcome.RUNNING;
                }
                if (!Excavate.brush(look.state())) turf.add(pos);
                target = pos;
                taken.add(pos);
                loose = Excavate.loose(look.state());
                child = new Excavate(claims, pos, look.state(), look.point());
                return Outcome.RUNNING;
            }
            // Too far away or round an edge. It shows from the tread before it.
            var stance = pit.tread(step + side, 0);
            // Somebody else has dug the first steps. No ordinary walk leads down there.
            if (side < 0 && p.getBlockY() > stance.getY() + 1) step(p, step - 1);
            else if (!centered(p, stance, 0.3)) walk(stance, 0.3);
            // Snow or leaves on the next step are too thin to be seen as a block of their own.
            else if (look.before() != null && pit.isOpen(look.before()) && ++hidden <= 60) thin(p, look.before());
            else if (++hidden > 60) bad("nothing to be seen of " + pos.toShortString());
            return Outcome.RUNNING;
        }
        return Outcome.RUNNING;
    }

    /** A bench of the crew. Whoever set it up takes it away in a moment, and one that was left behind goes into the pack. */
    private boolean benched(EntityPlayerMPFake p) {
        if (benches++ >= BENCHES) return false;
        child = pick == null ? null : pick.tidy(p);
        arming = child != null;
        settle = 20;
        return true;
    }

    private void thin(EntityPlayerMPFake p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        if (state.isAir()) return;
        if (Excavate.loose(state) || Excavate.soil(state)) {
            // It has come down from above, or somebody else has put it there. It is dug again.
            pit.filled(pos);
            hidden = 0;
            return;
        }
        if (PitPick.bench(state) && benched(p)) return;
        if (state.is(Blocks.SNOW)) child = new SchematicBreak(claims, pos).snowOnly();
        else if (Excavate.brush(state)) child = new Excavate(claims, pos, state, Vec3.atBottomCenterOf(pos).add(0, 0.03, 0));
        else {
            bad(state.getBlock().getName().getString() + " in the way at " + pos.toShortString());
            return;
        }
        target = pos;
    }

    private static boolean centered(EntityPlayerMPFake p, BlockPos stance, double close) {
        return p.position().distanceTo(Vec3.atBottomCenterOf(stance)) <= close + 0.02;
    }

    private Outcome room(EntityPlayerMPFake p) {
        if (p.getBlockY() > pit.floor(pit.foot())) {
            detail = "going down to the stone";
            if (!pit.pass(p.getUUID(), now(p))) aside(p);
            else step(p, pit.foot());
            return Outcome.RUNNING;
        }
        pit.passed(p.getUUID());
        if (pit.blocks(p.getUUID(), p.blockPosition(), now(p))) {
            detail = "making way in the stone pit";
            var beside = pit.stances(p.blockPosition(), at -> Place.occupied(p, at)).stream().filter(at -> pit.lane(at) != 0)
                    .min(Comparator.comparingDouble(at -> at.distSqr(p.blockPosition()))).orElse(null);
            if (beside == null) step(p, 0);
            else inside(p, beside);
            return Outcome.RUNNING;
        }
        int missing = count - (stones(p) - start);
        detail = "stone pit " + (count - missing) + "/" + count;
        var face = pit.face();
        var eye = p.getEyePosition();
        // The first stones make a better pickaxe, and the niche they leave beside the lane takes the bench for it.
        boolean arm = pick != null && unarmed < ARMS && pick.soon(p) && !pit.benched(p.getUUID(), now(p));
        int run = arm ? Math.clamp(PitPick.STONES - stones(p), 1, missing) : missing;
        face.sort(Comparator.<BlockPos>comparingInt(pos -> arm && pit.niches().isEmpty() && Math.abs(pit.lane(pos)) == 1 && pos.getY() == p.getBlockY() + 1 ? 0 : 1)
                .thenComparingDouble(pos -> eye.distanceToSqr(Vec3.atCenterOf(pos))));
        int tried = 0;
        for (var pos : face) {
            if (tried++ >= FACES || eye.distanceTo(Vec3.atCenterOf(pos)) > REACH + 0.5) break;
            var cut = cut(p, pos);
            if (pit.closed() != null) return Outcome.RUNNING;
            if (cut == null) continue;
            target = pos;
            child = new Seam(claims, cut, run, Set.of(Items.COBBLESTONE, Items.COAL), this::cut);
            return Outcome.RUNNING;
        }
        // Whoever stands next to the most of it first. Two never dig from the same block.
        var here = p.blockPosition();
        face.removeAll(avoid);
        var stances = face.isEmpty() || stood.size() >= STANCES ? List.<BlockPos>of() : pit.stances(here, at -> Place.occupied(p, at));
        var far = new HashMap<BlockPos, Double>();
        for (var at : stances) far.put(at, 2 * Math.sqrt(face.stream().mapToDouble(at::distSqr).min().orElse(0)) + StonePit.flat(at, here));
        var stance = stances.stream().filter(at -> !stood.contains(at) && !at.equals(here)).min(Comparator.comparingDouble(far::get)).orElse(null);
        if (stance == null) {
            if (stood.size() < STANCES && past(p)) return Outcome.RUNNING;
            if (veins < VEINS && vein(p)) return Outcome.RUNNING;
            // With others at work the faces are theirs. They open new ones.
            boolean none = pit.face().isEmpty() && (pit.veins().isEmpty() || veins >= VEINS);
            if (!none && pit.users() > 1 && idle < WAIT) {
                stood.clear();
                settle = 10;
                return Outcome.RUNNING;
            }
            // Nobody else walks here for nothing.
            if (none && stones(p) == start) bad("no stone behind " + pit.tread(pit.foot(), 0).toShortString());
            else if (none || pit.users() <= 1) pit.close("dug out");
            else pit.lost(p.getUUID(), now(p));
            up("no more stone to get at");
            return Outcome.RUNNING;
        }
        stood.add(stance);
        inside(p, stance);
        return Outcome.RUNNING;
    }

    /** A colleague stands in the lane, and behind them there is room. Two squeeze past each other there, as on the stair. */
    private boolean past(EntityPlayerMPFake p) {
        if (!pit.onStair(p.blockPosition())) return false;
        boolean met = false;
        for (int step = Math.max(pit.foot(), pit.step(p.blockPosition())) + 1; step <= pit.foot() + StonePit.LENGTH; step++) {
            var at = pit.tread(step, 0);
            if (!pit.onStair(at)) return false;
            if (Place.occupied(p, at)) met = true;
            else if (met && stood.add(at)) {
                target = at;
                child = new StairWalk(pit, step);
                return true;
            }
        }
        return false;
    }

    /** Granite, earth and the like shut in many a room at its first step. One goes through, along the lane that leads on from the stair. */
    private boolean vein(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        var way = pit.veins().stream().filter(pos -> !avoid.contains(pos))
                .sorted(Comparator.<BlockPos>comparingInt(pos -> Math.abs(pit.lane(pos)) * 2 - pos.getY() + pit.step(pos)).thenComparingDouble(pos -> pos.distSqr(here))).toList();
        for (var pos : way) {
            var look = see(p, pos);
            if (look.seen() != Seen.BLOCK || p.getEyePosition().distanceTo(look.point()) > REACH || !free(p, pos)
                    || pos.getX() == here.getX() && pos.getZ() == here.getZ() || !Excavate.allowed(p, pos, look.state()) || Excavate.loose(look.state())) continue;
            veins++;
            target = pos;
            taken.add(pos);
            pit.take(pos);
            child = new Excavate(claims, pos, look.state(), look.point());
            detail = "digging through " + look.state().getBlock().getName().getString();
            return true;
        }
        if (way.isEmpty()) return false;
        var next = pit.stances(here, at -> Place.occupied(p, at)).stream().filter(at -> !at.equals(here) && !burrowed.contains(at))
                .min(Comparator.comparingDouble(at -> at.distSqr(way.getFirst()))).orElse(null);
        if (next == null || !next.closerThan(way.getFirst(), 3.5)) return false;
        burrowed.add(next);
        inside(p, next);
        return true;
    }

    /** The cut of this cell if it is stone of the room that shows from here, or coal for the furnaces. */
    private Excavate cut(EntityPlayerMPFake p, BlockPos pos) {
        if (!pit.inRoom(pos) || pit.isOpen(pos) || avoid.contains(pos)) return null;
        // The highest row comes last. Its stones would lie up there on the ones below, where nobody gets at them.
        if (pos.getY() - pit.floor(pit.foot()) == 2 && !(pit.isOpen(pos.below()) && pit.isOpen(pos.below(2)))) return null;
        // What lies on the block over one's own head comes down on it.
        if (pos.getX() == p.getBlockX() && pos.getZ() == p.getBlockZ()) return null;
        var look = see(p, pos);
        if (look.seen() == Seen.OPEN && pit.taking(pos)) {
            // Somebody else has just had it.
            pit.opened(pos);
            return null;
        }
        if (look.seen() == Seen.OPEN) {
            // A cave. It stays shut as far as possible: nobody digs on beside it.
            for (var near : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) if (!pit.taking(near)) pit.shut(near);
            return null;
        }
        if (look.seen() == Seen.HIDDEN) return null;
        var state = look.state();
        if (StonePits.house(FieldOfView.id(state))) {
            // The wall of a cellar. Nobody digs on beside it.
            bad(state.getBlock().getName().getString() + " of a building at " + pos.toShortString());
            return null;
        }
        boolean coal = (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)) && p.getInventory().countItem(Items.COAL) < COAL;
        if (!state.is(Blocks.STONE) && !coal) {
            if (Excavate.allowed(p, pos, state) && !Excavate.loose(state) && state.getFluidState().isEmpty()) pit.vein(pos);
            else pit.shut(pos);
            return null;
        }
        if (p.getEyePosition().distanceTo(look.point()) > REACH || !free(p, pos)) return null;
        taken.add(pos.immutable());
        pit.take(pos);
        return new Excavate(claims, pos.immutable(), state, look.point());
    }

    /** Up the stair, first to its foot and then to the grass. */
    private Outcome leave(EntityPlayerMPFake p) {
        if (pit != null && p.getBlockY() < pit.mouth().getY() && misses >= 4 * MISSES) {
            // The place stays taken for a while, so that nobody shuts the ground over a head.
            Olympus.LOG.info("event=stone_pit_stuck agent={} mouth={} at={} reason=\"{}\"", p.getScoreboardName(), pit.mouth().toShortString(),
                    p.blockPosition().toShortString(), missed);
            detail = "does not get out of the stone pit, " + missed;
            stuck = true;
            return Outcome.FAILED;
        }
        if (pit == null || p.getBlockY() >= pit.mouth().getY()) {
            stage = Stage.HOME;
            if (pit != null) {
                if (entered && pit.spent(stones(p) <= start)) bad("two came home with nothing");
                boolean last = entered && pit.users() <= 1;
                if (last && !more.getAsBoolean()) pit.close("nobody needs it any more");
                if (last && pit.closed() != null) stage = Stage.LID;
                pit.leave(p.getUUID());
                misses = 0;
                Olympus.LOG.info("event=stone_pit_load agent={} mouth={} stones={}/{} ticks={} way={} shaft={} stone={} cut={} gather={} walk={} bench={} wait={} look={} other={} stair={} room={} pick={} reason=\"{}\"", p.getScoreboardName(),
                        pit.mouth().toShortString(), stones(p) - start, count, ticks, way, shaft, stone, room[0], room[1], room[2], room[3], room[4], room[5], veins, steps, pit.stances().size(), FieldTools.level(p, "pickaxe"), why);
            }
            return Outcome.RUNNING;
        }
        // Something lies on the stair. Whoever is behind it digs it away from below.
        if (!pit.ready() && pit.onStair(p.blockPosition()) && pit.step(p.blockPosition()) > pit.front()) {
            if (pit.step(p.blockPosition()) == pit.front() + 1) {
                misses++;
                settle = 5;
                return stair(p, 1);
            }
            target = pit.tread(pit.front() + 1, 0);
            child = new StairWalk(pit, pit.front() + 1);
            return Outcome.RUNNING;
        }
        detail = "coming up from the stone pit";
        if (pit.pass(p.getUUID(), now(p))) step(p, 0);
        else aside(p);
        return Outcome.RUNNING;
    }

    /**
     * Along the stair. An ordinary walk to the other end would look for a way there on the grass above.
     * @param goal the step to get to: the foot, or 0 for the grass
     */
    private void step(EntityPlayerMPFake p, int goal) {
        if (pit.onStair(p.blockPosition())) {
            target = pit.tread(goal, 0);
            child = new StairWalk(pit, goal);
            return;
        }
        var lead = pit.way(p.blockPosition());
        target = pit.tread(pit.joint(p.blockPosition()), 0);
        child = lead.isEmpty() ? new Walk(target, 0.4) : new StairWalk(pit, goal, lead);
    }

    /** Somebody else is on the stair. Its ends stay free for them. */
    private void aside(EntityPlayerMPFake p) {
        settle = 10;
        if (p.getBlockY() < pit.mouth().getY() || StonePit.flat(p.blockPosition(), pit.mouth()) > 1.5) return;
        target = pit.mouth().relative(pit.ahead().getOpposite(), 2);
        child = new Walk(target, 1);
    }

    /** The soil goes back over the first steps, so that nobody falls in and nothing comes out. */
    private Outcome cover(EntityPlayerMPFake p) {
        detail = "closing the stone pit";
        var open = pit.lid();
        var with = lid(p, pit);
        if (open.isEmpty() || with == null || misses >= MISSES) {
            stage = Stage.HOME;
            return Outcome.RUNNING;
        }
        if (pit.step(open.getFirst()) > StonePit.HEAD) {
            // Over the lower steps from the side.
            var bank = pit.bank(open.getFirst());
            if (StonePit.flat(p.blockPosition(), bank) > 1.5 || p.getBlockY() < pit.mouth().getY() - 1) {
                misses++;
                target = bank;
                child = new Walk(bank, 1).surfaceTrip(p.blockPosition()).overland(slope);
                return Outcome.RUNNING;
            }
            return lay(p, open.getFirst(), with);
        }
        // The fourth is out of reach from the grass. For that one goes down a step. The others close the hole from above.
        int stance = pit.step(open.getFirst()) > 3 ? 1 : 0;
        if (!centered(p, pit.tread(stance, 0), 0.42)) {
            misses++;
            if (pit.mouth().closerThan(p.blockPosition(), 8)) step(p, stance);
            else {
                target = pit.mouth();
                child = new Walk(target, 1).surfaceTrip(p.blockPosition());
            }
            return Outcome.RUNNING;
        }
        return lay(p, open.getFirst(), with);
    }

    private Outcome lay(EntityPlayerMPFake p, BlockPos hole, String with) {
        target = hole;
        // Somebody was called off down there, or has fallen in. The crew knows where its people are.
        below = p.level().players().stream().anyMatch(other -> other != p && other.isAlive() && other.getBlockY() < pit.mouth().getY() && pit.covers(other.blockPosition()));
        if (below) {
            misses++;
            settle = 40;
            missed = "somebody is still down there";
            return Outcome.RUNNING;
        }
        if (see(p, target).seen() == Seen.BLOCK) {
            // Somebody else has filled it.
            pit.covered(target);
            keep(p);
            return Outcome.RUNNING;
        }
        child = new Place(claims, with, target);
        return Outcome.RUNNING;
    }

    private Outcome finish(EntityPlayerMPFake p) {
        if (poor && !called && stones(p) <= start && places++ < PLACES && going <= WAY && FieldTools.level(p, "pickaxe") > 0 && Farm.ready(p)) {
            // Bad ground is no reason to go home. The next stair begins from here.
            pit = null;
            place = null;
            poor = entered = false;
            misses = idle = hidden = blocked = veins = 0;
            avoid.clear();
            turf.clear();
            stage = Stage.GO;
            return Outcome.RUNNING;
        }
        // The site is home as well, and whoever set out behind the house does not go back there first.
        if (!from.closerThan(p.blockPosition(), 12) && StonePit.flat(p.blockPosition(), site) > BACK && misses < 3 * MISSES) {
            detail = "back from the stone pit";
            misses += MISSES;
            boolean nearer = StonePit.flat(p.blockPosition(), site) < StonePit.flat(p.blockPosition(), from);
            child = new Walk(nearer ? site : from, nearer ? BACK - 4 : 4).surfaceTrip(p.blockPosition());
            return Outcome.RUNNING;
        }
        // The next one comes and goes right there.
        if (!cleared && pit != null && pit.walked() && StonePit.flat(p.blockPosition(), pit.mouth()) <= 2.5) {
            cleared = true;
            child = new Walk(pit.mouth().relative(pit.ahead().getOpposite(), 4), 1.5);
            return Outcome.RUNNING;
        }
        if (covering) {
            detail = "closed the stone pit, " + pit.lid().size() + " left open" + (pit.lid().isEmpty() ? "" : ", " + missed);
            if (!pit.lid().isEmpty() && !below) pit.lost(p.getUUID(), now(p));
            return pit.lid().isEmpty() ? Outcome.SUCCESS : Outcome.FAILED;
        }
        int got = Math.max(0, stones(p) - start);
        detail = "stone pit " + got + "/" + count + " " + why + ", " + ticks + " ticks, " + shutting + " to close it and " + (ticks - way - shaft - stone - steps - shutting) + " to come back";
        return got > 0 ? Outcome.SUCCESS : Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "stone pit"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        if (pit != null && !stuck) pit.leave(p.getUUID());
    }
}
