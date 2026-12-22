package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Door-relative ground floor furniture. Never spend an aisle cell or displace a recorded fixture. */
record Interior(BlockPos door, Direction inward, String entrance, List<Piece> pieces) {
    enum Kind { LIGHT, STOVE, BED, CHEST, BENCH, PANTRY, SHELF, BOOKCASE, FLOOR }

    record Piece(Kind kind, BlockPos at, BlockPos stance, Direction facing, String backing) {
        Piece(Kind kind, BlockPos at, BlockPos stance, Direction facing) { this(kind, at, stance, facing, null); }
        BlockPos head() { return kind == Kind.BED ? at.relative(facing) : at; }
    }

    BlockPos outside() { return door.relative(inward.getOpposite()); }

    /** Optional additions for a lived-in house. Keep the approved Studio
     * manifest intact. Both chests face the aisle and cannot join each other. */
    List<Piece> additions(ProjectJournal.Entry home) {
        if (!FurnitureStock.tallHome(home)) return List.of();
        var across = inward.getCounterClockWise();
        int width = inward.getStepX() == 0 ? home.width() : home.depth();
        // Wider floor plans have an inset front corner, mirrored on west editions.
        var aisle = door.relative(inward, width == 7 ? 2 : width == 11 ? 3 : 4);
        var bunk = door.relative(inward, width == 7 ? 3 : 2);
        var facing = spareTile(bunk.relative(across), home) ? across : across.getOpposite();
        return List.of(new Piece(Kind.CHEST, aisle.relative(across), aisle, across),
                        new Piece(Kind.CHEST, aisle.relative(across.getOpposite()), aisle, across.getOpposite()),
                        new Piece(Kind.BED, bunk.relative(facing), bunk, facing)).stream()
                .filter(p -> spareTile(p.at(), home) && spareTile(p.head(), home))
                .toList();
    }

    private boolean spareTile(BlockPos at, ProjectJournal.Entry home) {
        // A planned floor tile or a paid footing identifies the room. Keep
        // access to the fixture behind this tile, including a wall cabinet.
        if (pieces.stream().anyMatch(p -> p.kind() != Kind.FLOOR && (p.at().equals(at) || p.head().equals(at)
                || p.at().equals(at.above()) || p.stance().equals(at)
                || p.at().atY(at.getY()).equals(at.relative(p.facing()))))) return false;
        boolean tile = pieces.stream().anyMatch(p -> p.kind() == Kind.FLOOR && p.at().equals(at.below()));
        for (var b : home.cells()) {
            if (home.x() + b.x() != at.getX() || home.z() + b.z() != at.getZ()) continue;
            if (b.y() == 0 || b.y() == 1) return false;
            if (b.y() == -1) tile = true;
        }
        return tile;
    }

    /** One paid item per indoor fitting in the Studio manifest. Bed heads are part of the foot placement. */
    static java.util.Map<BlockPos, String> planned(ProjectJournal.Entry home) {
        if (!StudioMasonry.edition(home.name()) || !FurnitureStock.tallHome(home)) return java.util.Map.of();
        var room = from(home);
        var items = new java.util.LinkedHashMap<BlockPos, String>();
        var wood = StudioTimber.species(room.entrance());
        for (var piece : room.pieces()) {
            String item = switch (piece.kind()) {
                case STOVE -> "furnace";
                case BED -> "white_bed";
                case CHEST -> "chest";
                case BENCH -> "crafting_table";
                case PANTRY -> "barrel";
                case SHELF -> wood + "_slab";
                case BOOKCASE -> "bookshelf";
                case FLOOR, LIGHT -> null;
            };
            if (item != null) items.put(piece.at(), item);
        }
        return java.util.Map.copyOf(items);
    }

    /** A single alternate nightstand for a compact home with an occupied pantry chest. */
    Piece nightstand(ProjectJournal.Entry home) {
        if (!FurnitureStock.nightstand(home)) return null;
        var stance = door.relative(inward, 4);
        var across = inward.getCounterClockWise();
        var at = stance.relative(across);
        if (pieces.stream().noneMatch(p -> p.kind() == Kind.BED && p.at().equals(at.relative(inward)))
                || pieces.stream().anyMatch(p -> p.at().equals(at) || p.head().equals(at))
                || home.cells().stream().anyMatch(b -> b.x() + home.x() == at.getX()
                && b.z() + home.z() == at.getZ() && b.y() >= 0 && b.y() <= 1)) return null;
        return new Piece(Kind.CHEST, at, stance, across);
    }

