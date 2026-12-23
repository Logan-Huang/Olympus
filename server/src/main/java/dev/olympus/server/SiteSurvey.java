package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Compare observed ground from a few nearby vantage points before choosing the work yard. */
final class SiteSurvey implements Skill {
    private BuildLayout layout;
    private final List<BuildLayout> orientations = new ArrayList<>();
    private final List<Blueprint.Block> footings = new ArrayList<>();
    private final List<Grade.Change> changes = new ArrayList<>();
    private final GroundPlan terrainPlan;
    private final SiteNotes notes;
    private final Map<NavigationRoute.Cell, SiteNotes.Observation> samples = new HashMap<>();
    private BlockPos bestOrigin;
    private BuildLayout bestLayout;
    private GroundPlan.Plan best;
    private record Site(BlockPos origin, GroundPlan.Plan ground, int shift, int cost) {}
    // Keep only close alternatives with this entrance orientation. No second scan or chunk load.
    private final List<Site> nearby = new ArrayList<>();
    private GroundPlan.Option runnerUp;
    private int nextCost = Integer.MAX_VALUE;
    private int bestShift;
    private int compared;
    private int feasible;
    private boolean retryHeight;
    private int alternate;
    private final int width;
    private final int footprint;
    private final int inset;
    private int blocked;
    private int uneven;
    private int roof;
    private int protectedSpace;
    private int gradeLimit;
    private int spacing;
    private int bestCoverage, lastReport;
    private final List<BuildLayout.Point> anchors = new ArrayList<>();
    private final Map<NavigationRoute.Cell, NavigationRoute.Surface> observed = new HashMap<>();
    private final Scout scout;
    private final int deadline;
    private final Survey sight = new Survey();
    private BlockPos start;
    private BlockPos origin;
    private int candidate;
    private int index;
    private int trips;
    private int ticks;
    private TerraceGuide terrace;
    private int measured;

    void prioritize(TerraceGuide terrace) { this.terrace = terrace; }

    /** Chart the whole proposed clearing, including far corners a rejected
     * first row would normally leave unobserved. Scouts share only actual
     * sightings. The normal survey must still validate the entire plot. */
    private boolean chart(EntityPlayerMPFake p) {
        if (terrace == null || !p.onGround()) return false;
        var center = terrace.lead();
        int width = terrace.spanX() + 2;
        int length = terrace.spanZ() + 2;
        if (measured >= width * length) return false;
        var terrain = NavigationTerrain.site(p);
        for (int count = 0; count < 4 && measured < width * length; count++, measured++) {
            var cell = new NavigationRoute.Cell(center.x() + measured % width - width/2,
                    center.z() + measured / width - length/2);
            notes.measure(p, terrain, cell, layout.local().surveyTop());
        }
        return true;
    }

    private void prioritizeOpening() {
        var lead = terrace.lead();
        int x = start.getX() - lead.x(), z = start.getZ() - lead.z();
        int middle = (layout.local().depth() + 3) / 2 - 3;
        for (int i = 0; i < orientations.size(); i++) {
            var anchor = new BuildLayout.Point(layout.center() + x, middle + z);
            if (anchors.remove(anchor)) anchors.addFirst(anchor);
            int before = x;
            x = z;
            z = -before;
        }
    }

    private final Townscape neighborhood;
    private int bestCost = Integer.MAX_VALUE;
    private int chooseBy;

