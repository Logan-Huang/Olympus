package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One way down to the rock beside a building site: a straight stair through the soil and a low room at its foot. The stair
 * goes down one block with each step, so whoever is at the bottom walks up again. One digs it, and a second one joins for
 * the stone. The room only takes rock, and nothing here ever lies under a tread.
 * Knows places and what has been opened, never what a block is. Pure, unit tested.
 */
final class StonePit {
    /** Free height over a tread. A walk jumps up a step only where it sees this much. */
    static final int HEAD = 4;
    /** Treads before the ground is taken for soil without end. */
    static final int DEEPEST = 12;
    /** Steps down from level ground to a room with two blocks of ground over it. */
    static final int ROOF = 5;
    /** Stands for anybody who has not dug here yet. */
    private static final UUID NOBODY = new UUID(0, 0);
    /** Colleagues whom one more may find in one room, how long one of them may keep the narrow stair, and after how long without a sign one is gone. */
    private static final int CREW = 2, PASSAGE = 160, GONE = 400;
    /**
     * Places to stand in the room for each one who digs there. With fewer the next one finds nothing in reach and only stands in the way. With twelve a
     * second one came in only when the first had taken sixty stones, and dug a stair of their own for 550 ticks beside an open pit.
     */
    private static final int ELBOW = 4;
    /** How long somebody has the bench for themselves. */
    private static final int BENCH = 300;
    /**
     * The room: steps ahead of the foot, lanes to both sides of the stair, height. 240 blocks, several loads for everybody who fits in. With 384 a pit
     * took 34 by 10 blocks of ground, and round a lodge of the 25th nobody found a place for the sixth one.
     */
    static final int LENGTH = 10, LEFT = -3, RIGHT = 4, HEIGHT = 3;

    private final BlockPos mouth;
    private final Direction ahead, side;
    private final Set<BlockPos> open = new HashSet<>(), shut = new HashSet<>(), taking = new HashSet<>(), veins = new HashSet<>();
    private final List<BlockPos> lid = new ArrayList<>();
    /** Whoever is in the pit or on the way to it, with the tick of the last sign of life. */
    private final Map<UUID, Integer> users = new HashMap<>();
    /** Whoever has not found the way, or did not get the hole closed, with the tick until which others try. */
    private final Map<UUID, Integer> lost = new HashMap<>();
    private UUID passing, smith, riser;
    private int foot, furthest, until, vain, benched, risen, from, least = ROOF;
    private String closed;
    /** From before the last start of the server. What was open then is not known cell by cell. */
    private boolean old;

    /** @param mouth where somebody stands on the grass in front of the first step */
    StonePit(BlockPos mouth, Direction ahead) {
        this.mouth = mouth.immutable();
        this.ahead = ahead;
        side = ahead.getClockWise();
    }

    BlockPos mouth() { return mouth; }
    Direction ahead() { return ahead; }
    /** The last tread, or 0 as long as nobody has met rock at the height of the ceiling. */
    int foot() { return foot; }
    void foot(int step) { if (foot == 0 && step >= least) foot = step; }
    /**
     * The room begins above this step, because nobody gets out what lies in it: an ore that takes a better pickaxe. Its floor is that of the
     * step before, and not where the ground over it would be too thin.
     */
    boolean shorten(int step) {
        if (step <= least) return false;
        foot = step - 1;
        return true;
    }
    /** The lowest ground over the room, where somebody would stand on it. Two blocks of it stay over the ceiling. */
    boolean under(int ground) {
        least = Math.max(least, mouth.getY() - ground + ROOF);
        return least <= DEEPEST;
    }

    void close(String why) { if (closed == null) closed = why; }
    /** A load has been fetched here, or somebody went home with nothing. After two of those in a row nobody else goes. */
    boolean spent(boolean nothing) { return (vain = nothing ? vain + 1 : 0) >= 2; }
    String closed() { return closed; }

