package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.Interior.Kind;
import dev.olympus.server.Interior.Piece;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Optional finishing shift for an already verified structure. Re-survey after every server restart. */
final class Furnishings {
    private final Map<ProjectJournal.Entry, Room> homes = new IdentityHashMap<>();
    private ProjectJournal.Entry newest;
    private int leaveCourtyardClearUntil;

    private static final class Room {
        final ProjectJournal.Entry address;
        final Interior layout;
        final String wood;
        final int preferBuilderUntil;
        final Set<Piece> occupied = new HashSet<>();
        final List<HomeChest> boxes = new ArrayList<>();
        final RoomStock storage = new RoomStock(boxes);
        final Piece nightstand;
        boolean useNightstand;
        final Turns turns = new Turns();
        boolean active;
        boolean gathering;
        int supplyAfter;
        Room(ProjectJournal.Entry home, int now) {
            address = home;
            layout = Interior.from(home);
            wood = StudioMasonry.edition(home.name()) ? StudioTimber.species(layout.entrance()) : null;
            nightstand = layout.nightstand(home);
            preferBuilderUntil = now + 160;
            for (var piece : layout.pieces())
                if (piece.kind() == Kind.CHEST || piece.kind() == Kind.PANTRY) boxes.add(new HomeChest(piece));
            if (nightstand != null) boxes.add(new HomeChest(nightstand));
            boxes.sort(java.util.Comparator.comparing(b -> b.piece.kind() != Kind.CHEST));
        }
    }

    // A blocked approach belongs to the walker. Keep the room available to the next resident.
    static final class Turns {
        private final Map<Agent, Integer> retry = new java.util.HashMap<>();
        private int next;

        boolean ready(Agent agent, int now) {
            return now >= next && now >= retry.getOrDefault(agent, 0);
        }

        void finish(Agent agent, int now, int installed, boolean reachedDoor) {
            next = now + (installed > 0 ? 160 : reachedDoor ? 80 : 10);
            if (installed == 0) retry.put(agent, now + 1200);
        }
    }

    Civilization.Decision store(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement) {
        if (!p.onGround() || !Farm.ready(p)
                || p.level() != p.level().getServer().overworld()
                || tasks.claims().inYard(p.blockPosition())) return null;
        int now = p.level().getServer().getTickCount();
        var stock = MenuActions.inventory(p);
        boolean loaded = RoomStock.loaded(stock) || FieldTools.spare(p) >= 0;
        if (!loaded && (settlement.pending() > 0 || now < leaveCourtyardClearUntil)) return null;
        for (var entry : settlement.completed()) {
            if (p.blockPosition().distSqr(new BlockPos(entry.x(), entry.y(), entry.z())) > 44 * 44) continue;
            var room = homes.computeIfAbsent(entry, h -> new Room(h, now));
            if (room.active || tasks.claims().inYard(room.layout.door())
                    || room.layout.door().distSqr(p.blockPosition()) > (loaded ? 32 * 32 : 24 * 24)) continue;
            // Finish the main storage bay before spending its timber in an early pantry.
            if (!loaded && room.boxes.stream().noneMatch(b -> b.piece.kind() == Kind.CHEST
                    && tasks.storage().remembered(p, b.piece.at()) != null)
                    && room.boxes.stream().anyMatch(b -> b.piece.kind() == Kind.CHEST
                    && !room.occupied.contains(b.piece) && (b.piece != room.nightstand || room.useNightstand))
                    && (FurnitureStock.count(stock, Kind.CHEST) > 0 || FurnitureStock.next(Kind.CHEST, stock, true) != null))
                continue;
            var run = room.storage.start(agent, p, tasks, now, loaded);
            if (run == null) continue;
            var trip = enter(agent, room, tasks, run.visit());
            trip.route = run;
            return new Civilization.Decision(new Civilization.Goal(run.label() + entry.name(),
                    List.of("Enter the house", "Check shared storage", "Group supplies", "Secure the door"),
                    0, run.visit().purpose(), ""), trip);
        }
        return null;
    }

    private static FitOut enter(Agent agent, Room room, Tasks tasks, HomeChest.Visit visit) {
        room.active = true;
        var trip = new FitOut(agent, room, tasks, List.of(visit.piece()));
        trip.visit = visit;
        trip.stage = Stage.STOCK;
        return trip;
    }

