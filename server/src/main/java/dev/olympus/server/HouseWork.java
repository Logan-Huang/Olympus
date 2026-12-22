package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/** Extra construction phases run in the existing exclusive builder order, with one physical action at a time. */
final class HouseWork extends JobSteps {
    private final Tasks tasks;
    private final BuildLayout layout;
    private final BlockPos origin;
    private final Consumer<Blueprint.Block> verified;
    private final List<Blueprint.Block> cells = new ArrayList<>();
    private final boolean roof;
    private final int step;
    private int fences;
    private int stairs;
    private int slabs;
    private java.util.Map<String, Integer> roofCost;
    private final java.util.Map<String, Integer> tiles = new java.util.TreeMap<>();
    private int ladders;
    private final java.util.ArrayDeque<FrameKit.Batch> exactCuts = new java.util.ArrayDeque<>();
    private boolean approached;
    private int index;
    private BlockPos stance;
    private Blueprint.Block pending;
    private boolean landing;
    private int descend;
    private BlockPos recoveryExit;
    private BlockPos sideLanding;
    private int landingRetries;
    private int approachRetries;
    private BlockPos alternateStance;

    HouseWork(Tasks tasks, BuildLayout layout, BlockPos origin, Consumer<Blueprint.Block> verified,
              int worker, HouseTimber timber, boolean roof) {
        this.tasks = tasks;
        this.layout = layout;
        this.origin = origin;
        this.verified = verified;
        this.roof = roof;
        step = worker == 1 ? -1 : 1;
        if (roof) {
            // Advance across one strip at a time. Keep the next strip open as a level working platform.
            cells.addAll(roofOrder(layout, worker));
        } else if (!layout.exact()) {
            if (timber.exact() != null) exactCuts.addAll(timber.exact().cuts());
            else {
                fences = timber.fences();
                stairs = timber.stairs();
                slabs = timber.slabs();
            }
            ladders = timber.ladders();
            if (worker != 0 && layout.upper(worker).stream().anyMatch(b -> GalleryRoof.tile(b.item())))
                roofCost = layout.cost(worker);
        }
        if (!roof && worker == 0) {
            // Fill from the yard toward the back so the previous row is a stable work platform.
            cells.addAll(layout.local().blocks().stream().filter(b -> b.y() == -1)
                    .sorted(Comparator.comparingInt(Blueprint.Block::z).thenComparingInt(Blueprint.Block::x)).toList());
        }
    }

    static HouseWork remainingRoof(Tasks tasks, BuildLayout layout, BlockPos origin, int side,
                                   BlockPos approach, java.util.Set<Blueprint.Block> remaining, Consumer<Blueprint.Block> verify) {
        if (!layout.exact()) throw new IllegalArgumentException("Recovery requires exact materials");
        var work = new HouseWork(tasks, layout, origin, verify, side, null, true);
        work.recoveryExit = approach;
        work.cells.removeIf(b -> !remaining.contains(layout.world(b)));
        if (work.cells.size() != remaining.size()) throw new IllegalArgumentException("Unsupported roof strip");
        return work;
    }

    /** Complete both supporting steps before climbing the central roof. Leave the wings open for descent. */
    static List<Blueprint.Block> roofOrder(BuildLayout layout, int worker) {
        if (EstateRoof.applies(layout)) return EstateRoof.order(layout, worker);
        int step = worker == 1 ? -1 : 1;
        boolean loft = layout.local().raised() && layout.local().blocks().stream()
                .anyMatch(b -> b.x() == layout.center() && b.z() == 0 && b.y() == 3 && b.role() == Blueprint.Role.WINDOW);
        return layout.upper(worker).stream()
                .sorted(Comparator.comparingInt((Blueprint.Block b) -> pass(layout, b))
                        .thenComparingInt(b -> b.x() * step * (deck(layout, b) ? -1 : 1))
                        .thenComparingInt(b -> deck(layout, b) || eave(layout, b) || loft && b.x() == layout.center()
                                ? -b.z() : layout.local().lodge() && b.x() == 7 && b.y() >= 5
                                ? Math.abs(4 - b.z()) : b.x() % 2 == 1 ? b.z() : -b.z())
                        .thenComparingInt(Blueprint.Block::y)).toList();
    }