    SiteSurvey(BuildLayout layout, Townscape neighborhood, SiteNotes notes) {
        this.notes = notes;
        this.terrainPlan = new GroundPlan(layout.local());
        this.neighborhood = neighborhood;
        this.layout = layout;
        // A shelter also needs an open work yard. Reuse the failed scan's visible
        // ground to steer the next walk away from dense trees and narrow banks.
        this.scout = Scout.clearing(observed);
        this.deadline = wideSearch() ? 2400 : 1200;
        orientations.add(layout);
        if (layout.plan().automatic()) {
            for (int angle = 1; angle < 4; angle++) {
                orientations.add(new BuildLayout(layout.plan().rotate(angle), false));
            }
        }
        width = layout.local().width();
        int depth = layout.local().depth();
        inset = layout.local().galleries() && !layout.local().lodge() ? layout.center() - 2 : 0;
        footprint = (depth + 3) * width - 2 * inset;
        anchors.add(new BuildLayout.Point(layout.center(), layout.house() ? -1 : -4));
        for (int dx = -7; dx <= 7; ++dx) {
            for (int dz = -8; dz <= 8; ++dz) {
                var point = new BuildLayout.Point(layout.center() + dx, dz);
                if (!anchors.getFirst().equals(point)) anchors.add(point);
            }
        }
        // Price the four small moves before looking farther away. A short shift can spare
        // a whole row of cuts while keeping all three builders in reach of their yard.
        var initial = anchors.getFirst();
        anchors.subList(1, anchors.size()).sort(Comparator.comparingDouble(point -> {
            int shift = Math.abs(point.x() - initial.x()) + Math.abs(point.z() - initial.z());
            if (shift == 1) return -1;
            return Math.hypot(point.x() - layout.local().width() * 0.5, point.z() - depth * 0.5);
        }));
    }

    private boolean wideSearch() { return !layout.house() || layout.local().galleries(); }

