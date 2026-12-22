package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.PortalFrame.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Build and light a Nether portal in the Overworld from what the agent carries and can see. Obsidian comes from
 * seen obsidian or from water poured over a seen lava pool from a dry scaffold, then mined with a diamond pick.
 * Flint comes from seen gravel. Flint and steel is crafted in the inventory grid. Every block is placed by a
 * real click on a seen face. Missing tools end the job with the reason.
 */
final class NetherPortal implements Skill {
    private enum Phase { SCAN, UNCOVER, CAST, HARVEST, FLINT, CRAFT, HOME, SITE, BUILD, DONE }
    private enum Cast { WALK, TRIM, RAISE, POUR, WAIT, SCOOP, DRAIN, LOWER }

    private static final List<BlockPos> PROBES = probes();
    private static final List<Item> OBSIDIAN = List.of(Items.OBSIDIAN);
    private static final List<Item> GRAVEL = List.of(Items.GRAVEL);
    private static final List<String> RAISERS = List.of("cobblestone", "cobbled_deepslate", "dirt");
    private static final List<Item> RAISER_ITEMS = List.of(Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.DIRT);

    /** How far to go: the whole portal, only the obsidian for one, or only a flint and steel. */
    enum Aim { PORTAL, OBSIDIAN, LIGHTER }

    /** What stopped the job before anything was lost, so a longer job can go and get it. */
    enum Need { NONE, PICK, OBSIDIAN, BUCKET, WATER, IRON, FLINT, FILLER, SITE }

    private final Tasks tasks;
    private final Aim aim;
    private PortalCourt court;
    private Need need = Need.NONE;
    private final SeenCells eyes;
    private Phase phase = Phase.SCAN;
    private Skill child;
    private final Navigator walker = new Navigator().detour().lavaMargin().poised();
    /** For the step or two back from the edge of a pool, where no way keeps a whole cell clear of it. */
    private final Navigator edge = new Navigator(true).detour().poised();
    private boolean edging;
    private int ticks, idle, cursor, tries, waited, stepIndex, collectTicks, failures;
    private BlockPos home, pillar, cutting;
    private final List<BlockPos> lava = new ArrayList<>();
    private final Set<BlockPos> obsidian = new HashSet<>();
    private final Set<BlockPos> refused = new HashSet<>();
    private final List<BlockPos> gravel = new ArrayList<>();
    private boolean madePick, madeBucket, filled;
    private PortalFrame.Cast plan;
    private Cast cast = Cast.WALK;
    private List<PortalFrame.Site> candidates;
    private int siteCursor, unreached;
    /** Something of the frame has been dug or placed. Before that a site can still be dropped for the next one. */
    private boolean started;
    private PortalFrame.Site site;
    private int slips, gathering, mined, stones;
    private FacePlace stone;
    /** Where mining the cooled lava ends: the solid rim. */
    private BlockPos anchor;
    private Row row;
    private final Set<BlockPos> pits = new HashSet<>();
    /** Holes no stone would go into, the one being filled, and how many have been. */
    private final Set<BlockPos> unfilled = new HashSet<>();
    private PortalFrame.Span span;
    private int spans;
    /** Already back at the rim since the last block. */
    private boolean rimmed;
    private final Set<BlockPos> unreachable = new HashSet<>();
    /** The rim to open roofed lava from, once chosen. */
    private BlockPos lip;
    private boolean uncovered, cutOff;
    private int openings;
    private final Set<BlockPos> spoiled = new HashSet<>();
    private boolean clearing;
    private ItemEntity fetching;
    private BlockPos gravelSpot;
    private String detail = "checking tools and looking around";

    NetherPortal(Tasks tasks, EntityPlayerMPFake p) { this(tasks, p, Aim.PORTAL); }

    NetherPortal(Tasks tasks, EntityPlayerMPFake p, Aim aim) {
        this.tasks = tasks;
        this.aim = aim;
        this.eyes = new SeenCells(p);
    }

    /** Build beside this house and nowhere else, on ground checked by eye like any other site. */
    NetherPortal beside(PortalCourt house) {
        court = house;
        return this;
    }

    /** Go on with a frame this worker began. Whatever already stands is left as it is. */
    NetherPortal resume(PortalFrame.Site begun) {
        site = begun;
        started = true;
        phase = Phase.BUILD;
        return this;
    }

    Need need() { return need; }

    /** Where the frame was begun, or null before that. */
    PortalFrame.Site begun() { return phase == Phase.BUILD && started ? site : null; }

    boolean whole() { return aim == Aim.PORTAL; }

    private Outcome lack(Need what, String reason) {
        need = what;
        return fail(reason);
    }

    @Override public String skillName() { return "nether_portal"; }

    @Override public int step() {
        return switch (phase) {
            case SCAN, UNCOVER, CAST, HARVEST -> 0;
            case FLINT, CRAFT -> 1;
            case HOME, SITE, BUILD -> 2;
            case DONE -> 3;
        };
    }