    int step(BlockPos pos) { return (pos.getX() - mouth.getX()) * ahead.getStepX() + (pos.getZ() - mouth.getZ()) * ahead.getStepZ(); }
    int lane(BlockPos pos) { return (pos.getX() - mouth.getX()) * side.getStepX() + (pos.getZ() - mouth.getZ()) * side.getStepZ(); }
    int floor(int step) { return mouth.getY() - Math.clamp(step, 0, foot == 0 ? DEEPEST : foot); }
    /** Where the feet are on this step. */
    BlockPos tread(int step, int lane) { return mouth.relative(ahead, step).relative(side, lane).atY(floor(step)); }

    int openings() { return open.size(); }
    /** Somebody with the feet here stands on a tread, on the grass in front of the first one, or in the open lane straight behind the foot. */
    boolean onStair(BlockPos feet) {
        int step = step(feet);
        return lane(feet) == 0 && step >= 0 && step <= lane(step) && feet.getY() == floor(step);
    }

    /** Whether somebody with the feet here is down in the pit. On falling ground one stands lower than the mouth beside the stair as well, so only what has been dug counts. */
    boolean holds(BlockPos feet) {
        return feet.getY() < mouth.getY() && (open.contains(feet) || open.contains(feet.above()) || onStair(feet));
    }
    /**
     * Whether the lid would shut this one in: one of the diggers, somebody in what has been dug, or deeper than all of it, where a cave let them in.
     * Whoever cuts a tree on lower ground ahead is out in the open. For that a hole of three blocks stayed open for 260 ticks and the next visit.
     */
    boolean shuts(UUID who, BlockPos feet) {
        return inside(feet) && (old || users.containsKey(who) || holds(feet) || open.stream().allMatch(pos -> feet.getY() < pos.getY()));
    }
    /** Whether somebody has to come up the stair before going home. Whoever never got in may stand on a lower bank beside it. */
    boolean below(BlockPos feet, boolean entered) { return entered ? feet.getY() < mouth.getY() : holds(feet); }

    /** The last place up to this step that one walks straight on to from the stair. */
    private int lane(int step) {
        int last = foot == 0 ? DEEPEST : foot;
        while (foot > 0 && last < Math.min(step, foot + LENGTH) && open.contains(tread(last + 1, 0)) && open.contains(tread(last + 1, 0).above())
                && !hollow.contains(tread(last + 1, 0))) last++;
        return last;
    }

    /** Where somebody gets on to the stair first: straight beside them in the room, and otherwise at the tread of the same height. */
    int joint(BlockPos feet) {
        int last = foot == 0 ? DEEPEST : foot;
        return step(feet) > last && feet.getY() < mouth.getY() ? lane(step(feet)) : Math.clamp(mouth.getY() - feet.getY(), 0, last);
    }