    static BlockPos at(BlockPos origin, BuildLayout layout, int x, int y, int z) {
        var p = layout.point(x, z);
        return origin.offset(p.x(), y, p.z());
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (bestOrigin != null && !start.equals(player.blockPosition())) {
            // A nudge invalidates the view, including a result waiting for the comparison window.
            start = bestOrigin = null;
            candidate = 0;
        }
        if (++ticks > deadline && bestOrigin == null) return Outcome.FAILED;
        if (chart(player)) return Outcome.RUNNING;
        if (bestOrigin != null && ticks >= chooseBy) candidate = choices();
        if (candidate == choices()) {
            if (bestOrigin != null && start.equals(player.blockPosition())) {
                origin = bestOrigin;
                layout = bestLayout;
                return commit();
            }
            if (trips == (wideSearch() ? 10 : 5)) return Outcome.FAILED;
            var move = scout.tick(player, sight);
            if (move == Outcome.FAILED) return Outcome.FAILED;
            if (move == Outcome.SUCCESS) {
                trips++;
                candidate = 0;
                start = null;
            }
            return Outcome.RUNNING;
        }
        if (!player.onGround()) return Outcome.RUNNING;
        if (start == null || !start.equals(player.blockPosition())) {
            start = player.blockPosition().immutable();
            bestOrigin = null;
            bestCost = Integer.MAX_VALUE;
            best = null;
            nearby.clear();
            runnerUp = null;
            nextCost = Integer.MAX_VALUE;
            retryHeight = false;
            feasible = 0;
            observed.clear();
            samples.clear();
            candidate = index = 0;
            // The comparison window may close before the default spiral
            // reaches the opposite threshold. Reorder only normal candidates.
            if (neighborhood.established() && layout.plan().automatic() && layout.local().galleries()) {
                var court = neighborhood.courtAnchor(start.getX(), start.getZ(), layout.center());
                if (anchors.remove(court)) anchors.addFirst(court);
            }
            if (terrace != null && trips == 0) prioritizeOpening();
        }
        var terrain = layout.house() ? NavigationTerrain.site(player) : NavigationTerrain.grade(player);
        // One observation may rule out several overlapping locations. Bound both lookups and rays.
        // Reuse the same four new observations. On a large house most comparisons
        // only touch cached cells, especially after the crew's first pass.
        int comparisons = layout.house() && neighborhood.focused() ? 96 : 32;
        for (int choices = 0, rays = 0; choices < comparisons && rays < 4 && candidate < choices(); ++choices) {
            if (index == 0) {
                terrainPlan.reset();
                layout = orientations.get(candidate % orientations.size());
                var local = anchors.get(candidate / orientations.size());
                var anchor = layout.point(local.x(), local.z());
                origin = start.offset(-anchor.x(), 0, -anchor.z());
                if (retryHeight) origin = origin.atY(alternate);
                else alternate = Integer.MIN_VALUE;
                compared++;
                if (!neighborhood.nearStreet(origin.getX(), origin.getZ(), layout.plan().width(), layout.plan().depth())) {
                    spacing++;
                    advance();
                    continue;
                }
            }
            int slot = Clearing.slot(index, width, inset);
            int localX = index < footprint ? slot % width : layout.center() + (index == footprint ? -2 : 2);
            int localZ = index < footprint ? slot / width - 3 : -3;
            var position = at(origin, layout, localX, 0, localZ);
            var cell = new NavigationRoute.Cell(position.getX(), position.getZ());
            var floor = observed.get(cell);
            if (floor == null) {
                if (layout.house()) {
                    var sample = notes.measure(player, terrain, cell, layout.local().surveyTop());
                    samples.put(cell, sample);
                    floor = sample.floor();
                } else {
                    floor = terrain.at(cell);
                    if (floor.usable() && terrain.leaves(cell)) floor = NavigationRoute.Surface.UNKNOWN;
                }
                observed.put(cell, floor);
                rays++;
            }
            if (index == 0 && !retryHeight && floor.usable() && (layout.house() || layout.exact())) {
                origin = origin.atY((int) Math.round(floor.y()));
                position = position.atY(origin.getY());
            }
            // If the corner is an outlier, also try the elevation of the adjoining terrace.
            double rise = floor.y() - position.getY();
            boolean footprintCell = slot >= 3 * width && index < footprint;
            // A paid timber footing extends the receipt. Never append blocks to an exact import.
            boolean low = layout.house() && !layout.exact() && footprintCell && floor.usable() && rise == -1;
            // Exactness fixes the palette and orientation. A site may still be prepared.
            boolean grade = floor.usable() && (rise == -1 ||
                    rise >= 1 && rise <= GroundPlan.MAX_RISE && rise == Math.rint(rise));
            if (grade) {
                if (!retryHeight && alternate == Integer.MIN_VALUE) alternate = (int) floor.y();
                if (layout.house()) grade = samples.get(cell).soil();
                else {
                    BlockPos support = rise > 0 ? position.above((int) rise - 1) : position.below(2);
                    var surfacePoint = net.minecraft.world.phys.Vec3.atCenterOf(support).add(0, 0.49, 0);
                    rays++;
                    grade = Sight.hits(Sight.ray(player, surfacePoint), support)
                            && Excavate.soil(player.level().getBlockState(support));
                }
            }
            boolean suitable = floor.usable() && floor.jumpClear() && (Math.abs(rise) < 0.001 || low || grade);
            if (!suitable) {
                if (!floor.usable()) blocked++;
                else if (!floor.jumpClear()) roof++;
                else uneven++;
            }
            if (suitable && layout.house() && footprintCell) {
                // Compare actual world heights. A footing raises the proposed deck one
                // block above the observed ground and consumes one block of headroom.
                suitable = samples.get(cell).clearance() + rise >= layout.local().surveyTop() + (layout.local().lodge() ? 2 : 1);
                if (!suitable) roof++;
            }
            for (int height = low || grade ? -2 : -1; suitable && height <= layout.local().surveyTop(); height++) {
                suitable = Protection.permits(player, position.above(height));
                if (!suitable) protectedSpace++;
            }
            if (suitable && (grade || low)) {
                suitable = rise > 0 ? terrainPlan.cut(localX, localZ, (int) rise) : terrainPlan.dip(localX, localZ, low, grade);
                if (!suitable) gradeLimit++;
            }
            if (suitable) {
                // Don't charge twice for a station pad already checked in the front row.
                index++;
                if (index == footprint && layout.center() >= 2) index++;
                if (index == footprint + 1 && layout.center() + 2 < width) index++;
                if (index < footprint + 2) continue;
                if (evaluate(player)) return commit();
            }
            advance();
        }
        return Outcome.RUNNING;
    }