    private static List<BlockPos> probes() {
        var result = new ArrayList<BlockPos>();
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) {
            if (x * x + z * z <= 144) for (int y : new int[]{-1, 0, 1, -2}) result.add(new BlockPos(x, y, z));
        }
        result.sort(Comparator.comparingDouble(pos -> pos.distSqr(BlockPos.ZERO)));
        return List.copyOf(result);
    }

    private static int count(EntityPlayerMPFake p, Item item) { return p.getInventory().countItem(item); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 20 * 60 * 12) return fail("portal job timed out");
        if (p.level().dimension() != Level.OVERWORLD) return fail("build portals from the Overworld");
        if (home == null) home = p.blockPosition();
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return Outcome.RUNNING;
            var done = child;
            child = null;
            done.stop(p);
            return finished(p, done, result);
        }
        return switch (phase) {
            case SCAN -> scan(p);
            case UNCOVER -> uncover(p);
            case CAST -> cast(p);
            case HARVEST -> harvest(p);
            case FLINT -> flint(p);
            case CRAFT -> craft(p);
            case HOME -> home(p);
            case SITE -> site(p);
            case BUILD -> build(p);
            case DONE -> Outcome.SUCCESS;
        };
    }

    /** A child finished. Failures end the job with the child's reason, except where a retry is safe. */
    private Outcome finished(EntityPlayerMPFake p, Skill done, Outcome result) {
        if (phase == Phase.UNCOVER) {
            if (result == Outcome.FAILED && cutting != null) spoiled.add(cutting);
            cutting = null;
            return Outcome.RUNNING;
        }
        if (phase == Phase.HARVEST || phase == Phase.FLINT) {
            // A missed cut or placement is retried from a fresh look, a bounded number of times.
            if (done instanceof BridgeReach) {
                if (result == Outcome.FAILED) unfilled.add(new BlockPos(span.x(), anchor.getY() - 1, span.z()));
                Olympus.LOG.info("event=nether_portal stage=span agent={} at={}, {} result={}", p.getScoreboardName(), span.x(), span.z(), done.detail());
                span = null;
                rimmed = false;
                return Outcome.RUNNING;
            }
            if (done instanceof ObsidianPit) {
                if (result == Outcome.FAILED) Olympus.LOG.info("event=nether_portal stage=pit agent={} failed={}", p.getScoreboardName(), done.detail());
                return Outcome.RUNNING;
            }
            if (result == Outcome.FAILED) {
                if (cutting != null) spoiled.add(cutting);
                if (++failures > 12) return lack(phase == Phase.HARVEST ? Need.OBSIDIAN : Need.FLINT, done.detail());
            }
            // A drop cannot be picked up for half a second. Stay beside it for as long as that takes.
            else if (phase == Phase.HARVEST) {
                gathering = 16;
                mined++;
            }
            cutting = null;
            return Outcome.RUNNING;
        }
        if (result == Outcome.FAILED) {
            if (phase == Phase.SCAN && done instanceof FillBucket)
                return lack(Need.WATER, "need water for the bucket: " + done.detail());
            return phase == Phase.BUILD ? again(p, done.detail()) : fail(done.detail());
        }
        if (phase == Phase.CAST) {
            cast = switch (cast) {
                case WALK -> Cast.RAISE;
                case RAISE -> Cast.POUR;
                case LOWER -> {
                    phase = Phase.HARVEST;
                    yield Cast.WALK;
                }
                default -> cast;
            };
        } else if (phase == Phase.BUILD) {
            if (clearing) clearing = false;
            else stepIndex++;
        } else if (phase == Phase.SCAN) {
            restartScan();
        }
        return Outcome.RUNNING;
    }

    // ---- Looking ----

    /** Look again. Lava is looked for afresh; gravel seen earlier is remembered until it is dug. */
    private void restartScan() {
        cursor = 0;
        lava.clear();
        phase = Phase.SCAN;
    }

    private Outcome scan(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        detail = "looking for obsidian, lava and gravel";
        var origin = p.blockPosition();
        for (int rays = 0; rays < 40 && cursor < PROBES.size(); rays++) {
            var target = origin.offset(PROBES.get(cursor++));
            var point = Vec3.atBottomCenterOf(target).add(0, 0.85, 0);
            var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var pos = hit.getBlockPos().immutable();
            if (!Protection.permits(p, pos) || tasks.claims().building(pos)) continue;
            var state = p.level().getBlockState(pos);
            if (state.is(Blocks.LAVA) && state.getFluidState().isSource()) {
                if (!lava.contains(pos)) lava.add(pos);
            } else if (state.is(Blocks.OBSIDIAN) && BlockCut.cuttable(p, pos, state)
                    && !Portals.frame(tasks.portals, p, pos)) obsidian.add(pos);
            else if (state.is(Blocks.GRAVEL) && !gravel.contains(pos)) gravel.add(pos);
        }
        if (cursor < PROBES.size()) return Outcome.RUNNING;
        return plan(p);
    }

    /** Decide the next phase from what is carried and what has been seen. */
    private Outcome plan(EntityPlayerMPFake p) {
        remember(p);
        if (aim == Aim.OBSIDIAN && count(p, Items.OBSIDIAN) >= PortalFrame.OBSIDIAN) {
            phase = Phase.DONE;
            detail = "carrying " + count(p, Items.OBSIDIAN) + " obsidian";
            return Outcome.SUCCESS;
        }
        if (aim == Aim.LIGHTER && count(p, Items.FLINT_AND_STEEL) > 0) {
            phase = Phase.DONE;
            detail = "carrying a flint and steel";
            return Outcome.SUCCESS;
        }
        if (aim != Aim.LIGHTER && count(p, Items.OBSIDIAN) < PortalFrame.OBSIDIAN) {
            if (!FieldKit.diamondPick(p)) {
                if (!madePick && count(p, Items.DIAMOND) >= 3 && count(p, Items.STICK) >= 2) {
                    madePick = true;
                    child = tasks.craft("diamond_pickaxe", 1);
                    return Outcome.RUNNING;
                }
                return lack(Need.PICK, "need a diamond pickaxe to mine obsidian");
            }
            if (!obsidian.isEmpty()) {
                phase = Phase.HARVEST;
                return Outcome.RUNNING;
            }
            int ground = p.getBlockY() - 1;
            if (lava.stream().noneMatch(pos -> pos.getY() == ground))
                return lack(Need.OBSIDIAN, "need ten obsidian, or a lava pool in view and a water bucket");
            if (count(p, Items.WATER_BUCKET) == 0) {
                if (count(p, Items.BUCKET) > 0 && !filled) {
                    filled = true;
                    child = new FillBucket(tasks.claims());
                    return Outcome.RUNNING;
                }
                int iron = count(p, Items.IRON_INGOT) - (count(p, Items.FLINT_AND_STEEL) > 0 ? 0 : 1);
                if (count(p, Items.BUCKET) == 0 && !madeBucket && iron >= 3) {
                    madeBucket = true;
                    child = tasks.craft("bucket", 1);
                    return Outcome.RUNNING;
                }
                return lack(count(p, Items.BUCKET) > 0 ? Need.WATER : Need.BUCKET,
                        count(p, Items.BUCKET) > 0 ? "need water in view to fill the bucket"
                        : "need a bucket to turn lava into obsidian");
            }
            // Deep lava mostly lies under solid rock, and a tunnel shows a cell or two of it.
            phase = !uncovered && aim == Aim.OBSIDIAN && p.getBlockY() < 48
                    && lava.stream().filter(pos -> pos.getY() == ground).count() < SHEET ? Phase.UNCOVER : Phase.CAST;
            lip = null;
            cast = Cast.WALK;
            plan = null;
            edging = false;
            return Outcome.RUNNING;
        }
        if (count(p, Items.FLINT_AND_STEEL) == 0) {
            if (count(p, Items.IRON_INGOT) == 0) return lack(Need.IRON, "need an iron ingot for flint and steel");
            if (count(p, Items.FLINT) > 0) {
                phase = Phase.CRAFT;
                return Outcome.RUNNING;
            }
            if (gravel.isEmpty() && count(p, Items.GRAVEL) == 0) return lack(Need.FLINT, "need flint, or gravel in view");
            phase = Phase.FLINT;
            tries = 0;
            return Outcome.RUNNING;
        }
        int raisers = RAISER_ITEMS.stream().mapToInt(item -> Progression.count(p, item)).sum();
        if (FacePlace.count(p, FacePlace.FILLER) < PortalFrame.FILLER || raisers < 2)
            return lack(Need.FILLER, "need four cobblestone or dirt for the scaffold and corners");
        phase = Phase.HOME;
        return Outcome.RUNNING;
    }

    /** The nearest lava this job saw but had no place to pour on, or null. Its shore may be a few blocks further on. */
    BlockPos outOfReach(BlockPos feet) {
        return cutOff ? lava.stream().filter(pos -> pos.getY() == feet.getY() - 1)
                .min(java.util.Comparator.comparingDouble(pos -> pos.distSqr(feet))).orElse(null) : null;
    }

    /** Tell the crew about a pool beside solid ground, so the next worker can walk straight to it. */
    private void remember(EntityPlayerMPFake p) {
        int ground = p.getBlockY() - 1;
        if (ground >= 48) lava.stream().filter(pos -> pos.getY() == ground).findFirst()
                .ifPresent(pos -> Portals.saw(tasks.portals, p, PortalBook.Kind.LAVA, pos, p.blockPosition()));
    }

    /** A plain block the scaffold step accepts, with at least one to spare. */
    private static String raiser(EntityPlayerMPFake p) {
        for (int i = 0; i < RAISERS.size(); i++) if (Progression.count(p, RAISER_ITEMS.get(i)) >= 1) return RAISERS.get(i);
        return null;
    }

    // ---- Opening roofed lava ----

    /** Cells of lava to have in view before pouring. The outer ones are never mined. */
    private static final int SHEET = 18;
    private static final double OPENING = 3.7;

    /** From the solid rim, cut away the rock lying on the lava, two blocks high, so that water can run over it. */
    private Outcome uncover(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        int ground = p.getBlockY() - 1;
        if (lip == null) {
            detail = "looking for the edge of the lava";
            eyes.tick(80);
            var found = PortalFrame.cast(eyes, lava.stream().map(pos -> new int[]{pos.getX(), pos.getY(), pos.getZ()}).toList(),
                    ground, p.getBlockX(), p.getBlockZ(), 2);
            if (eyes.spent()) return Outcome.RUNNING;
            if (found == null) return opened();
            lip = new BlockPos(found.rx(), found.ry() + 1, found.rz());
        }
        if (!p.blockPosition().equals(lip) || !centered(p, lip)) {
            detail = "stepping up to the lava";
            var movement = edge.tick(p, Vec3.atBottomCenterOf(lip), 0.15);
            if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
            edge.stop(p);
            return opened();
        }
        edge.stop(p);
        // More of it higher up would run down over everything here.
        if (LavaWatch.visible(p, lip, 4, lip.getY()) != null) return lack(Need.OBSIDIAN, "lava above the level of the floor");
        detail = "opening the rock over the lava";
        var shown = new HashSet<BlockPos>();
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            var pos = lip.offset(dx, -1, dz);
            if (Math.hypot(dx, dz) <= 4.3 && lava(p, pos)) shown.add(pos.immutable());
        }
        if (shown.size() >= SHEET || openings >= 48) return opened();
        BlockPos best = null;
        Vec3 point = null;
        double nearest = OPENING;
        for (var cell : BlockPos.betweenClosed(lip.offset(-4, 0, -4), lip.offset(4, 0, 4))) {
            double off = flat(lip, cell);
            boolean over = shown.contains(cell.below());
            if (off < 0.5 || off >= nearest || !over && Direction.Plane.HORIZONTAL.stream().noneMatch(side -> shown.contains(cell.below().relative(side))))
                continue;
            for (var pos : new BlockPos[]{cell.above(), cell.immutable()}) {
                if (spoiled.contains(pos)) break;
                var face = EndCut.face(pos, p.getEyePosition());
                if (p.getEyePosition().distanceTo(face) > 4.4 || !Sight.hits(Sight.ray(p, face), pos)) continue;
                var state = p.level().getBlockState(pos);
                if (!BlockCut.cuttable(p, pos, state) || state.is(Blocks.OBSIDIAN) || state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock
                        || !BlockCut.hasTool(p, state) || tasks.claims().inYard(pos) || tasks.claims().building(pos)) break;
                best = pos;
                point = face;
                nearest = off;
                break;
            }
        }
        if (best == null) return opened();
        openings++;
        cutting = best;
        child = new BlockCut(best, point);
        return Outcome.RUNNING;
    }

    private boolean reachable(int x, int z) { return !unreachable.contains(new BlockPos(x, 0, z)); }

    private Outcome opened() {
        uncovered = true;
        Olympus.LOG.info("event=nether_portal stage=opened cuts={} lip={}", openings, lip == null ? "none" : lip.toShortString());
        restartScan();
        return Outcome.RUNNING;
    }

    private static boolean lava(EntityPlayerMPFake p, BlockPos pos) {
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(pos).add(0, 0.85, 0), Sight.RANGE, ClipContext.Fluid.ANY);
        return Sight.hits(hit, pos) && p.level().getBlockState(pos).is(Blocks.LAVA) && p.level().getFluidState(pos).isSource();
    }

    // ---- Casting obsidian ----

    private Outcome cast(EntityPlayerMPFake p) {
        var level = p.level();
        switch (cast) {
            case WALK -> {
                if (!p.onGround()) return Outcome.RUNNING;
                if (plan == null) {
                    eyes.tick(80);
                    var sources = lava.stream().map(pos -> new int[]{pos.getX(), pos.getY(), pos.getZ()}).toList();
                    var found = PortalFrame.cast(eyes, sources, p.getBlockY() - 1, p.getBlockX(), p.getBlockZ(), PortalFrame.HEADROOM, this::reachable);
                    // A tunnel or a low cave: the roof over the spot can be opened by two blocks.
                    if (found == null && !eyes.spent())
                        found = PortalFrame.cast(eyes, sources, p.getBlockY() - 1, p.getBlockX(), p.getBlockZ(), 2, this::reachable);
                    if (eyes.spent()) return Outcome.RUNNING;
                    if (found == null) {
                        cutOff = true;
                        return lack(Need.OBSIDIAN, "no dry spot beside the lava pool to pour from");
                    }
                    plan = found;
                    detail = "walking to pour water over the lava (" + found.covered() + " sources in reach)";
                }
                var stance = new BlockPos(plan.sx(), plan.sy() + 1, plan.sz());
                // After an interruption the block to pour from may already stand there.
                boolean raised = stance.equals(pillar) && !level.getBlockState(pillar).getCollisionShape(level, pillar).isEmpty();
                if (raised) stance = stance.above();
                if (p.blockPosition().equals(stance) && centered(p, stance)) {
                    walker.stop(p);
                    edge.stop(p);
                    if (settled(p)) cast = raised ? Cast.POUR : Cast.TRIM;
                    return Outcome.RUNNING;
                }
                var movement = (edging ? edge : walker).tick(p, Vec3.atBottomCenterOf(stance), 0.15);
                if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
                (edging ? edge : walker).stop(p);
                if (!edging && p.blockPosition().distSqr(stance) <= 9) {
                    edging = true;
                    return Outcome.RUNNING;
                }
                // Often the far shore of the same cave. Try the next best one.
                unreachable.add(new BlockPos(plan.sx(), 0, plan.sz()));
                plan = null;
                edging = false;
                if (unreachable.size() < 8) return Outcome.RUNNING;
                return lack(Need.OBSIDIAN, "no safe path to a pouring spot");
            }
            case TRIM -> {
                if (!settled(p)) return Outcome.RUNNING;
                var feet = p.blockPosition();
                for (int up = 2; up < PortalFrame.HEADROOM; up++) {
                    var roof = feet.above(up);
                    var state = level.getBlockState(roof);
                    if (state.getCollisionShape(level, roof).isEmpty()) continue;
                    var above = LavaWatch.visible(p, roof, 2);
                    if (above != null && above.getY() >= feet.getY()) return lack(Need.OBSIDIAN, "lava over the pouring spot");
                    if (state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock || !BlockCut.cuttable(p, roof, state)
                            || state.is(Blocks.OBSIDIAN) || tasks.claims().inYard(roof) || tasks.claims().building(roof))
                        return lack(Need.OBSIDIAN, "no room over the pouring spot");
                    detail = "making room to pour from";
                    child = new BlockCut(roof, Vec3.atBottomCenterOf(roof).add(0, 0.006, 0));
                    return Outcome.RUNNING;
                }
                cast = Cast.RAISE;
                return Outcome.RUNNING;
            }
            case RAISE -> {
                if (!settled(p)) return Outcome.RUNNING;
                if (!centered(p, p.blockPosition())) {
                    cast = Cast.WALK;
                    return Outcome.RUNNING;
                }
                String name = raiser(p);
                if (name == null) return fail("need a cobblestone or dirt block to stand on");
                detail = "raising a block to pour from";
                pillar = p.blockPosition().immutable();
                child = new Place(tasks.claims(), name, pillar).raiseSpan();
                return Outcome.RUNNING;
            }
            case POUR -> {
                if (!p.onGround()) return Outcome.RUNNING;
                var rim = new BlockPos(plan.rx(), plan.ry(), plan.rz());
                int slot = slot(p, Items.WATER_BUCKET);
                if (slot < 0 || !Craft.select(p, slot)) return fail("lost the water bucket");
                var hit = FacePlace.aimFace(p, rim, Direction.UP);
                if (hit == null || !level.getBlockState(rim.above()).isAir()
                        || !p.mayUseItemAt(rim.above(), Direction.UP, p.getMainHandItem()))
                    return fail("cannot pour onto the rim at " + rim.toShortString());
                use(p);
                if (!p.getMainHandItem().is(Items.BUCKET) || !level.getBlockState(rim.above()).is(Blocks.WATER))
                    return fail("pour unconfirmed");
                Olympus.LOG.info("event=nether_portal stage=pour agent={} rim={} lava={}", p.getScoreboardName(),
                        rim.toShortString(), lava.size());
                waited = 0;
                idle = 0;
                anchor = rim.above();
                cast = Cast.WAIT;
                detail = "water running over the lava";
                return Outcome.RUNNING;
            }
            case WAIT -> {
                // Watch the seen sources turn to obsidian, then take the water back.
                int before = obsidian.size();
                observeCast(p);
                idle = obsidian.size() > before ? 0 : idle + 1;
                // Water moves a cell in five ticks and seven cells at most. From under a low roof little of that shows.
                if (++waited < 70 && (waited < 45 || idle < 15)) return Outcome.RUNNING;
                cast = Cast.SCOOP;
                return Outcome.RUNNING;
            }
            case SCOOP -> {
                var source = new BlockPos(plan.rx(), plan.ry() + 1, plan.rz());
                int slot = slot(p, Items.BUCKET);
                if (slot < 0 || !Craft.select(p, slot)) return fail("lost the empty bucket");
                // Under a low roof only the foot of it shows.
                HitResult hit = null;
                for (double up : new double[]{0.8, 0.5, 0.2, 0.05})
                    if (hit == null) hit = Sight.aim(p, source, Vec3.atBottomCenterOf(source).add(0, up, 0), ClipContext.Fluid.SOURCE_ONLY);
                if (hit == null || !level.getFluidState(source).isSource())
                    return ++waited < 120 ? Outcome.RUNNING : fail("cannot reach the poured water");
                use(p);
                if (!p.getMainHandItem().is(Items.WATER_BUCKET)) return fail("water not recovered");
                Olympus.LOG.info("event=nether_portal stage=scoop agent={} obsidian={}", p.getScoreboardName(), obsidian.size());
                waited = 0;
                cast = Cast.DRAIN;
                detail = "waiting for the water to drain";
                return Outcome.RUNNING;
            }
            case DRAIN -> {
                boolean wet = false;
                var ground = p.blockPosition().below();
                for (var side : Direction.Plane.HORIZONTAL) {
                    var cell = ground.relative(side);
                    var hit = Sight.ray(p, Vec3.atBottomCenterOf(cell).add(0, 0.5, 0), Sight.RANGE, ClipContext.Fluid.ANY);
                    if (hit != null && hit.getType() == HitResult.Type.BLOCK && !level.getFluidState(hit.getBlockPos()).isEmpty())
                        wet = true;
                }
                if (wet && ++waited < 160) return Outcome.RUNNING;
                observeCast(p);
                cast = Cast.LOWER;
                if (pillar == null || !p.blockPosition().equals(pillar.above())) return Outcome.RUNNING;
                detail = "climbing down";
                child = BlockCut.under(pillar);
                return Outcome.RUNNING;
            }
            case LOWER -> {
                phase = Phase.HARVEST;
                return Outcome.RUNNING;
            }
        }
        return Outcome.RUNNING;
    }

    /** Sources seen to have set: a ray that ignores the water above meets obsidian where lava was. */
    private void observeCast(EntityPlayerMPFake p) {
        int rays = 0;
        for (var pos : lava) {
            if (obsidian.contains(pos) || rays++ > 24) continue;
            if (Sight.hits(Sight.ray(p, Vec3.atCenterOf(pos).add(0, 0.499, 0), Sight.RANGE, ClipContext.Fluid.NONE), pos)
                    && p.level().getBlockState(pos).is(Blocks.OBSIDIAN)) obsidian.add(pos);
        }
    }

    private static boolean settled(EntityPlayerMPFake p) {
        return p.onGround() && p.getDeltaMovement().horizontalDistanceSqr() < 1e-4;
    }

    private static boolean centered(EntityPlayerMPFake p, BlockPos cell) {
        return Math.abs(p.getX() - cell.getX() - 0.5) <= 0.19 && Math.abs(p.getZ() - cell.getZ() - 0.5) <= 0.19;
    }

    private static int slot(EntityPlayerMPFake p, Item item) {
        var inventory = p.getInventory();
        if (p.getMainHandItem().is(item)) return inventory.getSelectedSlot();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (inventory.getItem(i).is(item)) return i;
        return -1;
    }

    private static void use(EntityPlayerMPFake p) {
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
    }

    // ---- Mining and collecting ----

    /** Pick up a seen drop of one of these items within a few blocks, walking over seen safe floor. */
    private Outcome fetch(EntityPlayerMPFake p, List<Item> wanted) {
        if (fetching == null) {
            var drops = p.level().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(8, 3, 8),
                    item -> item.isAlive() && !item.isInWater() && wanted.stream().anyMatch(item.getItem()::is) && !refused.contains(item.blockPosition())
                            && visible(p, item.position().add(0, 0.12, 0)));
            if (drops.isEmpty()) return null;
            drops.sort(Comparator.comparingDouble(item -> item.distanceToSqr(p)));
            fetching = drops.getFirst();
            collectTicks = 0;
        }
        if (!fetching.isAlive() || ++collectTicks > 200) {
            walker.stop(p);
            if (fetching.isAlive()) refused.add(fetching.blockPosition());
            fetching = null;
            return Outcome.RUNNING;
        }
        detail = "picking up " + fetching.getItem().getHoverName().getString().toLowerCase(java.util.Locale.ROOT);
        var movement = walker.tick(p, fetching.position(), 0.3);
        if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        walker.stop(p);
        refused.add(fetching.blockPosition());
        fetching = null;
        return Outcome.RUNNING;
    }

    private static boolean visible(EntityPlayerMPFake p, Vec3 point) {
        var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.MISS;
    }

    private Outcome harvest(EntityPlayerMPFake p) {
        if (count(p, Items.OBSIDIAN) >= PortalFrame.OBSIDIAN) {
            Olympus.LOG.info("event=nether_portal stage=obsidian agent={} carried={}", p.getScoreboardName(),
                    count(p, Items.OBSIDIAN));
            walker.stop(p);
            restartScan();
            return Outcome.RUNNING;
        }
        if (gathering > 0) {
            gathering--;
            return Outcome.RUNNING;
        }
        var fetched = fetch(p, OBSIDIAN);
        if (fetched != null) return fetched;
        if (!p.onGround()) return Outcome.RUNNING;
        observeCast(p);
        // Forget the agent's own cuts.
        obsidian.removeIf(pos -> spoiled.contains(pos) || !p.level().getBlockState(pos).is(Blocks.OBSIDIAN));
        eyes.tick(60);
        if (anchor != null || !lava.isEmpty()) {
            if (anchor == null) anchor = p.blockPosition().immutable();
            var pit = pit(p);
            if (pit != null) {
                idle = 0;
                rimmed = false;
                pits.add(pit.pit());
                child = pit;
                return Outcome.RUNNING;
            }
            return eyes.spent() ? Outcome.RUNNING : overLava(p);
        }
        BlockPos best = null;
        double distance = Double.MAX_VALUE;
        boolean pending = false;
        for (var pos : obsidian) {
            if (!p.level().getBlockState(pos).is(Blocks.OBSIDIAN) || underfoot(p, pos)) continue;
            if (!PortalFrame.safeToOpen(eyes, pos.getX(), pos.getY(), pos.getZ())) {
                pending |= eyes.spent();
                continue;
            }
            double d = p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos));
            if (d < distance) {
                distance = d;
                best = pos;
            }
        }
        if (best == null) {
            if (pending) return Outcome.RUNNING;
            if (++idle < 40) return Outcome.RUNNING;
            return lack(Need.OBSIDIAN, "only " + count(p, Items.OBSIDIAN) + " of ten obsidian could be mined safely");
        }
        idle = 0;
        var top = aimPoint(p, best);
        if (top != null) {
            walker.stop(p);
            detail = "mining obsidian at " + best.toShortString();
            cutting = best;
            child = new BlockCut(best, top);
            return Outcome.RUNNING;
        }
        // Stand on a seen floor beside it: the rim, cast obsidian or an opened pit.
        var stance = beside(p, best);
        if (stance == null) {
            obsidian.remove(best);
            return Outcome.RUNNING;
        }
        detail = "walking to obsidian at " + best.toShortString();
        var movement = walker.tick(p, stance, 0.3);
        if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        walker.stop(p);
        obsidian.remove(best);
        return Outcome.RUNNING;
    }

    /** The next hole to stand in, seen from here or from the rim. */
    private ObsidianPit pit(EntityPlayerMPFake p) {
        int ground = anchor.getY() - 1;
        if (p.getBlockY() != anchor.getY() || pits.size() >= 8) return null;
        eyes.tick(200);
        var sheet = obsidian.stream().filter(pos -> pos.getY() == ground).map(pos -> new int[]{pos.getX(), pos.getZ()}).toList();
        var found = PortalFrame.pit(eyes, sheet, (x, z) -> obsidian.contains(new BlockPos(x, ground, z)), ground,
                anchor.getX(), anchor.getZ(), (x, z) -> !pits.contains(new BlockPos(x, ground, z)));
        if (found == null || eyes.spent()) return null;
        return new ObsidianPit(new BlockPos(found.x(), ground, found.z()), new BlockPos(found.ledgeX(), ground, found.ledgeZ()),
                found.take().stream().map(b -> new BlockPos(b[0], ground, b[1])).toList(), PortalFrame.OBSIDIAN);
    }

    private static boolean underfoot(EntityPlayerMPFake p, BlockPos pos) {
        return pos.getY() < p.getY() && p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(pos).setMaxY(p.getY() + 1));
    }

    /** One block to mine and the cell to mine it from, nearer to the rim. */
    private record Row(BlockPos block, Vec3 stance) {}

    /**
     * Cooled lava has more lava under it. Go out on the sheet, take the far blocks first, each from the cell next to it so
     * the drop is picked up before it falls in, and work back toward the rim. No block is taken from under the way back.
     * What lies beside the block does not matter: it is caught in half a second, lava needs one and a half to run in, and
     * it stays below the floor. Where the miner stands does: never beside lava.
     */
    private Outcome overLava(EntityPlayerMPFake p) {
        if (anchor == null) anchor = p.blockPosition().immutable();
        // Down in a hole after a drop, or looking along the sheet from a bad place: go back to the rim and look again.
        if (stone != null) {
            if (stone.tick(p) == Outcome.RUNNING) return Outcome.RUNNING;
            stone = null;
            rimmed = false;
        }
        if (row == null && !rimmed && (p.getY() < anchor.getY() - 0.4 || idle >= 20)) {
            detail = "stepping back to the rim";
            var at = Vec3.atBottomCenterOf(anchor);
            if (p.position().distanceTo(at) > 0.4) {
                var movement = edge.tick(p, at, 0.3);
                if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
            }
            edge.stop(p);
            rimmed = true;
            idle = 0;
            // In a hole with open lava on every side. A stone in the next cell is a step up to the rim.
            if (p.onGround() && p.getY() < anchor.getY() - 0.4 && p.position().distanceTo(at) > 0.8 && stones < 6 && (stone = step(p)) != null) {
                stones++;
                return Outcome.RUNNING;
            }
        }
        if (span != null) return fill(p);
        if (row != null && !p.level().getBlockState(row.block()).is(Blocks.OBSIDIAN)) row = null;
        if (row == null) {
            var terrain = new NavigationTerrain(p, true).lavaMargin();
            var order = new ArrayList<>(obsidian);
            order.sort(Comparator.comparingDouble((BlockPos pos) -> -flat(anchor, pos)).thenComparing(Comparator.naturalOrder()));
            for (var pos : order) {
                if (underfoot(p, pos)) continue;
                var stance = inside(terrain, pos);
                if (stance == null) continue;
                row = new Row(pos, stance);
                break;
            }
            if (row == null) {
                if (++idle < 40) return Outcome.RUNNING;
                // Obsidian in view beyond the holes already dug. A few stones make a way over to it.
                if (spans < 12 && (span = causeway(p, terrain)) != null) {
                    spans++;
                    idle = 0;
                    return Outcome.RUNNING;
                }
                Olympus.LOG.info("event=nether_portal stage=sheet_done agent={} carried={} mined={} left={} skipped={}", p.getScoreboardName(),
                        count(p, Items.OBSIDIAN), mined, obsidian.size(), spoiled.size());
                return lack(Need.OBSIDIAN, "only " + count(p, Items.OBSIDIAN) + " of ten obsidian could be mined safely");
            }
        }
        idle = 0;
        rimmed = false;
        var cell = BlockPos.containing(row.stance());
        if (!p.blockPosition().equals(cell) || !centered(p, cell)) {
            detail = "walking to obsidian at " + row.block().toShortString();
            var movement = walker.tick(p, row.stance(), 0.15);
            if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
            walker.stop(p);
            skip(p, "walk " + movement);
            row = null;
            return Outcome.RUNNING;
        }
        walker.stop(p);
        if (!settled(p)) return Outcome.RUNNING;
        var block = row.block();
        var top = aimPoint(p, block);
        if (top == null) {
            skip(p, "no aim");
            row = null;
            return Outcome.RUNNING;
        }
        row = null;
        detail = "mining obsidian at " + block.toShortString();
        cutting = block;
        child = new BlockCut(block, top);
        return Outcome.RUNNING;
    }

    private PortalFrame.Span causeway(EntityPlayerMPFake p, NavigationTerrain terrain) {
        int ground = anchor.getY() - 1;
        if (p.getBlockY() != anchor.getY() || stoneName(p) == null) return null;
        eyes.tick(200);
        return PortalFrame.causeway(eyes, (x, z) -> {
            var floor = terrain.at(new NavigationRoute.Cell(x, z));
            return floor.usable() && floor.y() == anchor.getY();
        }, (x, z) -> {
            var pos = new BlockPos(x, ground, z);
            return obsidian.contains(pos) && !spoiled.contains(pos);
        }, (x, z) -> {
            var pos = new BlockPos(x, ground, z);
            return p.level().getBlockState(pos).isAir() && !unfilled.contains(pos);
        }, p.getBlockX(), p.getBlockZ(), ground);
    }

    /** Walk up to the hole and set a stone in it from a crouch. */
    private Outcome fill(EntityPlayerMPFake p) {
        var from = new BlockPos(span.fromX(), anchor.getY(), span.fromZ());
        detail = "laying a way over to more obsidian";
        if (!p.blockPosition().equals(from) || !centered(p, from)) {
            var movement = walker.tick(p, Vec3.atBottomCenterOf(from), 0.15);
            if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
            walker.stop(p);
            unfilled.add(new BlockPos(span.x(), from.getY() - 1, span.z()));
            span = null;
            return Outcome.RUNNING;
        }
        walker.stop(p);
        if (!settled(p)) return Outcome.RUNNING;
        var stone = stoneName(p);
        if (stone == null) {
            span = null;
            return Outcome.RUNNING;
        }
        child = new BridgeReach(tasks.claims(), new BlockPos(span.x(), from.getY() - 1, span.z()),
                Direction.getNearest(span.x() - span.fromX(), 0, span.z() - span.fromZ(), Direction.NORTH), stone);
        return Outcome.RUNNING;
    }

    private static String stoneName(EntityPlayerMPFake p) {
        return count(p, Items.COBBLED_DEEPSLATE) > 0 ? "cobbled_deepslate" : count(p, Items.COBBLESTONE) > 0 ? "cobblestone" : null;
    }

    private FacePlace step(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        var sides = new ArrayList<BlockPos>();
        for (var side : Direction.Plane.HORIZONTAL) if (flat(anchor, feet.relative(side)) < flat(anchor, feet)) sides.add(feet.relative(side));
        sides.sort(Comparator.comparingDouble(pos -> flat(anchor, pos)));
        for (var pos : sides) {
            var filler = tasks.claims().inYard(pos) || tasks.claims().building(pos) ? null : FacePlace.against(p, pos);
            if (filler != null) return filler;
        }
        return null;
    }

    private void skip(EntityPlayerMPFake p, String why) {
        spoiled.add(row.block());
        Olympus.LOG.info("event=nether_portal stage=skip agent={} at={} block={} from={} why={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), row.block().toShortString(), BlockPos.containing(row.stance()).toShortString(), why);
    }

    /** The safe cell next to a block that is nearest to the rim, and nearer to it than the block is. */
    private Vec3 inside(NavigationTerrain terrain, BlockPos block) {
        var cell = PortalFrame.inside(anchor.getX(), anchor.getZ(), block.getX(), block.getZ(), (x, z) -> {
            var floor = terrain.at(new NavigationRoute.Cell(x, z));
            return floor.usable() && floor.y() >= block.getY() && floor.y() <= block.getY() + 1.01;
        });
        return cell == null ? null : new Vec3(cell[0] + 0.5, terrain.at(new NavigationRoute.Cell(cell[0], cell[1])).y(), cell[1] + 0.5);
    }

    private static double flat(BlockPos a, BlockPos b) { return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ()); }

    private static Vec3 beside(EntityPlayerMPFake p, BlockPos block) {
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        Vec3 best = null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var cell = block.relative(side);
            var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
            if (!floor.usable() || floor.y() < block.getY() || floor.y() > block.getY() + 1.01) continue;
            var point = new Vec3(cell.getX() + 0.5, floor.y(), cell.getZ() + 0.5);
            if (best == null || point.distanceToSqr(p.position()) < best.distanceToSqr(p.position())) best = point;
        }
        return best;
    }

    // ---- Flint ----

    private Outcome flint(EntityPlayerMPFake p) {
        if (count(p, Items.FLINT) > 0) {
            walker.stop(p);
            phase = Phase.CRAFT;
            return Outcome.RUNNING;
        }
        var fetched = fetch(p, List.of(Items.FLINT, Items.GRAVEL));
        if (fetched != null) return fetched;
        if (!p.onGround()) return Outcome.RUNNING;
        if (tries > 64) return lack(Need.FLINT, "gravel gave no flint after " + tries + " digs");
        gravel.removeIf(pos -> !p.level().getBlockState(pos).is(Blocks.GRAVEL));
        var reachable = gravel.stream().filter(pos -> p.isWithinBlockInteractionRange(pos, 0)
                && aimPoint(p, pos) != null).min(Comparator.comparingDouble(pos -> pos.distSqr(p.blockPosition())));
        if (reachable.isPresent()) {
            var pos = reachable.get();
            walker.stop(p);
            detail = "digging gravel for flint (" + (++tries) + ")";
            child = new BlockCut(pos, aimPoint(p, pos));
            return Outcome.RUNNING;
        }
        if (count(p, Items.GRAVEL) > 0) {
            // Set the gravel back down beside the feet and dig it again.
            var spot = gravelSpot(p);
            if (spot == null) return lack(Need.FLINT, "no clear floor to set gravel on");
            gravelSpot = spot;
            gravel.add(spot);
            detail = "setting gravel down to dig again";
            child = new FacePlace(GRAVEL, spot, spot.below(), Direction.UP);
            return Outcome.RUNNING;
        }
        if (gravel.isEmpty()) return lack(Need.FLINT, "no gravel left in view for flint");
        var nearest = gravel.stream().min(Comparator.comparingDouble(pos -> pos.distSqr(p.blockPosition()))).get();
        var stance = beside(p, nearest);
        if (stance == null) {
            gravel.remove(nearest);
            return Outcome.RUNNING;
        }
        detail = "walking to gravel";
        var movement = walker.tick(p, stance, 0.3);
        if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        walker.stop(p);
        gravel.remove(nearest);
        return Outcome.RUNNING;
    }

    /** A seen point on the block within arm's reach: the crosshair ray is only as long as the reach. */
    private static Vec3 aimPoint(EntityPlayerMPFake p, BlockPos pos) {
        double reach = Math.min(4.5, p.blockInteractionRange()) - 0.05;
        for (var point : new Vec3[]{Vec3.atCenterOf(pos).add(0, 0.499, 0), EndCut.face(pos, p.getEyePosition())}) {
            if (p.getEyePosition().distanceTo(point) <= reach && Sight.hits(Sight.ray(p, point), pos)) return point;
        }
        return null;
    }

    private BlockPos gravelSpot(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        for (var side : Direction.Plane.HORIZONTAL) {
            var cell = feet.relative(side);
            var level = p.level();
            if (!level.getBlockState(cell).isAir() || !level.getBlockState(cell.above()).isAir()
                    || !Sight.hits(Sight.ray(p, Vec3.atCenterOf(cell.below()).add(0, 0.499, 0)), cell.below())
                    || !level.getBlockState(cell.below()).isFaceSturdy(level, cell.below(), Direction.UP)
                    || !Protection.permits(p, cell) || Place.occupied(p, cell)
                    || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(cell))) continue;
            return cell;
        }
        return null;
    }

    private Outcome craft(EntityPlayerMPFake p) {
        if (count(p, Items.FLINT_AND_STEEL) > 0) {
            restartScan();
            return Outcome.RUNNING;
        }
        detail = "crafting flint and steel";
        child = tasks.craft("flint_and_steel", 1);
        return Outcome.RUNNING;
    }

    // ---- Building ----

    private Outcome home(EntityPlayerMPFake p) {
        detail = "walking back to open ground";
        if (p.blockPosition().distManhattan(home) <= 1 || ticks % 400 == 399) {
            walker.stop(p);
            phase = Phase.SITE;
            candidates = null;
            return Outcome.RUNNING;
        }
        var movement = walker.tick(p, Vec3.atBottomCenterOf(home), 0.4);
        if (movement == Navigator.Result.WALKING) return Outcome.RUNNING;
        walker.stop(p);
        phase = Phase.SITE;
        candidates = null;
        return Outcome.RUNNING;
    }

    private Outcome site(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        detail = "looking for level open ground for the frame";
        if (candidates == null) {
            candidates = PortalFrame.around(p.getBlockX(), p.getBlockY() - 1, p.getBlockZ(), 5);
            if (court != null) candidates = court.arrange(candidates);
            siteCursor = 0;
        }
        eyes.tick(64);
        while (siteCursor < candidates.size()) {
            var candidate = candidates.get(siteCursor);
            var verdict = PortalFrame.check(eyes, candidate);
            if (verdict == PortalFrame.Verdict.PENDING) return Outcome.RUNNING;
            siteCursor++;
            if (verdict == PortalFrame.Verdict.OK && diggable(p, candidate)) {
                site = candidate;
                stepIndex = 0;
                slips = unreached = 0;
                phase = Phase.BUILD;
                var corner = pos(site, 0, 0, 0);
                Olympus.LOG.info("event=nether_portal stage=site agent={} corner={} along={},{}", p.getScoreboardName(),
                        corner.toShortString(), site.ux(), site.uz());
                return Outcome.RUNNING;
            }
        }
        return lack(Need.SITE, "no level, open ground for a four by five frame in view" + (court == null ? "" : " beside the house"));
    }

    private boolean diggable(EntityPlayerMPFake p, PortalFrame.Site candidate) {
        var claims = tasks.claims();
        for (int u = 0; u <= 3; u++) for (int v = 0; v <= 5; v++) for (int n = 0; n <= 2; n++) {
            var pos = pos(candidate, u, v, n);
            if (!Protection.permits(p, pos) || claims.building(pos) || claims.inYard(pos)) return false;
        }
        for (int u = 1; u <= 2; u++) {
            var pos = pos(candidate, u, 0, 0);
            var state = p.level().getBlockState(pos);
            if (!BlockCut.ground(state) || !BlockCut.hasTool(p, state)) return false;
        }
        return true;
    }

    private static BlockPos pos(PortalFrame.Site site, int u, int v, int n) {
        var at = site.at(u, v, n);
        return new BlockPos(at[0], at[1], at[2]);
    }

    /** Walk to the step's stance when not on it. True while a walk child was started. */
    private boolean stance(EntityPlayerMPFake p, PortalFrame.Step step) {
        if (step.kind() == Kind.RAISE || step.kind() == Kind.LOWER) return false;
        var feet = step.high() ? pos(site, PortalFrame.HIGH_U, 3, PortalFrame.HIGH_N)
                : pos(site, PortalFrame.LOW_U, 1, PortalFrame.LOW_N);
        return !p.blockPosition().equals(feet);
    }

    /** A slip, a bump or a retreat costs a step, never the frame: go over the steps again and do what is missing. */
    private Outcome again(EntityPlayerMPFake p, String reason) {
        clearing = false;
        if (++slips > 6) return fail(reason);
        Olympus.LOG.info("event=nether_portal stage=again agent={} at={} step={} detail={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), stepIndex, reason);
        stepIndex = 0;
        return Outcome.RUNNING;
    }

    private boolean met(EntityPlayerMPFake p, PortalFrame.Step step) {
        var target = pos(site, step.u(), step.v(), step.n());
        var state = p.level().getBlockState(target);
        return switch (step.kind()) {
            case DIG -> state.is(Blocks.OBSIDIAN) || state.isAir();
            case OBSIDIAN -> state.is(Blocks.OBSIDIAN);
            case FILLER -> FacePlace.FILLER.stream().anyMatch(item -> state.is(net.minecraft.world.level.block.Block.byItem(item)));
            // On top of this scaffold block already, or done with the scaffold.
            case RAISE -> lit(p) || p.getBlockX() == target.getX() && p.getBlockZ() == target.getZ() && p.getBlockY() > target.getY();
            case LIGHT -> lit(p);
            case LOWER -> !p.blockPosition().equals(target.above());
        };
    }

    private Outcome build(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        while (stepIndex < PortalFrame.STEPS.size() && met(p, PortalFrame.STEPS.get(stepIndex))) stepIndex++;
        if (stepIndex >= PortalFrame.STEPS.size()) return finish(p);
        var step = PortalFrame.STEPS.get(stepIndex);
        var target = pos(site, step.u(), step.v(), step.n());
        var support = pos(site, step.su(), step.sv(), step.sn());
        if (step.kind() == Kind.RAISE) {
            // Scaffold left from before a fall cannot be climbed. Take it down and raise it again.
            for (int v = 2; v >= step.v(); v--) {
                var old = pos(site, PortalFrame.HIGH_U, v, PortalFrame.HIGH_N);
                if (!p.level().getBlockState(old).isAir()) return clear(p, old);
            }
            var floor = pos(site, PortalFrame.HIGH_U, step.v(), PortalFrame.HIGH_N);
            if (!p.blockPosition().equals(floor) || !centered(p, floor)) {
                detail = "walking to the scaffold spot";
                var movement = walker.tick(p, Vec3.atBottomCenterOf(floor), 0.15);
                if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
                walker.stop(p);
                return again(p, "cannot reach the scaffold spot");
            }
            walker.stop(p);
            // A jump with walking momentum drifts off the post: stand still first.
            if (!settled(p)) return Outcome.RUNNING;
            String name = raiser(p);
            if (name == null) return fail("need cobblestone or dirt for the scaffold");
            detail = "raising the scaffold";
            child = new Place(tasks.claims(), name, target).raiseSpan();
            return Outcome.RUNNING;
        }
        if (step.kind() == Kind.LOWER) {
            detail = "taking down the scaffold";
            child = BlockCut.under(target);
            return Outcome.RUNNING;
        }
        if (stance(p, step)) {
            if (step.high()) return again(p, "left the scaffold");
            var walking = front(p);
            if (walking != null) return walking;
        }
        walker.stop(p);
        started = true;
        var face = switch (step.face()) {
            case UP -> Direction.UP;
            case ALONG -> horizontal(site.ux(), site.uz());
            case BACK -> horizontal(-site.ux(), -site.uz());
        };
        switch (step.kind()) {
            case DIG -> {
                detail = "opening the ground for the frame";
                child = new BlockCut(target, Vec3.atCenterOf(target).add(0, 0.499, 0));
            }
            case OBSIDIAN -> {
                detail = "placing obsidian " + (stepIndex) + " of the frame";
                child = new FacePlace(OBSIDIAN, target, support, face);
            }
            case FILLER -> {
                detail = "placing a corner block";
                child = new FacePlace(FacePlace.FILLER, target, support, face);
            }
            case LIGHT -> {
                return light(p, target, support);
            }
            default -> {
                return fail("unexpected step");
            }
        }
        return Outcome.RUNNING;
    }

    /** Null once standing in front of the frame. */
    private Outcome front(EntityPlayerMPFake p) {
        var feet = pos(site, PortalFrame.LOW_U, 1, PortalFrame.LOW_N);
        if (p.blockPosition().equals(feet)) return null;
        detail = "walking in front of the frame";
        var movement = walker.tick(p, Vec3.atBottomCenterOf(feet), 0.2);
        if (movement == Navigator.Result.WALKING || movement == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        walker.stop(p);
        // In plain view, but across water or a gap. Nothing is lost yet: look at the next place.
        if (!started && ++unreached > 1) {
            phase = Phase.SITE;
            return Outcome.RUNNING;
        }
        return again(p, "cannot stand in front of the frame");
    }

    private Outcome clear(EntityPlayerMPFake p, BlockPos old) {
        var walking = front(p);
        if (walking != null) return walking;
        walker.stop(p);
        if (RAISER_ITEMS.stream().noneMatch(item -> p.level().getBlockState(old).is(net.minecraft.world.level.block.Block.byItem(item))))
            return fail("something stands where the scaffold goes");
        var point = aimPoint(p, old);
        if (point == null) return again(p, "cannot see the old scaffold");
        detail = "clearing the old scaffold";
        clearing = true;
        child = new BlockCut(old, point);
        return Outcome.RUNNING;
    }

    private static Direction horizontal(int dx, int dz) {
        for (var side : Direction.Plane.HORIZONTAL) if (side.getStepX() == dx && side.getStepZ() == dz) return side;
        throw new IllegalArgumentException("Not a horizontal step");
    }

    private Outcome light(EntityPlayerMPFake p, BlockPos fire, BlockPos support) {
        int slot = slot(p, Items.FLINT_AND_STEEL);
        if (slot < 0 || !Craft.select(p, slot)) return fail("lost the flint and steel");
        var hit = FacePlace.aimFace(p, support, Direction.UP);
        if (hit == null || !p.level().getBlockState(fire).isAir())
            return again(p, "cannot strike inside the frame");
        UseBlock.click(p, hit);
        if (!lit(p)) return again(p, "the frame did not light");
        Olympus.LOG.info("event=nether_portal stage=lit agent={} portal={}", p.getScoreboardName(), fire.toShortString());
        stepIndex++;
        return Outcome.RUNNING;
    }

    private boolean lit(EntityPlayerMPFake p) {
        for (var cell : PortalFrame.interior()) {
            if (!p.level().getBlockState(pos(site, cell[0], cell[1], cell[2])).is(Blocks.NETHER_PORTAL)) return false;
        }
        return true;
    }

    private Outcome finish(EntityPlayerMPFake p) {
        if (!lit(p)) return fail("the portal went out");
        phase = Phase.DONE;
        Portals.saw(tasks.portals, p, PortalBook.Kind.PORTAL, pos(site, 1, 1, 0), pos(site, PortalFrame.LOW_U, 1, PortalFrame.LOW_N));
        var corner = pos(site, 0, 0, 0);
        detail = "lit a Nether portal at " + pos(site, 1, 1, 0).toShortString();
        Olympus.LOG.info("event=nether_portal stage=done agent={} corner={} obsidian_left={}", p.getScoreboardName(),
                corner.toShortString(), count(p, Items.OBSIDIAN));
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    /** Pause anywhere except while poured water is out. The current step restarts from its stance. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        // Closing the grid gives back what lies in it, and the recipe starts again from the pack.
        if (child != null && !(child instanceof Craft && phase == Phase.CRAFT) && !child.yieldForRetreat(p)) return false;
        if (child != null) {
            child.stop(p);
            child = null;
        }
        walker.stop(p);
        edge.stop(p);
        fetching = null;
        if (phase == Phase.CAST) switch (cast) {
            case TRIM, RAISE, POUR -> cast = Cast.WALK;
            // The bucket is in hand and the water in front: one click takes it along. Otherwise it stays behind.
            case WAIT, SCOOP -> {
                cast = Cast.SCOOP;
                if (cast(p) == Outcome.FAILED) {
                    detail = "left the water behind";
                    cast = Cast.DRAIN;
                } else if (cast == Cast.SCOOP) cast = Cast.DRAIN;
            }
            default -> {}
        }
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        walker.stop(p);
    }
}