    /** Reserve one accessible room for a material run. A remembered chest can
     * guide travel, but only a verified menu and a current receipt may pay. */
    Skill withdraw(Agent agent, EntityPlayerMPFake p, Tasks tasks, Set<BlockPos> tried, StockRun.Need need) {
        if (agent == null || tried.size() >= 3 || !p.onGround() || !Farm.ready(p)
                || p.getInventory().getFreeSlot() < 0 || p.level() != p.level().getServer().overworld()) return null;
        int now = p.level().getServer().getTickCount();
        for (var entry : tasks.settlement.completed()) {
            if (p.blockPosition().distSqr(new BlockPos(entry.x(), entry.y(), entry.z())) > 60 * 60) continue;
            if (entry.name().equals("Starter base")) {
                var visit = Commons.withdraw(entry, p, tasks, tried, need);
                if (visit != null) return visit;
            }
            var room = homes.computeIfAbsent(entry, h -> new Room(h, now));
            if (room.active || tasks.claims().inYard(room.layout.door())
                    || room.layout.door().distSqr(p.blockPosition()) > 48 * 48) continue;
            for (var box : room.boxes) {
                var pos = box.piece.at();
                if (tried.contains(pos) || tasks.claims().inYard(pos)) continue;
                var last = tasks.storage().remembered(p, pos);
                if (last == null || last.credited().isEmpty()) continue;
                var gift = need.match(last.credited());
                if (gift == null) continue;
                tried.add(pos);
                var visit = box.withdraw(tasks, gift, agent);
                return new StockRun(enter(agent, room, tasks, visit), pos);
            }
        }
        return null;
    }

    Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Settlement settlement, boolean allowHunt) {
        if (!p.onGround() || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0
                || p.level() != p.level().getServer().overworld() || tasks.claims().inYard(p.blockPosition())) return null;
        int now = p.level().getServer().getTickCount();
        // A different builder may already be walking and paving both thresholds.
        // Reserve the approach for the initial courtyard shift, including the older home.
        if (!settlement.completed().isEmpty() && newest != settlement.completed().getFirst()) {
            newest = settlement.completed().getFirst();
            leaveCourtyardClearUntil = now + (Courtyard.from(settlement.completed()) == null ? 0 : 900);
            if (homes.size() >= Settlement.CAPACITY) homes.keySet().retainAll(settlement.completed());
        }
        Room unstocked = null;
        List<Piece> missing = List.of();
        var finishes = FinishReceipt.archive(p.level());
        for (var home : settlement.completed()) {
            boolean studio = StudioMasonry.edition(home.name());
            if (!studio && (settlement.pending() > 0 || now < leaveCourtyardClearUntil || Civilization.miner(agent))) continue;
            // The meeting radius also bounds finishing shifts. Leave the remote quarry crew in place.
            if (p.blockPosition().distSqr(new BlockPos(home.x() + home.width() / 2, home.y(),
                    home.z() + home.depth() / 2)) > 24 * 24) continue;
            var room = homes.computeIfAbsent(home, h -> new Room(h, now));
            if (room.active || !room.turns.ready(agent, now) || now < room.preferBuilderUntil && !home.workers().getFirst().equals(agent.alias())
                    || tasks.claims().inYard(room.layout.door())
                    || room.occupied.size() >= room.layout.pieces().size() + (room.useNightstand ? 1 : 0)) continue;
            var unfinished = room.layout.pieces().stream()
                    .map(piece -> room.useNightstand && piece.kind() == Kind.CHEST ? room.nightstand : piece)
                    .filter(piece -> !room.occupied.contains(piece) && (piece.kind() == Kind.FLOOR
                            ? !finishes.paidFloor(piece.at()) : !finishes.paidFurniture(piece.at()))).toList();
            if (unfinished.isEmpty()) continue;
            var stock = MenuActions.inventory(p);
            boolean bench = !studio || p.getInventory().countItem(Items.CRAFTING_TABLE) > 0;
            var eligible = new HashSet<Kind>();
            for (Kind kind : unfinished.stream().map(Piece::kind).distinct().toList()) {
                var allowed = FurnitureStock.inputs(kind, stock, room.wood);
                if (FurnitureStock.count(allowed, kind) > 0 || FurnitureStock.next(kind, allowed, bench) != null) eligible.add(kind);
            }
            var wanted = unfinished.stream().filter(piece -> eligible.contains(piece.kind())).toList();
            if (wanted.isEmpty()) {
                if (studio && unstocked == null && !room.gathering && now >= room.supplyAfter
                        && !Civilization.miner(agent) && p.getHealth() > 10 && p.getFoodData().getFoodLevel() > 6) {
                    unstocked = room;
                    missing = unfinished;
                }
                continue;
            }
            room.active = true;
            return new Civilization.Decision(new Civilization.Goal("Furnish " + home.name(),
                    List.of("Check the room", "Craft the fittings", "Install furniture", "Leave a clear entrance"),
                    0, wanted.size() + " possible furnishings from stock", ""), new FitOut(agent, room, tasks, wanted));
        }
        // A supply trip never locks the room. Other residents can fit their
        // own stock meanwhile, or make progress on a different project.
        if (unstocked != null) {
            Room room = unstocked;
            room.supplyAfter = now + 160;
            var order = RoomSupplies.source(agent, p, tasks, room.wood, missing, allowHunt);
            if (order == null) return null;
            room.gathering = true;
            return new Civilization.Decision(new Civilization.Goal("Supply " + room.address.name(),
                    List.of("Collect " + order.description(), "Return to the front path", "Check remaining fittings"),
                    0, order.description(), ""), new RoomSupplies(order, room.layout, tasks) {
                @Override public void stop(EntityPlayerMPFake actor) {
                    super.stop(actor);
                    room.gathering = false;
                    room.supplyAfter = actor.level().getServer().getTickCount() + (done() ? 60 : 360);
                }
            });
        }
        return null;
    }

    private enum Stage { SURVEY, PREPARE, INSTALL, STOCK, DONE }

    private static final class FitOut extends JobSteps {
        private final Agent agent;
        private final Room room;
        private final Interior home;
        private final Tasks tasks;
        private final List<Piece> requested;
        private final List<Piece> available = new ArrayList<>();
        private final Set<Kind> skipped = new HashSet<>();
        private Stage stage = Stage.SURVEY;
        private int cursor;
        private int batches;
        private int installed;
        private boolean entered;
        private boolean reachedDoor;
        private int attempts;
        private int approachRepairs;
        private BlockPos approach;
        private double nearest = Double.POSITIVE_INFINITY;
        private int stalled;
        private boolean opened;
        private boolean inlay;
        private Piece placing;
        private HomeChest.Visit visit;
        private RoomStock.Run route;

        FitOut(Agent agent, Room room, Tasks tasks, List<Piece> requested) {
            this.agent = agent;
            this.room = room;
            home = room.layout;
            this.tasks = tasks;
            this.requested = new ArrayList<>(requested);
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!reachedDoor) {
                double distance = p.position().distanceTo(Vec3.atBottomCenterOf(home.outside()));
                if (distance < nearest - 0.75) {
                    nearest = distance;
                    stalled = 0;
                } else if (++stalled > 260) {
                    fail("stuck on the approach to the front door");
                    return Outcome.FAILED;
                }
            }
            return super.tick(p);
        }

        @Override String name() {
            return switch (stage) {
                case SURVEY -> "checking the room";
                case PREPARE -> "making furniture";
                case INSTALL -> "furnishing the house · " + installed + " placed";
                case STOCK -> visit.detail();
                case DONE -> visit == null ? "room checked · " + installed + " furnishings installed" : visit.detail();
            };
        }

        @Override public String skillName() { return "build"; }

        private boolean at(EntityPlayerMPFake p, BlockPos pos) {
            // A finished garden path lowers the player by 1/16. Its feet block is then the
            // path itself, one integer level below the door despite a clear walk into it.
            return p.onGround() && Math.abs(p.getY() - pos.getY()) <= 0.07
                    && Vec3.atBottomCenterOf(pos).distanceToSqr(p.position()) < 0.23 * 0.23;
        }

        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
            if (!failed.obstructed() || entered || attempts >= 3 || !Farm.ready(p)) return false;
            // Look straight down the path, then try its two shoulders. A failed
            // precision approach from behind the wall says little about the entrance.
            var start = home.outside().relative(home.inward().getOpposite(), 2);
            approach = switch (attempts++) {
                case 0 -> start;
                case 1 -> start.relative(home.inward().getClockWise());
                default -> start.relative(home.inward().getCounterClockWise());
            };
            return true;
        }

        private boolean inside(EntityPlayerMPFake p) {
            var pos = p.blockPosition();
            return pos.getY() == room.address.y() && pos.getX() > room.address.x()
                    && pos.getX() < room.address.x() + room.address.width() - 1
                    && pos.getZ() > room.address.z() && pos.getZ() < room.address.z() + room.address.depth() - 1;
        }

        private boolean door(EntityPlayerMPFake p, boolean close) {
            var entry = home.door();
            var claims = tasks.claims();
            if (!Protection.permits(p, entry) || !Protection.permits(p, entry.above())
                    || !claims.acquire(p, entry, this) || !claims.acquire(p, entry.above(), this)
                    || !p.level().getEntities(p, new AABB(entry).expandTowards(0, 1, 0),
                            other -> other.isAlive() && other.isPickable()).isEmpty()) return false;
            if (!p.getMainHandItem().isEmpty()) {
                int hand = p.getInventory().getFreeSlot();
                // The verified wooden door handles a non-sneaking click before
                // the held block. A full pack need not contain a stick or coal.
                if (hand < 0 && route != null) {
                    var pack = MenuActions.inventory(p);
                    for (int i = 0; i < pack.size(); ++i)
                        if (RoomStock.doorHand(pack.get(i).id())) {
                            hand = i;
                            break;
                        }
                }
                if (hand < 0 || !Craft.select(p, hand)) return false;
                String held = MenuActions.read(p.getMainHandItem()).id();
                if (!p.getMainHandItem().isEmpty() && !RoomStock.doorHand(held)) return false;
            }
            for (var side : Direction.Plane.HORIZONTAL) {
                var ray = Sight.ray(p, Vec3.atCenterOf(entry).add(side.getUnitVec3().scale(0.44)));
                if (!Sight.hits(ray, entry)) continue;
                var state = p.level().getBlockState(entry);
                if (!(state.getBlock() instanceof DoorBlock)
                        || !BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(home.entrance())) return false;
                if (!close && state.getValue(DoorBlock.OPEN)) return true;
                if (close && !opened) return true;
                if (!DoorCheck.toggle(p, entry, close, home.entrance())) return false;
                opened = !close;
                return true;
            }
            return false;
        }

        private Skill prepare(EntityPlayerMPFake p) {
            var stock = MenuActions.inventory(p);
            boolean bench = p.getInventory().countItem(Items.CRAFTING_TABLE) > 0
                    || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
            for (var kind : Kind.values()) {
                if (skipped.contains(kind)) continue;
                long needed = available.stream().filter(piece -> piece.kind() == kind).count();
                var allowed = FurnitureStock.inputs(kind, stock, room.wood);
                if (needed <= FurnitureStock.count(allowed, kind)) continue;
                var batch = FurnitureStock.next(kind, allowed, bench);
                if (batch == null || ++batches > 32) { skipped.add(kind); continue; }
                if (room.wood != null && (kind == Kind.FLOOR || kind == Kind.SHELF))
                    return Workshop.craft(tasks, p, home.inward().getOpposite(),
                            new FrameKit.Batch(batch.recipe(), room.wood + "_" + batch.recipe(), batch.times(), java.util.Map.of()));
                String recipe = room.wood != null && batch.recipe().equals("bed") ? "white_bed" : batch.recipe();
                return Workshop.craft(tasks, p, home.inward().getOpposite(), recipe, batch.times());
            }
            // Only spend spare, matching wool after the bed is paid for.
            inlay = room.wood == null && available.stream().filter(piece -> Floorboard.check(home, piece) != null).count() == 6
                    && stock.stream().filter(s -> s.id().equals("white_wool")).mapToInt(CraftPlan.Stack::count).sum() >= 3
                    && stock.stream().filter(s -> s.id().equals("red_wool")).mapToInt(CraftPlan.Stack::count).sum() >= 3;
            stage = Stage.INSTALL;
            return null;
        }

        @Override Skill next(EntityPlayerMPFake p) {
            if (!Farm.ready(p) || p.isShiftKeyDown() || tasks.claims().inYard(home.door()))
                return fail("home unavailable");
            if (!p.onGround()) return new BuildRow.Settle();
            if (stage == Stage.PREPARE) {
                var craft = prepare(p);
                if (craft != null) return craft;
            }
            var pieces = stage == Stage.SURVEY || stage == Stage.STOCK ? requested : available;
            if (!entered) {
                if (inside(p)) {
                    // A canceled shift can leave a worker indoors after the door closes.
                    // Approach its inside face before attempting to exit.
                    var landing = home.door().relative(home.inward());
                    if (!at(p, landing)) return new Walk(landing, 0.18);
                } else if (!at(p, home.outside())) {
                    if (approachRepairs < 12 && p.blockPosition().distSqr(home.outside()) <= 25) {
                        var repair = Doorstep.support(p, tasks, home);
                        if (repair != null) {
                            approachRepairs++;
                            approach = null;
                            return repair;
                        }
                    }
                    if (approach != null) {
                        var step = approach;
                        approach = null;
                        return new Walk(step, 0.43).surfaceTrip(p.blockPosition());
                    }
                    boolean travel = p.blockPosition().distSqr(home.outside()) > 6 * 6;
                    return travel ? new Walk(home.outside(), 1.25).surfaceTrip(p.blockPosition()) : new Walk(home.outside(), 0.2);
                }
                attempts = 0;
                reachedDoor = true;
                if (!door(p, false)) return fail("entrance unavailable");
                entered = true;
            }
            if (cursor < pieces.size()) {
                var piece = pieces.get(cursor);
                if (!at(p, piece.stance())) return new Walk(piece.stance(), 0.16);
                cursor++;
                if (stage == Stage.STOCK) return visit;
                if (piece.stance().equals(home.outside()) && tasks.claims().building(piece.at())) return new BuildRow.Settle();
                if (piece.kind() == Kind.FLOOR) {
                    if (Floorboard.space(p, tasks.claims(), piece)) {
                        if (stage == Stage.SURVEY) available.add(piece);
                        else {
                            String material = inlay ? Floorboard.check(home, piece) : null;
                            if (material == null) material = FurnitureStock.inputs(Kind.FLOOR, MenuActions.inventory(p), room.wood).stream()
                                    .filter(s -> FurnitureStock.matches(Kind.FLOOR, s.id()))
                                    .max(java.util.Comparator.comparingInt(CraftPlan.Stack::count))
                                    .map(CraftPlan.Stack::id).orElse(null);
                            if (material != null) {
                                placing = piece;
                                return new Floorboard(tasks.claims(), home, piece, material);
                            }
                        }
                    } else if (Sight.sees(p, piece.at().above()) || Sight.sees(p, piece.at())
                            && !Excavate.soil(p.level().getBlockState(piece.at()))) room.occupied.add(piece);
                    return new BuildRow.Settle();
                }
                if (FurnitureFit.space(p, tasks.claims(), piece)) {
                    if (stage == Stage.SURVEY) available.add(piece);
                    else if (FurnitureStock.count(FurnitureStock.inputs(piece.kind(), MenuActions.inventory(p), room.wood), piece.kind()) > 0) {
                        placing = piece;
                        return new FurnitureFit(tasks.claims(), piece, room.wood);
                    }
                } else if (Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(piece.at()).add(0, 0.2, 0)), piece.at())) {
                    // The resident may already have installed something here. Leave it alone.
                    room.occupied.add(piece);
                    // New Studio fittings must stay on their assigned tiles. Older homes
                    // can still use an alternate nightstand when their chest bay is taken.
                    if (room.wood == null && stage == Stage.SURVEY && piece.kind() == Kind.CHEST
                            && !tasks.storage().owns(p, piece.at())
                            && room.nightstand != null && !room.useNightstand && Protection.permits(p, piece.at())
                            && p.level().getBlockState(piece.at()).is(Blocks.CHEST)) {
                        // Never open an unrecognized box. Check the other side of the aisle
                        // for one separate, paid chest, with the usual lid and neighbor tests.
                        room.useNightstand = true;
                        requested.add(room.nightstand);
                    }
                }
                return new BuildRow.Settle();
            }
            if (!at(p, home.outside())) return new Walk(home.outside(), 0.2);
            if (!door(p, true)) return fail("could not secure entrance");
            entered = false;
            cursor = 0;
            if (stage == Stage.SURVEY && !available.isEmpty()) {
                stage = Stage.PREPARE;
                return new BuildRow.Settle();
            }
            stage = Stage.DONE;
            return visit != null && !visit.confirmed() ? fail(visit.detail()) : null;
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (child == visit && route != null && route.advance(p)) {
                visit = route.visit();
                requested.add(visit.piece());
            }
            if (child instanceof FurnitureFit || child instanceof Floorboard) {
                // Studio placements have paid receipts, retired on a later
                // sighting if removed. Do not mark a removable fitting as permanent.
                if (room.wood == null) room.occupied.add(placing);
                if (placing.kind() == Kind.CHEST || placing.kind() == Kind.PANTRY)
                    tasks.storage().placed(p, placing.at());
                installed++;
            }
        }

        @Override public void stop(EntityPlayerMPFake p) {
            super.stop(p);
            tasks.claims().release(this);
            room.active = false;
            if (route != null) route.finish(p.level().getServer().getTickCount(), done());
            if (visit == null) room.turns.finish(agent, p.level().getServer().getTickCount(), installed, reachedDoor);
        }
    }
}