    /** A resumed site never replays a verified placement at the same position. */
    void skipPlaced(java.util.Collection<Blueprint.Block> placed) {
        var taken = new java.util.HashSet<Long>();
        for (var b : placed) taken.add(BlockPos.asLong(b.x(), b.y(), b.z()));
        cells.removeIf(b -> {
            var w = layout.world(b);
            return taken.contains(BlockPos.asLong(w.x(), w.y(), w.z()));
        });
    }

    void resumeGallery(GalleryFrame frame, BlockPos exit) {
        if (!roof || !layout.local().galleries()) throw new IllegalStateException("Expected a gallery slope");
        recoveryExit = exit;
        cells.removeIf(frame::paid);
    }

    /** Every tile of this side is laid. Only the way down is left. */
    boolean laid() { return roof && index == cells.size(); }

    /** Climb down past the ladder that led up here. */
    void leaveBy(BlockPos exit) { recoveryExit = exit; }

    private static boolean eave(BuildLayout layout, Blueprint.Block b) {
        return layout.local().raised() && b.y() == 3 && (b.x() == 0 || b.x() == layout.local().width() - 1)
                && b.item().endsWith("_slab");
    }

    private static boolean deck(BuildLayout layout, Blueprint.Block b) {
        return layout.local().raised() && b.y() == 3 && !eave(layout, b);
    }

    private static int pass(BuildLayout layout, Blueprint.Block b) {
        if (eave(layout, b)) return 3;
        if (deck(layout, b)) return -1;
        if (!layout.local().lodge()) return 0;
        // A raised manor's ridge is three blocks above the deck. Build the
        // five-block-wide central course first. It becomes a walkable step to
        // reach the finials and ridge cap. Leave both valleys open for descent.
        if (Math.abs(b.x() - layout.center()) > (layout.local().raised() ? 2 : 3)) return 2;
        return b.y() >= 5 ? 1 : 0;
    }

    static int workingHeight(BuildLayout layout, Blueprint.Block block, int adjacent) {
        if (EstateRoof.applies(layout)) return EstateRoof.stance(layout, block, adjacent).y();
        if (pass(layout, block) == 1) return Math.abs(block.x() - layout.center()) == 2 ? 4 : 5;
        return layout.local().raised() && adjacent > 0 && adjacent < layout.local().width() - 1 ? 4 : 3;
    }

    @Override String name() {
        return !roof && cells.isEmpty() ? "crafting architectural details"
                : (roof ? "raising ridge " : "laying footings ") + index + "/" + cells.size();
    }

