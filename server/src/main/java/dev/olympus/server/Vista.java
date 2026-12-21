package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Stand still and look all the way round, a few rays each tick, for what a portal needs. Every sighting is the first
 * surface on an eye ray, so a pool behind a hill stays unknown until someone walks over the hill.
 */
final class Vista implements Skill {
    enum Kind { WATER, GRAVEL, LAVA, OBSIDIAN, PORTAL }
    record Sighting(Kind kind, BlockPos at) {}

    private static final int PER_TICK = 12, KEEP = 12;
    /** Most rays skim the ground: on a plain a two degree look meets it 46 blocks out. */
    private static final float[] PITCHES = {-10, -4, 0, 1, 2, 3, 4.5F, 7, 11, 17, 27, 42};
    private static final int TURNS = 72;

    private final PortalBook book;
    private final Claims claims;
    private final List<Sighting> found = new ArrayList<>();
    private int cursor;
    private BlockPos stance;

    Vista(Tasks tasks) {
        book = tasks.portals;
        claims = tasks.claims();
    }

    /** Sightings in the order they were made. At most a dozen of each kind. */
    List<Sighting> found() { return found; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        if (stance == null || !stance.equals(p.blockPosition())) {
            // Pushed or pulled away mid-look: what was seen still stands, but the view starts over.
            stance = p.blockPosition().immutable();
            cursor = 0;
        }
        for (int i = 0; i < PER_TICK && cursor < PITCHES.length * TURNS; i++, cursor++)
            look(p, book, claims, cursor % TURNS * 360F / TURNS, PITCHES[cursor / TURNS], found);
        return cursor < PITCHES.length * TURNS ? Outcome.RUNNING : Outcome.SUCCESS;
    }

    /** One ray to the horizon. Lava pools and portals also go in the shared book. */
    static void look(EntityPlayerMPFake p, PortalBook book, Claims claims, float yaw, float pitch, List<Sighting> into) {
        var end = p.getEyePosition().add(Vec3.directionFromRotation(pitch, yaw).scale(Sight.VIEW - 1));
        var hit = Sight.ray(p, end, Sight.VIEW, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return;
        var at = hit.getBlockPos().immutable();
        var state = p.level().getBlockState(at);
        Kind kind = state.is(Blocks.WATER) && state.getFluidState().isSource() ? Kind.WATER
                : state.is(Blocks.LAVA) && state.getFluidState().isSource() ? Kind.LAVA
                : state.is(Blocks.GRAVEL) ? Kind.GRAVEL : state.is(Blocks.OBSIDIAN) ? Kind.OBSIDIAN
                : state.is(Blocks.NETHER_PORTAL) ? Kind.PORTAL : null;
        if (kind == null || !Protection.permits(p, at)) return;
        // Never dig up or drain what belongs to a building. A portal in the yard is there to be used.
        if (kind != Kind.PORTAL && (claims.building(at) || claims.inYard(at))) return;
        // Obsidian standing on its own is someone's work. Only what formed beside water or lava is worth a walk.
        if (kind == Kind.OBSIDIAN && (Portals.frame(book, p, at) || !shore(p, at))) return;
        if (kind == Kind.PORTAL) Portals.saw(book, p, PortalBook.Kind.PORTAL, at, p.blockPosition());
        // A single source is a spring in a wall. A pool shows a second one beside it.
        if (kind == Kind.LAVA && !pool(p, at)) return;
        // Pools in deep caves are common and no use to someone walking over the hills.
        if (kind == Kind.LAVA && at.getY() >= 48 && p.level().dimension() == Level.OVERWORLD) Portals.saw(book, p, PortalBook.Kind.LAVA, at, p.blockPosition());
        if (into == null || into.stream().filter(s -> s.kind() == kind).count() >= KEEP
                || into.stream().anyMatch(s -> s.kind() == kind && s.at().distSqr(at) < 9)) return;
        into.add(new Sighting(kind, at));
    }

    /** Another ray just past the first hit still meets lava: more than one cell of surface is in view. */
    private static boolean pool(EntityPlayerMPFake p, BlockPos at) { return beside(p, at, state -> state.is(Blocks.LAVA)); }

    private static boolean shore(EntityPlayerMPFake p, BlockPos at) {
        return beside(p, at, state -> !state.getFluidState().isEmpty());
    }

    private static boolean beside(EntityPlayerMPFake p, BlockPos at, java.util.function.Predicate<BlockState> wanted) {
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var next = at.relative(side);
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(next).add(0, 0.85, 0), Sight.VIEW, ClipContext.Fluid.ANY);
            if (Sight.hits(hit, next) && wanted.test(p.level().getBlockState(next))) return true;
        }
        return false;
    }

    @Override public String detail() { return "looking around for lava, water and gravel"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
    @Override public boolean canResumeAway() { return true; }
    @Override public void stop(EntityPlayerMPFake p) {}
}