    static Interior from(ProjectJournal.Entry home) {
        var entrance = home.cells().stream().filter(b -> b.role() == Blueprint.Role.DOOR).findFirst().orElseThrow();
        var door = new BlockPos(home.x() + entrance.x(), home.y(), home.z() + entrance.z());
        var inward = entrance.z() == 0 ? Direction.SOUTH : entrance.x() == home.width() - 1 ? Direction.WEST
                : entrance.z() == home.depth() - 1 ? Direction.NORTH : Direction.EAST;
        var across = inward.getCounterClockWise();
        int width = inward.getStepX() == 0 ? home.width() : home.depth();
        int depth = inward.getStepX() == 0 ? home.depth() : home.width();
        int rear = depth - 2;
        var pieces = new ArrayList<Piece>();
        boolean fitted = FurnitureStock.tallHome(home);
        var local = fitted ? new BuildLayout(Blueprint.receipt(home.width(), home.depth(), home.cells()), false).local() : null;
        var targets = fitted && StudioMasonry.edition(home.name()) && !StudioHouses.masonry(local).isEmpty()
                ? StudioFittings.parts(home.name(), width) : List.<StudioFittings.Part>of();
        class Layout {
            boolean free(BlockPos at) {
                return home.covers(at.getX(), at.getY(), at.getZ()) && home.cells().stream().noneMatch(b ->
                        b.x() + home.x() == at.getX() && b.z() + home.z() == at.getZ()
                                && (b.y() >= 0 && b.y() <= 1 || b.y() + home.y() == at.getY()));
            }
            boolean fullBlock(Blueprint.Block block) {
                return HouseEnvelope.family(block.item(), "_planks") || HouseEnvelope.log(block.item())
                        || StudioPalette.solid(block.item());
            }
            void put(Kind kind, int side, int row) {
                var stance = door.relative(inward, row);
                var at = stance.relative(across, side);
                var piece = new Piece(kind, at, stance, side < 0 ? across.getOpposite() : across);
                if (kind == Kind.STOVE && width == 7 && depth == 7) {
                    var wall = at.relative(piece.facing());
                    for (int index : home.verified()) {
                        var block = home.cells().get(index);
                        if (block.y() == 0 && home.x() + block.x() == wall.getX() && home.z() + block.z() == wall.getZ()
                                && fullBlock(block)) {
                            piece = new Piece(kind, at, stance, piece.facing(), block.item());
                            break;
                        }
                    }
                }
                if (row < 0 || free(at) && free(piece.head())) pieces.add(piece);
            }
            // Require a paid timber or masonry wall. The live placement rechecks
            // the actual supporting face and cannot replace a window.
            void wall(Kind kind, int side, int row, int height) {
                var stance = door.relative(inward, row);
                var facing = side < 0 ? across.getOpposite() : across;
                var at = stance.relative(across, side).above(height);
                var support = at.relative(facing);
                if (!free(at) || pieces.stream().anyMatch(piece -> piece.at().equals(at))) return;
                for (int index : home.verified()) {
                    var block = home.cells().get(index);
                    if (home.y() + block.y() == support.getY() && home.x() + block.x() == support.getX()
                            && home.z() + block.z() == support.getZ()
                            && fullBlock(block)) {
                        pieces.add(new Piece(kind, at, stance, facing, block.item()));
                        return;
                    }
                }
            }
            void furnish(StudioFittings.Part p) {
                var kind = switch (p.job()) {
                    case FURNACE -> Kind.STOVE;
                    case CHEST -> Kind.CHEST;
                    case BARREL -> Kind.PANTRY;
                    case BED -> Kind.BED;
                    case CRAFTING_TABLE -> Kind.BENCH;
                    case BOOKSHELF -> Kind.BOOKCASE;
                    case SHELF -> Kind.SHELF;
                    default -> null;
                };
                if (kind == null || p.across() == 0 || p.row() < 1 || p.row() > rear) return;
                if (p.height() == 2 && (kind == Kind.SHELF || kind == Kind.PANTRY))
                    wall(kind, p.across(), p.row(), p.height());
                else if (p.height() == 0 && kind != Kind.SHELF)
                    put(kind, p.across(), p.row());
            }
            void floor(int side, int row) {
                var center = door.relative(inward, row);
                var tile = center.relative(across, side);
                // Three tiles is the last comfortable floor reach from the middle aisle.
                var stance = side != 0 ? center.relative(across, side - Math.clamp(side, -3, 3))
                        : center.relative(inward, row == 1 ? 1 : -1);
                var facing = side != 0 ? (side < 0 ? across.getOpposite() : across)
                        : (row == 1 ? inward.getOpposite() : inward);
                if (!free(tile) || home.cells().stream().anyMatch(b -> b.y() == -1
                        && b.x() + home.x() == tile.getX() && b.z() + home.z() == tile.getZ())) return;
                pieces.add(new Piece(Kind.FLOOR, tile.below(), stance, facing));
            }
        }
        var layout = new Layout();
        if (!targets.isEmpty()) {
            for (var point : BuildLayout.studioFloor(local, targets)) layout.floor(point.x() - width / 2, point.z());
            // The bench behind a chest must be reached before its aisle-side neighbour.
            // Keep the generator's order for equally distant work.
            targets.stream().filter(p -> p.group().equals("furniture"))
                    .sorted(Comparator.comparingInt(StudioFittings.Part::row).reversed()
                            .thenComparingInt(p -> -Math.abs(p.across()))).forEach(layout::furnish);
            if (FurnitureStock.needsLight(home)) {
                int before = pieces.size();
                for (int row = rear - 1; row > 0 && pieces.size() == before; row--)
                    layout.wall(Kind.LIGHT, -Math.min(4, width / 2 - (width == 11 ? 2 : 1)), row, 2);
            }
            return new Interior(door, inward, entrance.item(), List.copyOf(pieces));
        }
        if (width == 3 && depth >= 4) {
            // A lit 3x4 has only one empty floor tile. Keep its light and leave the player a way out.
            var back = door.relative(inward, rear);
            if (layout.free(back)) pieces.add(new Piece(Kind.STOVE, back, door.relative(inward), inward));
            else layout.put(Kind.STOVE, -1, -1);
            layout.put(Kind.PANTRY, 1, -1);
        } else if (width >= 5 && depth >= 5) {
            int span = Math.min(4, width == 11 ? 3 : width / 2 - 1);
            if (FurnitureStock.needsLight(home)) {
                // Mount on the paid side-wall beam above the pantry. Keep the aisle, chest lid
                // and both halves of the bed clear, even in a completed room.
                layout.wall(Kind.LIGHT, -span, rear - 1, 2);
            }
            layout.put(Kind.STOVE, -span, rear);
            if (fitted && width >= 11) layout.put(Kind.BENCH, -span + 1, rear);
            // An aisle-facing single chest leaves the bed and its access tile free.
            // A narrow timber frame has one storage bay, so it gets a chest instead of a barrel.
            if (span == 1) layout.put(Kind.CHEST, -1, rear - 1);
            else {
                layout.put(Kind.CHEST, -1, rear);
                layout.put(Kind.PANTRY, -span, rear - 1);
            }
            if (span >= 2) {
                layout.put(Kind.BED, span - 1, rear);
                if (fitted) {
                    // The compact home has a single wall kitchen. The wider
                    // hall turns the counter around its back corner.
                    if (width == 7) layout.put(Kind.BENCH, -span, rear - 2);
                    layout.wall(Kind.PANTRY, -span, rear, 2);
                    layout.wall(Kind.SHELF, span, rear - 1, 2);
                    layout.wall(Kind.SHELF, span, rear, 2);
                    if (width == 7) {
                        layout.wall(Kind.SHELF, -span, rear - 2, 2);
                        layout.wall(Kind.SHELF, -span, rear - 3, 0);
                    }
                    layout.put(Kind.BOOKCASE, span, rear - 1);
                    // Follow the paid wall outline, including the full width of an inset bay.
                    // Existing furnishings, lit positions and verified footings stay in place.
                    for (var point : BuildLayout.footprint(local)) layout.floor(point.x() - width / 2, point.z());
                }
            } else {
                var at = door.relative(across).relative(inward, rear - 1);
                var bed = new Piece(Kind.BED, at, at.relative(inward.getOpposite()), inward);
                if (layout.free(at) && layout.free(bed.head()) && layout.free(bed.stance())) pieces.add(bed);
            }
        }
        // Install from the back of the house towards the door.
        pieces.sort(Comparator.comparing((Piece p) -> p.kind() != Kind.FLOOR)
                .thenComparing(Comparator.comparingDouble((Piece p) -> p.stance().distSqr(door)).reversed()));
        return new Interior(door, inward, entrance.item(), List.copyOf(pieces));
    }
}