    @Override Skill next(EntityPlayerMPFake player) {
        if (landing) {
            landing = false;
            return new BuildRow.Settle();
        }
        if (roofCost != null) {
            // Both bids are known only after supply. Save unused boards for the next house.
            var bag = MenuActions.inventory(player);
            if (!layout.lockedWood()) {
                stairs = HouseTimber.recipes(roofCost, bag, "_stairs", 4);
                slabs = HouseTimber.recipes(roofCost, bag, "_slab", 6);
            }
            tiles.putAll(GalleryRoof.recipes(roofCost, bag));
            roofCost = null;
        }
        if (fences + stairs + slabs + ladders > 0 || !tiles.isEmpty() || !exactCuts.isEmpty()) {
            if (!approached) {
                approached = true;
                return new WorkYard(tasks, origin, layout, 0.28, true);
            }
            if (!tiles.isEmpty()) {
                var recipe = tiles.keySet().iterator().next();
                return tasks.craft(recipe, tiles.remove(recipe));
            }
            if (!exactCuts.isEmpty()) return tasks.craft(exactCuts.remove());
            if (stairs > 0) {
                var craft = tasks.craft("stairs", stairs);
                stairs = 0;
                return craft;
            }
            if (ladders > 0) {
                var craft = tasks.craft("ladder", ladders);
                ladders = 0;
                return craft;
            }
            if (fences > 0) {
                var craft = tasks.craft("fence", fences);
                fences = 0;
                return craft;
            }
            var craft = tasks.craft("slab", slabs);
            slabs = 0;
            return craft;
        }
        if (index == cells.size()) {
            if (roof && !cells.isEmpty()) {
                if (layout.local().tower()) {
                    // The open shaft separates this corner from the front edge. Circle the lookout
                    // on the completed deck and approach the lip from the side.
                    return switch (descend++) {
                        case 0 -> walk(5, 3, 5);
                        case 1 -> walk(1, 3, 5);
                        case 2 -> walk(1, 3, 0);
                        case 3 -> walk(5, 3, 0);
                        case 4 -> walk(5, 0, -1);
                        default -> null;
                    };
                }
                int edge = step < 0 ? 0 : layout.local().width() - 1;
                if (descend++ == 0) return walk(edge, 3, 0);
                // On a recovery trip the ladder occupies z=-1. Reuse the clear approach outside it.
                if (descend == 2) {
                    if (sideLanding != null) return new Walk(sideLanding, 0.28);
                    return recoveryExit == null ? walk(edge, 0, -1) : new Walk(recoveryExit, 0.28);
                }
            }
            return null;
        }
        var block = cells.get(index);
        int adjacent = block.x() + step;
        BlockPos vantage;
        if (roof && EstateRoof.applies(layout)) {
            var via = EstateRoof.landing(layout, block, player.getBlockY() - origin.getY());
            if (via != null) return walk(via.x(), via.y(), via.z());
            var feet = EstateRoof.stance(layout, block, adjacent);
            vantage = SiteSurvey.at(origin, layout, feet.x(), feet.y(), feet.z());
        } else {
            vantage = eave(layout, block) ? SiteSurvey.at(origin, layout, block.x(), 3, block.z() - 1)
                    : roof ? SiteSurvey.at(origin, layout, adjacent, workingHeight(layout, block, adjacent), block.z())
                    : SiteSurvey.at(origin, layout, block.x(), 0, block.z() - 1);
        }
        if (alternateStance != null) vantage = alternateStance;
        if (!vantage.equals(stance) && !canReachAlongStrip(player, block, vantage)) {
            stance = vantage;
            return new Walk(stance, 0.23);
        }
        var stock = MenuActions.inventory(player);
        boolean locked = layout.exact() || layout.lockedWood();
        String material = locked ? block.item() : HouseTimber.choose(block, stock);
        // A rescue craft can spend the last boards after the crew priced its kits.
        // Mill one log in the personal grid, then retry the same unpaid roof cell.
        if (roof && block.item().endsWith("_planks") && (material == null
                || stock.stream().noneMatch(s -> s.id().equals(material) && s.count() > 0))) {
            var cut = new FrameKit.Batch("planks", block.item(), 1, java.util.Map.of());
            if (CraftPlan.prepare("planks", 1, 2, cut.inputs(stock)).isPresent()) return tasks.craft(cut);
            if (!locked && CraftPlan.prepare("planks", 1, 2, stock).isPresent()) return tasks.craft("planks", 1);
        }
        if (material == null) return fail("missing boards for " + block.role());
        pending = layout.world(new Blueprint.Block(block.x(), block.y(), block.z(), material, block.role()));
        var target = origin.offset(pending.x(), pending.y(), pending.z());
        var placement = tasks.place(material, target).timber(false);
        if (material.endsWith("_stairs")) {
            placement.slope(Direction.getApproximateNearest(target.getX() - vantage.getX(), 0, target.getZ() - vantage.getZ()));
        }
        return placement;
    }

    /** Pay several reachable roof cells from a solid stance. Always walk to turns,
     * stairs and the end of a strip. Place rechecks the exact face before clicking. */
    private boolean canReachAlongStrip(EntityPlayerMPFake p, Blueprint.Block block, BlockPos next) {
        if (!roof || stance == null || index == 0 || index + 1 >= cells.size()
                || !layout.local().raised() || block.item().endsWith("_stairs") || eave(layout, block)
                || !p.onGround() || !stance.equals(p.blockPosition()) || next.getY() != stance.getY()
                || Math.abs(next.getX() - stance.getX()) + Math.abs(next.getZ() - stance.getZ()) > 2
                || p.getDeltaMovement().horizontalDistance() > 0.04) return false;
        var before = cells.get(index - 1);
        var after = cells.get(index + 1);
        if (before.x() != block.x() || after.x() != block.x() || before.y() != block.y()
                || after.y() != block.y() || before.z() + after.z() != 2 * block.z()) return false;
        var target = SiteSurvey.at(origin, layout, block.x(), block.y(), block.z());
        return Place.support(p, target, true) != null;
    }