    private void advance() {
        bestCoverage = Math.max(bestCoverage, Math.min(footprint, index));
        if (retryHeight || alternate == Integer.MIN_VALUE) {
            candidate++;
            retryHeight = false;
        } else retryHeight = true;
        index = 0;
        origin = null;
    }

    private boolean evaluate(EntityPlayerMPFake player) {
        boolean district = neighborhood.established() || neighborhood.focused();
        int town = district ? neighborhood.score(origin.getX(), origin.getY(), origin.getZ(), layout.plan(), 0, 0) : 0;
        if (town == Townscape.REJECT) { spacing++; return false; }
        int dirt = 0, boards = 0;
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (!stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(net.minecraft.world.item.Items.DIRT)) dirt += stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) boards += stack.getCount();
        }
        var trial = terrainPlan.best(dirt, boards, width, layout.local().depth());
        if (trial == null) { gradeLimit++; return false; }
        feasible++;
        int shift = start.distManhattan(at(origin, layout, layout.center(), 0, layout.house() ? -1 : -4));
        int cost = GroundPlan.rank(trial.choice(), shift, town, district);
        if (layout.house() && !layout.exact()) {
            if (cost < bestCost && layout != bestLayout) nearby.clear();
            if (layout == bestLayout || cost < bestCost) {
                var site = new Site(origin, trial, shift, cost);
                if (!nearby.contains(site)) {
                    nearby.add(site);
                    nearby.sort(Comparator.comparingInt(Site::cost));
                    if (nearby.size() > 8) nearby.removeLast();
                }
            }
        }
        if (cost < bestCost) {
            if (best == null) chooseBy = Math.min(deadline, ticks + (district ? 160 : trial.choice().cost() <= 12 ? 12 : 55));
            else {
                runnerUp = best.choice();
                nextCost = bestCost;
            }
            bestOrigin = origin;
            bestLayout = layout;
            bestCost = cost;
            bestShift = shift;
            best = trial;
        } else if (cost < nextCost) {
            runnerUp = trial.choice();
            nextCost = cost;
        }
        return bestCost == 0 || !district && bestShift == 1 && best.tiles().isEmpty()
                && feasible > 1 && bestCost < nextCost;
    }

    private Outcome commit() {
        footings.clear();
        changes.clear();
        origin = bestOrigin;
        layout = bestLayout;
        String door = layout.local().door().item();
        String planks = door.substring(0, door.length() - 5) + "_planks";
        for (var tile : best.tiles()) {
            if (tile.action().equals("timber")) {
                footings.add(layout.world(new Blueprint.Block(tile.x(), -1, tile.z(), planks, Blueprint.Role.FOUNDATION)));
            } else {
                for (int h = tile.height() - 1; h >= 0; h--) {
                    changes.add(new Grade.Change(at(origin, layout, tile.x(), h, tile.z()), tile.action().equals("cut")));
                }
            }
        }
        return Outcome.SUCCESS;
    }

    private List<Site> options() {
        var plots = new ArrayList<Site>();
        plots.add(new Site(bestOrigin, best, bestShift, bestCost));
        var other = best.otherSplit();
        if (other != null) plots.add(new Site(bestOrigin, other, bestShift, bestCost));
        for (var site : nearby) {
            var delta = site.origin().subtract(bestOrigin);
            if (site.origin().equals(bestOrigin) || Math.abs(delta.getY()) > 1 ||
                    Math.abs(delta.getX()) + Math.abs(delta.getZ()) > 2 || site.cost() > bestCost + 24) continue;
            plots.add(site);
            if (plots.size() == 4) break;
        }
        return plots;
    }

    List<SiteReview.Plot> plots() {
        return options().stream().map(site -> {
            var delta = site.origin().subtract(bestOrigin);
            return SiteReview.plot(width, layout.local().depth(), inset, delta.getX(), delta.getY(), delta.getZ(), site.ground());
        }).toList();
    }

    boolean choose(int plot, String newStyle, String wood) {
        return choose(plot, newStyle, wood, null);
    }

    boolean choose(int plot, String newStyle, String wood, Protocol.Finish finish) {
        var choices = options();
        if (plot < 0 || plot >= choices.size() || !layout.house() || layout.exact()) return false;
        var site = choices.get(plot);
        var plan = site.ground();
        if (newStyle != null) {
            int turns = List.of("north", "east", "south", "west").indexOf(decision().facing());
            var shell = SandHouse.shell(layout.local());
            if (shell != null && (finish != null || !SandHouse.STYLES.contains(newStyle))) return false;
            var design = shell == null ? Blueprint.cottage(newStyle, width, layout.local().depth(), wood, turns)
                    : SandHouse.plan(newStyle, shell, wood, turns);
            // A style vote may change the silhouette. Preserve the commissioned timber palette.
            if (StudioHouses.STYLES.contains(newStyle) && layout.local().blocks().stream()
                    .noneMatch(b -> HouseEnvelope.family(b.item(), "_planks") && !b.item().equals(wood + "_planks")))
                design = StudioHouses.local(design, wood);
            if (StudioHouses.STYLES.contains(newStyle) && layout.local().blocks().stream()
                    .noneMatch(b -> StudioMasonry.finish(b.item()))) {
                if (finish != null) return false;
                design = StudioHouses.timber(design);
            }
            var next = new BuildLayout(StudioHouses.finish(design, finish), false);
            if (!next.supported() || next.center() != layout.center()
                    || next.local().surveyTop() > layout.local().surveyTop()
                    || next.local().galleries() != layout.local().galleries()) return false;
            plan = plan.fit(next.local());
            if (plan == null) return false;
            bestLayout = next;
        }
        bestOrigin = site.origin();
        best = plan;
        bestShift = site.shift();
        commit();
        return true;
    }

    boolean stillHere(EntityPlayerMPFake player) { return player.blockPosition().equals(start); }

    GroundPlan.Decision decision() {
        var door = layout.plan().door();
        String facing = door.z() == 0 ? "north" : door.x() == 0 ? "west" :
                door.z() == layout.plan().depth() - 1 ? "south" : "east";
        return new GroundPlan.Decision(best.choice(), best.tiles(), compared, feasible, facing,
                width, layout.local().depth(), layout.center(), bestShift, neighborhood.established(),
                best.alternative() != null ? best.alternative() : runnerUp, best.overlap(), best.planned());
    }

    List<Grade.Change> changes() { return List.copyOf(changes); }
    BlockPos origin() { return origin; }
    Blueprint plan() { return layout.house() ? layout.plan().onFootings(footings) : layout.plan(); }
    private int choices() { return anchors.size() * orientations.size(); }

    String activity() {
        return compared + " sites checked · " + (trips + 1) + (trips == 0 ? " viewpoint" : " viewpoints");
    }

    private String constraint() {
        int max = Math.max(Math.max(blocked, uneven), Math.max(roof, Math.max(protectedSpace, Math.max(gradeLimit, spacing))));
        if (max == 0) return "no clear approach";
        if (max == blocked) return "ground blocked or out of sight";
        if (max == uneven) return "ground too uneven";
        if (max == roof) return "insufficient headroom";
        if (max == protectedSpace) return "outside permitted area";
        if (max == gradeLimit) return "too many cuts or supports";
        return "too close to or far from town";
    }

    private void report(EntityPlayerMPFake player) {
        if (!neighborhood.established() || compared == lastReport) return;
        lastReport = compared;
        Olympus.LOG.info("event=plot_scan agent={} at={} viewed={} bestCells={}/{} blocked={} uneven={} "
                        + "headroom={} protected={} grade={} spacing={} feasible={}",
                player.getScoreboardName(), player.blockPosition().toShortString(), compared, bestCoverage,
                footprint, blocked, uneven, roof, protectedSpace, gradeLimit, spacing, feasible);
    }

    @Override public String detail() {
        return ticks > deadline || candidate == choices() ? "no safe site · " + constraint() + " · " + activity()
                : "comparing sites · " + compared + " checked, " + feasible + " feasible";
    }

    @Override public void stop(EntityPlayerMPFake player) {
        report(player);
        scout.stop(player);
    }
}
