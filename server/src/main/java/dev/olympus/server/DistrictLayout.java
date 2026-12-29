package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Construct bounded alternative work packages from the client's chart and verified door records. */
final class DistrictLayout {
    static final int UNKNOWN = -1000, WATER = -1001, HAZARD = -1002;
    interface Chart {
        int feet(int x, int z);
        /** Whether bare rock lies on top there, going by its colour on the map. */
        default boolean rock(int x, int z) { return false; }
        /** Where feet stand on the ground under a crown, if somebody of the crew has seen it from below. The map shows the leaves only. */
        default int under(int x, int z) { return UNKNOWN; }
    }

    /** Ground under a crown whose top block lies at this height, as {@link LandMap#under} knows it. */
    interface Under { int feet(int x, int z, int crown); }

    record Row(int group, String kind, BlockPos start, Direction direction, int length) {
        BlockPos end() { return start.relative(direction, length - 1); }
        BlockPos access() {
            return start.relative(kind.equals("bridge") ? direction.getOpposite() : direction.getClockWise());
        }
        boolean intersects(Row other, int margin) {
            return Math.min(start.getX(),end().getX()) <= Math.max(other.start.getX(),other.end().getX()) + margin
                    && Math.max(start.getX(),end().getX()) >= Math.min(other.start.getX(),other.end().getX()) - margin
                    && Math.min(start.getZ(),end().getZ()) <= Math.max(other.start.getZ(),other.end().getZ()) + margin
                    && Math.max(start.getZ(),end().getZ()) >= Math.min(other.start.getZ(),other.end().getZ()) - margin;
        }
        WorksPlan plan() { return WorksPlan.create(kind, length); }
    }


    private final Chart chart;
    final BlockPos origin;
    final List<Settlement.Building> homes;
    final List<Row> rows = new ArrayList<>();
    final String focus;
    private int group;
    private DistrictLayout(String focus, BlockPos origin, List<Settlement.Building> buildings, Chart chart) {
        this.origin = origin.immutable();
        this.focus = focus;
        this.chart = chart;
        this.homes = buildings.stream().filter(h -> h.doorX() != null && h.doorZ() != null && Math.abs(origin.getY() - h.y()) <= 24
                && center(h).distSqr(origin) <= 88 * 88).sorted(Comparator.comparingDouble(h -> center(h).distSqr(origin))).limit(32).toList();
    }

    static BlockPos center(Settlement.Building h) { return new BlockPos(h.x()+h.width()/2, h.y(), h.z()+h.depth()/2); }
    private static Direction out(Settlement.Building h) {
        return h.doorX() == h.x() ? Direction.WEST : h.doorX() == h.x()+h.width()-1 ? Direction.EAST
                : h.doorZ() == h.z() ? Direction.NORTH : Direction.SOUTH;
    }
    private static BlockPos apron(Settlement.Building h) {
        return new BlockPos(h.doorX(),h.y(),h.doorZ()).relative(out(h), 2);
    }

    static DistrictLayout survey(String focus, BlockPos here, Direction facing, List<Settlement.Building> homes, Chart chart) {
        var plan = new DistrictLayout(focus, here, homes, chart);
        if (focus.equals("bridge")) {
            int length = 0;
            for (; length <= 12; length++) {
                var at = here.relative(facing, length+1);
                int y = chart.feet(at.getX(), at.getZ());
                if (y == UNKNOWN || y == HAZARD || y > here.getY()) break;
                if (y == here.getY()) {
                    if (length > 0) plan.add(List.of(new Row(0,"bridge",here.relative(facing),facing,length)));
                    break;
                }
            }
            if (plan.rows.isEmpty()) throw new IllegalArgumentException("Stand on the edge facing a mapped gap with a level far bank within 12 gap blocks.");
            for (var bank : List.of(here,here.relative(facing,length+1))) {
                var shoulder = bank.relative(facing.getClockWise(),2);
                if (chart.feet(shoulder.getX(),shoulder.getZ()) == bank.getY())
                    plan.add(List.of(new Row(plan.group,"lamps",shoulder,facing,1)));
            }
            return plan;
        }
        if (plan.homes.isEmpty()) throw new IllegalArgumentException("I need a finished house with a known doorway nearby.");
        if (focus.equals("detail") && center(plan.homes.getFirst()).distSqr(here) > 16*16)
            throw new IllegalArgumentException("Move beside the house you want to decorate.");
        boolean town = focus.equals("town");
        if (!focus.equals("detail") && !town && plan.homes.size() < 2)
            throw new IllegalArgumentException("I need two completed buildings nearby to plan that.");
        if (focus.equals("path") || town) {
            int count = town ? Math.min(6,plan.homes.size()) : 2;
            for (int i = 1; i < count; i++) {
                var b = apron(plan.homes.get(i));
                var a = plan.homes.subList(0,i).stream().map(DistrictLayout::apron).min(Comparator.comparingDouble(b::distSqr)).orElseThrow();
                if (!plan.path(a,b,true)) plan.path(a,b,false);
            }
        }
        if (focus.equals("wall") || town && plan.homes.size() > 1) plan.wall();
        if (focus.equals("path") && !plan.rows.isEmpty()) {
            for (var home : plan.homes.subList(0,2))
                plan.add(List.of(new Row(plan.group,"lamps",apron(home).relative(out(home).getClockWise(),2),out(home),1)));
        }
        if (focus.equals("detail") || town) {
            for (var h : plan.homes.subList(0,town ? Math.min(6,plan.homes.size()) : 1)) plan.details(h);
        }
        if (plan.rows.isEmpty()) throw new IllegalArgumentException("I couldn't trace a clear route on the map. Scout the approaches or choose closer buildings.");
        return plan;
    }