    private Walk walk(int x, int y, int z) { return new Walk(SiteSurvey.at(origin, layout, x, y, z), 0.28); }

    /** A coworker or a newly placed fixture can close the surveyed landing.
     * Require a fresh view of a dry, clear landing and actually walk down to it. */
    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
        return new RoofExit().retry(p, failed);
    }

    // Keep the live landing check out of the planner's pure roof-order verification.
    private final class RoofExit {
        boolean retry(EntityPlayerMPFake p, Walk failed) {
            if (roof && index < cells.size() && stance != null && failed.obstructed()
                    && p.onGround() && Farm.ready(p) && approachRetries++ < 2) {
                var cell = cells.get(index);
                var at = SiteSurvey.at(origin, layout, cell.x(), cell.y(), cell.z());
                var here = p.blockPosition();
                // A corner can be occupied or covered by a branch. A visible
                // support is enough for an unoriented tile from the same deck.
                if (!cell.item().endsWith("_stairs") && here.getY() == stance.getY()
                        && !here.equals(at) && here.distSqr(stance) <= 9 && p.getDeltaMovement().horizontalDistance() < 0.04
                        && Place.support(p, at, true) != null) {
                    alternateStance = stance = here;
                    Olympus.LOG.info("event=roof_reach agent={} feet={} target={}",p.getScoreboardName(),
                            here.toShortString(),at.toShortString());
                    return true;
                }
                Olympus.LOG.info("event=roof_replan agent={} feet={} stance={} target={}",p.getScoreboardName(),
                        here.toShortString(),stance.toShortString(),at.toShortString());
                stance = null;
                return true;
            }
            if (!roof || index != cells.size() || descend != 2 || recoveryExit != null || layout.local().tower()
                    || !p.onGround() || !Farm.ready(p) || ++landingRetries > 2) return false;
            int edge = step < 0 ? 0 : layout.local().width()-1;
            var lip = SiteSurvey.at(origin, layout, edge, 3, 0);
            var here = p.blockPosition();
            var terrain = new NavigationTerrain(p, true);
            var start = terrain.at(new NavigationRoute.Cell(here.getX(),here.getZ()));
            if (!start.level(p.getY())) return false;
            if (here.getY() == origin.getY()
                    && Math.abs(here.getX() - lip.getX()) + Math.abs(here.getZ() - lip.getZ()) <= 2
                    && (here.getX() < origin.getX() || here.getZ() < origin.getZ()
                    || here.getX() >= origin.getX()+layout.plan().width() || here.getZ() >= origin.getZ()+layout.plan().depth())) {
                // A detour or crowding has already carried the worker to an exterior stance.
                Olympus.LOG.info("event=roof_exit agent={} landed={}",p.getScoreboardName(),here.toShortString());
                return true;
            }
            if (!here.equals(lip)) return false;
            var side = SiteSurvey.at(origin,layout,edge+step,0,0);
            var front = SiteSurvey.at(origin,layout,edge,0,-1);
            for (var at : List.of(side, front)) {
                if (at.equals(sideLanding)) continue;
                var landing = terrain.at(new NavigationRoute.Cell(at.getX(),at.getZ()));
                if (!landing.usable() || landing.y() != Math.rint(landing.y()) || landing.y() > p.getY() - 1
                        || !landing.reachableFrom(start, landing.y())) continue;
                var goal = at.atY((int)landing.y());
                if (!Protection.permits(p,goal)) continue;
                sideLanding = goal;
                descend = 1;
                Olympus.LOG.info("event=roof_exit agent={} landing={}",p.getScoreboardName(),goal.toShortString());
                return true;
            }
            return false;
        }
    }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        if (child instanceof Place) {
            verified.accept(pending);
            alternateStance = null;
            approachRetries = 0;
            landing = !player.onGround();
            index++;
        }
    }
}