    boolean isOpen(BlockPos pos) { return open.contains(pos); }
    void opened(BlockPos pos) {
        open.add(pos.immutable());
        furthest = Math.max(furthest, step(pos));
    }
    /** Somebody has begun to cut this one. If it is gone at the next look, there is no cave behind it. */
    void take(BlockPos pos) { taking.add(pos.immutable()); }
    boolean taking(BlockPos pos) { return open.contains(pos) || taking.contains(pos); }
    /** Granite, earth or ore in the room. Nobody wants it, but there may be stone behind it. */
    void vein(BlockPos pos) { veins.add(pos.immutable()); }
    /** Those of them with an open cell beside them. */
    List<BlockPos> veins() { return veins.stream().filter(pos -> !open.contains(pos) && !shut.contains(pos) && beside(pos) && !overhangs(pos)).toList(); }
    private boolean beside(BlockPos pos) {
        for (var way : Direction.values()) if (open.contains(pos.relative(way))) return true;
        return false;
    }
    /** Two high is enough to go through, straight on from the stair. With the highest row and the sides taken as well 24 blocks of diorite were hardly four steps. */
    int detour(BlockPos vein) { return 3 * Math.abs(lane(vein)) + step(vein) + (vein.getY() - floor(foot) == HEIGHT - 1 ? 4 : 0); }
    /** The highest row of the room with something still under it. It is not due yet, and nobody walks round the room to look at it. */
    boolean high(BlockPos pos) { return pos.getY() - floor(foot) == HEIGHT - 1 && !(open.contains(pos.below()) && open.contains(pos.below(2))); }
    /**
     * Whether somebody who stands in the room can see a side of it at all. Through a hole of one block nobody does, and in a scene the digger walked to five
     * other places for each of those, with the next block of the way right before their eyes.
     */
    boolean shows(BlockPos pos) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var beside = pos.relative(side);
            if (open.contains(beside) && (open.contains(beside.above()) || open.contains(beside.below()))) return true;
        }
        return false;
    }
    /** Sand or gravel has come down here. */
    void filled(BlockPos pos) { open.remove(pos); }
    /** This step has to be looked at again. */
    void again(int step) { for (int h = 0; h < HEAD; h++) open.remove(tread(step, 0).above(h)); }
    /** Somebody has cut this. Over the first steps the highest such block is turf, and it goes back when nobody needs the pit any more. */
    void uncovered(BlockPos pos) { if (step(pos) <= HEAD && pos.getY() < mouth.getY()) hole(pos); }
    /** The sky shows over one of the steps further down. The lid is due here, see {@link #rim}. One piece for each step. */
    void hole(BlockPos pos) { if (step(pos) <= DEEPEST && !noted(step(pos))) lid.add(pos.immutable()); }
    /** Whether a piece of the lid is due over this step already. */
    boolean noted(int step) { return lid.stream().anyMatch(pos -> step(pos) == step); }
    /** So much higher or lower than at the mouth the ground over the stair is looked for. */
    static final int RISE = 3;
    /** Where the piece over this step may lie, from the top: three above the turf, the turf, and three below it. Whoever stands on the step fits under all of them. */
    List<BlockPos> heights(int step) {
        return java.util.stream.IntStream.rangeClosed(-RISE, RISE).mapToObj(down -> turf(step).below(down)).filter(pos -> pos.getY() > floor(step) + 1).toList();
    }
    /**
     * At which of these heights the lid goes in: the highest with ground on both sides, level with the grass. With ground on one side only it is not
     * higher than the turf, or it would hang on a cliff. None where the stair comes out of the hill, as no block holds in the air.
     */
    static int rim(List<Boolean> left, List<Boolean> right) {
        for (int i = 0; i < left.size(); i++) if (left.get(i) && right.get(i)) return i;
        for (int i = RISE; i < left.size(); i++) if (left.get(i) || right.get(i)) return i;
        return -1;
    }
    /** The turf right over this step. */
    BlockPos turf(int step) { return mouth.relative(ahead, step).below(); }
    /** On the grass beside a hole over the stair. */
    BlockPos bank(BlockPos hole, boolean other) { return hole.relative(other ? side.getOpposite() : side, 2).above(); }
    BlockPos bank(BlockPos hole) { return bank(hole, false); }
    void shut(BlockPos pos) { shut.add(pos.immutable()); }
    /** Places at the floor of the room with a cave under them. */
    private final HashSet<BlockPos> hollow = new HashSet<>();
    /** Nothing carries anybody here. What still lies around it on the floor stays in, and with that nobody gets any further over the cave. */
    void hollow(BlockPos feet) { hollow.add(feet.immutable()); }
    /** The place itself or one of the eight around it. */
    boolean overhangs(BlockPos pos) {
        return hollow.stream().anyMatch(at -> at.getY() == pos.getY() && Math.abs(at.getX() - pos.getX()) <= 1 && Math.abs(at.getZ() - pos.getZ()) <= 1);
    }

    /** The first step that is not walked in yet, or one past the last. */
    int front() {
        int last = foot == 0 ? DEEPEST : foot;
        for (int step = 1; step <= last; step++) if (!cells(step).isEmpty()) return step;
        return last + 1;
    }

    /** The stair leads down to the room. */
    boolean ready() { return foot > 0 && front() > foot; }

    /** The step that somebody without a pickaxe had to stop at. */
    private int hard;
    void hard(int step) { hard = step; }
    /** The next step is earth as far as anybody knows. */
    boolean soft() { return !ready() && front() != hard; }

    /** What is left to take out of this step, from the top. */
    List<BlockPos> cells(int step) {
        var cells = new ArrayList<BlockPos>();
        for (int h = HEAD - 1; h >= 0; h--) {
            var pos = tread(step, 0).above(h);
            if (!open.contains(pos) && !(spare(pos) && shut.contains(pos))) cells.add(pos);
        }
        return cells;
    }

    /** The highest cell of a step, where it is not the turf. Three high is enough to walk down there and to jump up. */
    boolean spare(BlockPos pos) {
        int step = step(pos);
        return lane(pos) == 0 && step > 0 && step != HEAD && step <= (foot == 0 ? DEEPEST : foot) && pos.getY() == floor(step) + HEAD - 1;
    }
    /** The same under the ground. */
    boolean roof(BlockPos pos) { return step(pos) > HEAD && spare(pos); }

    boolean inRoom(BlockPos pos) {
        int step = step(pos), lane = lane(pos), height = pos.getY() - floor(foot);
        return foot > 0 && step > foot && step <= foot + LENGTH && lane >= LEFT && lane <= RIGHT && height >= 0 && height < HEIGHT;
    }

    /** Open cells beside the lane, on the floor or one above it. A bench there is in nobody's way. With one worker down there the lane does as well. */
    List<BlockPos> niches() {
        return foot == 0 ? List.of() : open.stream().filter(pos -> (lane(pos) != 0 || users.size() <= 1) && inRoom(pos) && pos.getY() <= floor(foot) + 1 && !hollow.contains(pos)).toList();
    }

    /** Somebody sets up a bench down here. */
    void bench(UUID who, int now) {
        smith = who;
        benched = now;
    }
    void unbenched(UUID who) { if (who.equals(smith)) smith = null; }
    /** Somebody else has one here. */
    boolean benched(UUID who, int now) { return smith != null && !smith.equals(who) && now - benched < BENCH && users.containsKey(smith); }

    /** Rock of the room with an open cell beside it. At most the 384 cells of the room are looked at. */
    List<BlockPos> face() {
        var cells = new ArrayList<BlockPos>();
        if (foot == 0) return cells;
        for (int step = foot + 1; step <= foot + LENGTH; step++) for (int lane = LEFT; lane <= RIGHT; lane++) for (int h = 0; h < HEIGHT; h++) {
            var pos = tread(step, lane).above(h);
            if (!open.contains(pos) && !shut.contains(pos) && !veins.contains(pos) && beside(pos) && !overhangs(pos)) cells.add(pos);
        }
        return cells;
    }

    /** Places to stand in the room and on the last tread. */
    List<BlockPos> stances() {
        var cells = new ArrayList<BlockPos>();
        for (int step = foot; step <= foot + LENGTH; step++) for (int lane = LEFT; lane <= RIGHT; lane++) {
            var pos = tread(step, lane);
            if (open.contains(pos) && open.contains(pos.above()) && !hollow.contains(pos)) cells.add(pos);
        }
        return cells;
    }

    /** Those of them that somebody gets to from here without climbing over anybody. At most the 136 places of the room. */
    List<BlockPos> stances(BlockPos from, java.util.function.Predicate<BlockPos> taken) {
        var free = new HashSet<>(stances());
        var way = new java.util.ArrayDeque<BlockPos>();
        way.add(free.contains(from) ? from : tread(foot, 0));
        var found = new ArrayList<BlockPos>();
        free.remove(way.getFirst());
        while (!way.isEmpty()) {
            var at = way.removeFirst();
            found.add(at);
            for (var side : Direction.Plane.HORIZONTAL) {
                var next = at.relative(side);
                if (free.remove(next) && !taken.test(next)) way.add(next);
            }
        }
        return found;
    }

    /** From here through the open cells of the room to the stair, without the cell somebody stands in. Empty when there is no way. */
    List<BlockPos> way(BlockPos from) { return way(from, this::onStair); }

    /** The same to another place in the room. */
    List<BlockPos> way(BlockPos from, java.util.function.Predicate<BlockPos> there) {
        var room = new HashSet<>(stances());
        var back = new HashMap<BlockPos, BlockPos>();
        var next = new java.util.ArrayDeque<BlockPos>();
        next.add(from);
        back.put(from, from);
        while (!next.isEmpty()) {
            var at = next.removeFirst();
            if (there.test(at)) {
                var path = new java.util.LinkedList<BlockPos>();
                for (var step = at; !step.equals(from); step = back.get(step)) path.addFirst(step);
                return path;
            }
            for (var side : Direction.Plane.HORIZONTAL) {
                var beside = at.relative(side);
                if (room.contains(beside) && back.putIfAbsent(beside, at) == null) next.add(beside);
            }
        }
        return List.of();
    }

    /** What carries a tread or the floor of the room. */
    boolean carries(BlockPos pos) {
        int step = step(pos), lane = lane(pos);
        return pos.getY() == floor(step) - 1 && (lane == 0 && step >= 0 || step >= foot && lane >= LEFT && lane <= RIGHT && foot > 0)
                && step <= (foot == 0 ? DEEPEST : foot + LENGTH);
    }

    /** Everything that this pit may ever take, as corners for a look at who owns the ground. */
    static List<BlockPos> outline(BlockPos mouth, Direction ahead) {
        var pit = new StonePit(mouth, ahead);
        var cells = new ArrayList<BlockPos>();
        for (int step = 0; step <= DEEPEST + LENGTH; step += 4) for (int lane : new int[] {LEFT, 0, RIGHT}) cells.add(pit.tread(step, lane));
        return cells;
    }

    /** The furthest step that this pit may ever take. Once the stair is down that is much nearer, and nobody digs on in a closed one. */
    private int last() { return closed != null && !old ? furthest + 1 : (foot == 0 ? DEEPEST : foot) + LENGTH; }

    /** The ground over all that this pit may ever take, and so much around it. */
    net.minecraft.world.phys.AABB ground(int beside) {
        return net.minecraft.world.phys.AABB.encapsulatingFullBlocks(tread(-1, LEFT), tread(last(), RIGHT)).inflate(beside, 24, beside);
    }
    /** The hole that somebody sees in the grass, and so much around it. */
    net.minecraft.world.phys.AABB hole(int beside) {
        return net.minecraft.world.phys.AABB.encapsulatingFullBlocks(tread(0, 0), tread(HEAD, 0)).inflate(beside, 24, beside);
    }
    /**
     * Whether something that somebody has made is too close. A house keeps its distance from the whole pit, because it may have a
     * cellar. A field or a way does from the hole, and the room does not lie under it.
     */
    boolean disturbs(BlockPos made, boolean house) {
        var at = net.minecraft.world.phys.Vec3.atCenterOf(made);
        return house ? ground(BESIDE).contains(at) : hole(BESIDE).contains(at) || ground(UNDER).contains(at);
    }
    static final int BESIDE = 8, UNDER = 2;

    /** What closes the hole in the ground again, the furthest first, because each piece holds on to the one behind it. */
    List<BlockPos> lid() {
        var cells = new ArrayList<>(lid);
        cells.sort(java.util.Comparator.comparingInt(pos -> -step(pos)));
        return cells;
    }
    /**
     * What the next piece of the lid is made of, or null when it is not worth the walk. Sand over the whole stair makes a hole that
     * hardly anybody has enough soil for. Whatever is there goes in, and somebody else brings the rest.
     */
    static String lid(int open, int dirt, int stones) {
        return dirt + stones < Math.min(open, HEAD) ? null : dirt > 0 ? "dirt" : "cobblestone";
    }

    /**
     * The step to stand on to lay a piece over this one: the grass for the first three, further down the step before it, or -1 when it is out of
     * reach from there. The arm reaches as high over the mouth as the stair does not go down for it.
     * @param above blocks from the mouth up to the piece, -1 for the turf
     */
    static int stance(int step, int above) { return step < HEAD ? 0 : step == HEAD ? 1 : above <= HEAD + 2 - step ? step - 1 : -1; }

    /**
     * Whether the piece goes in from the grass beside the hole. From there as well once it did not go in from the stair: the pieces over the first steps
     * were laid meanwhile, and nobody gets down there any more. In an owner's run of the 26th two came back for the one over the fourth step, and it
     * stayed open.
     * @param tried how often this one has not got it in
     */
    static boolean fromBank(int stance, int tried) { return stance < 0 || stance > 0 && tried > 0; }

    /** Visits in a row that have not laid a single piece, and when the next one is worth it. */
    private int vainVisits, restsUntil;
    /** Ten went to three holes one after the other and laid nothing, 2,750 ticks. After each such visit the pit rests for longer, eight minutes at most. */
    void visited(boolean laid, int now) {
        vainVisits = laid ? 0 : Math.min(8, vainVisits + 1);
        restsUntil = now + 1200 * vainVisits;
    }
    boolean rests(int now) { return now < restsUntil; }

    /** Somebody has cut something here. */
    boolean dug() { return old || !open.isEmpty(); }
    /** Somebody may still go down here, or fall in. Not any more when it is given up and the turf lies over it. */
    boolean walked() { return closed == null || !lid.isEmpty() || !users.isEmpty(); }
    /** The hole as it was before the server stopped. Nobody digs on here. */
    void reopen(List<BlockPos> cells, int foot) {
        old = true;
        this.foot = foot;
        lid.addAll(cells);
        close("from before the last start");
    }
    void covered(BlockPos pos) {
        lid.remove(pos);
        open.remove(pos);
    }

    /** Whether this pit has room for one more. One alone digs the stair and the first load. A second one waits longer for a place than for a stair of their own. */
    boolean joins(UUID who) {
        return closed == null && (users.containsKey(who) || !lost.containsKey(who)
                && (users.isEmpty() || users.size() <= CREW && ready() && stances().size() >= ELBOW * (users.size() + 1)));
    }
    /** How many this pit is good for now: one, or those in it, and one more only when it takes another. */
    int places() { return closed != null ? 0 : users.isEmpty() ? 1 : users.size() + (joins(NOBODY) ? 1 : 0); }
    /** This worker does not find the way there. In two minutes whoever stood in it may be gone. */
    void lost(UUID who, int now) { lost.put(who, now + 2400); }
    boolean isLost(UUID who) { return lost.containsKey(who); }
    /** The place is taken, or still in use. Called each tick. */
    void enter(UUID who, int now) { users.put(who, now); }
    /** Whoever died or was called off without a word leaves the place to others. */
    void prune(int now) {
        lost.values().removeIf(until -> until <= now);
        for (var who : List.copyOf(users.keySet())) if (now - users.get(who) > GONE) leave(who);
    }
    int users() { return users.size(); }
    /** Those who are in it beside this one. */
    int mates(UUID who) { return users.size() - (users.containsKey(who) ? 1 : 0); }
    void leave(UUID who) {
        users.remove(who);
        passed(who);
    }

    /** One at a time goes up or down. Two who meet on a narrow stair both stand still. */
    boolean pass(UUID who, int now) {
        if (passing != null && !passing.equals(who) && now < until) return false;
        if (!who.equals(passing)) until = now + PASSAGE;
        passing = who;
        return true;
    }
    /** Somebody down there wants up now. */
    void rises(UUID who, BlockPos feet, int now) {
        riser = who;
        from = step(feet);
        risen = now;
    }
    /** Whether this one stands between them and the stair. */
    boolean blocks(UUID me, BlockPos feet, int now) {
        return riser != null && !riser.equals(me) && now - risen <= 20 && users.containsKey(riser) && onStair(feet) && step(feet) <= from;
    }
    void passed(UUID who) { if (who.equals(passing)) passing = null; }

    /** Whether the ground of both pits and one block around it is apart, with all that either of them may still take. */
    boolean apart(StonePit other) {
        BlockPos a = tread(-1, LEFT - 1), b = tread(last(), RIGHT + 1), c = other.tread(-1, LEFT - 1), d = other.tread(other.last(), RIGHT + 1);
        return Math.max(a.getX(), b.getX()) < Math.min(c.getX(), d.getX()) || Math.max(c.getX(), d.getX()) < Math.min(a.getX(), b.getX())
                || Math.max(a.getZ(), b.getZ()) < Math.min(c.getZ(), d.getZ()) || Math.max(c.getZ(), d.getZ()) < Math.min(a.getZ(), b.getZ());
    }

    /** Everything between the grass and the floor, and one block around it. */
    boolean covers(BlockPos pos) {
        int step = step(pos), lane = lane(pos);
        return step >= 0 && step <= (foot == 0 ? DEEPEST : foot) + LENGTH + 1 && lane >= LEFT - 1 && lane <= RIGHT + 1
                && pos.getY() < mouth.getY() + HEAD && pos.getY() >= floor(DEEPEST) - 1;
    }

    /** Within all that this pit may ever take, or one block beside it, as deep as it goes. */
    boolean reaches(BlockPos pos) {
        int step = step(pos), lane = lane(pos);
        return step >= -1 && step <= last() && lane >= LEFT - 1 && lane <= RIGHT + 1 && pos.getY() < mouth.getY() + HEAD && pos.getY() >= floor(DEEPEST) - 1;
    }

    /** Somebody who stands there is still down in the pit or on its stair. */
    boolean inside(BlockPos pos) { return pos.getY() < mouth.getY() && covers(pos); }

    /**
     * Free ground around somebody, the nearest first: here or in one of sixteen directions, outside of what others live and
     * work in, and with some more free ground behind it for the room.
     * @param fits whether a pit has room there, asked only where the ground is free
     */
    static List<BlockPos> outside(BlockPos from, java.util.function.Predicate<BlockPos> free, java.util.function.Predicate<BlockPos> fits, Collection<BlockPos> refused) {
        var found = new ArrayList<BlockPos>();
        for (int way = 0; way < 16; way++) {
            double dx = Math.cos(Math.PI * way / 8), dz = Math.sin(Math.PI * way / 8);
            for (int d = 0; d <= FAR; d += 4) {
                var at = from.offset((int) Math.round(dx * d), 0, (int) Math.round(dz * d));
                if (!free.test(at) || !free.test(at.offset((int) Math.round(dx * 8), 0, (int) Math.round(dz * 8))) || refused.stream().anyMatch(no -> flat(no, at) < APART) || !fits.test(at)) continue;
                found.add(at);
                break;
            }
        }
        found.sort(java.util.Comparator.comparingDouble(at -> flat(from, at)));
        return found;
    }

    /** How far away a pit may lie, and how far from a bad place the next one is tried. */
    static final int FAR = 48, APART = 12;

    static double flat(BlockPos a, BlockPos b) { return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ()); }
}