    private void details(Settlement.Building h) {
        var door = apron(h);
        var across = out(h).getCounterClockWise();
        // Leave the second tile out for the street and the builders' work lane.
        add(List.of(new Row(group,"porch",door.relative(out(h).getOpposite()).relative(across,-2),across,5)));
        for (int sign : new int[]{-1,1}) {
            var p = door.relative(across,sign*3).relative(out(h));
            add(List.of(new Row(group,"lamps",p,across,1)));
            add(List.of(new Row(group,sign < 0 ? "bench" : "garden",p.relative(out(h),2),out(h),3)));
        }
    }

    private boolean path(BlockPos a, BlockPos b, boolean xFirst) {
        var corner = new BlockPos(xFirst ? b.getX() : a.getX(), a.getY(), xFirst ? a.getZ() : b.getZ());
        var proposed = new ArrayList<Row>();
        return run(proposed,"road",a,corner,false) && run(proposed,"road",corner,b,true) && add(proposed);
    }

    private void wall() {
        int x0 = homes.stream().mapToInt(Settlement.Building::x).min().orElseThrow()-5;
        int x1 = homes.stream().mapToInt(h -> h.x()+h.width()).max().orElseThrow()+4;
        int z0 = homes.stream().mapToInt(Settlement.Building::z).min().orElseThrow()-5;
        int z1 = homes.stream().mapToInt(h -> h.z()+h.depth()).max().orElseThrow()+4;
        int gate = (x0 + x1) >> 1, y = homes.getFirst().y();
        var proposed = new ArrayList<Row>();
        // Walk on the interior. Leave a three-block gate at the south end of the main street.
        var corners = List.of(new BlockPos(gate-2,y,z1), new BlockPos(x0,y,z1), new BlockPos(x0,y,z0),
                new BlockPos(x1,y,z0), new BlockPos(x1,y,z1), new BlockPos(gate+2,y,z1));
        for (int i=1; i<corners.size(); i++)
            if (!run(proposed,"wall",corners.get(i-1),corners.get(i),i==corners.size()-1)) return;
        if (add(proposed)) {
            for (int sign : new int[]{-1,1})
                add(List.of(new Row(group,"lamps",new BlockPos(gate+sign*2,y,z1+2),Direction.SOUTH,1)));
        }
    }

    private boolean streetAt(BlockPos p) {
        var tile = new Row(group,"road",p,Direction.NORTH,1);
        return rows.stream().anyMatch(row -> row.kind.equals("road") && row.intersects(tile,0));
    }

    private boolean run(List<Row> target, String kind, BlockPos a, BlockPos b, boolean includeLast) {
        var d = a.getX() != b.getX() ? a.getX() < b.getX() ? Direction.EAST : Direction.WEST
                : a.getZ() < b.getZ() ? Direction.SOUTH : Direction.NORTH;
        int n = Math.abs(a.getX()-b.getX()) + Math.abs(a.getZ()-b.getZ()) + (includeLast ? 1 : 0);
        for (int i=0; i<n;) {
            var p = a.relative(d,i);
            // A new branch shares the junction with an existing street. Never assign its tile twice.
            if (kind.equals("road") && streetAt(p)) { i++; continue; }
            int y = chart.feet(p.getX(),p.getZ());
            if (y == HAZARD || y == WATER) return false;
            if (y == UNKNOWN) y = a.getY();
            if (Math.abs(y-origin.getY()) > 32) return false;
            int end = i + 1;
            while (end < n && end-i < 12) {
                var next = a.relative(d,end);
                if (kind.equals("road") && streetAt(next)) break;
                int step = chart.feet(next.getX(),next.getZ());
                if (step != UNKNOWN && step != y) break;
                end++;
            }
            target.add(new Row(group,kind,new BlockPos(p.getX(),y,p.getZ()),d,end-i));
            if (target.size()>64) return false;
            i = end;
        }
        return true;
    }

    private boolean add(List<Row> proposed) {
        if (proposed.isEmpty() || group >= 32 || rows.size()+proposed.size() > 64) return false;
        for (var row : proposed) {
            for (var end : List.of(row.start(),row.end())) {
                if (Math.abs(end.getX() - origin.getX()) > 96 || Math.abs(end.getZ() - origin.getZ()) > 96) return false;
            }
            for (var h : homes) {
                if (Math.max(row.start.getX(),row.end().getX()) >= h.x()
                        && Math.min(row.start.getX(),row.end().getX()) < h.x()+h.width()
                        && Math.max(row.start.getZ(),row.end().getZ()) >= h.z()
                        && Math.min(row.start.getZ(),row.end().getZ()) < h.z()+h.depth()) return false;
            }
            if (rows.stream().anyMatch(prior -> row.intersects(prior,0))) return false;
        }
        rows.addAll(proposed);
        group++;
        return true;
    }
}
