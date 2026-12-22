package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.DoorBlock;

/**
 * Out of an unfinished house through its own recorded door, closing it behind. A walk never opens a door, so somebody
 * who dropped inside over a low wall or was indoors when the crew stopped would otherwise stay there for good.
 */
final class SiteExit extends JobSteps {
    private final Claims claims;
    private final BlockPos door, landing, outside;
    private int stage;

    private SiteExit(Claims claims, BlockPos door, int[] inward) {
        this.claims = claims;
        this.door = door;
        landing = door.offset(inward[0], 0, inward[1]);
        outside = door.offset(-inward[0], 0, -inward[1]);
    }

    /** Null unless this player stands on the ground floor behind the closed, recorded door of an unfinished house. */
    static SiteExit plan(EntityPlayerMPFake p, ProjectJournal.Entry site, Claims claims) {
        if (site == null || site.state().equals("built") || !p.onGround() || p.level() != p.level().getServer().overworld()
                || !site.indoors(p.getBlockX(), p.getBlockY(), p.getBlockZ())) return null;
        var entrance = site.entrance();
        if (entrance == null) return null;
        var door = new BlockPos(site.x() + entrance.x(), site.y(), site.z() + entrance.z());
        var state = p.level().getBlockState(door);
        if (!state.is(BlockTags.WOODEN_DOORS) || state.getValue(DoorBlock.OPEN)) return null;
        return new SiteExit(claims, door, site.inward(entrance));
    }

    @Override public String skillName() { return "exit"; }
    @Override String name() { return "leaving the unfinished house"; }

    @Override Skill next(EntityPlayerMPFake p) {
        return switch (stage++) {
            case 0 -> new Walk(landing, 0.2);
            case 1 -> new Swing(false);
            case 2 -> new Walk(outside, 0.3);
            case 3 -> new Swing(true);
            default -> {
                Olympus.LOG.info("event=site_exit agent={} door={}", p.getScoreboardName(), door.toShortString());
                yield null;
            }
        };
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        claims.release(this);
    }

    /** One click on the door with a free hand or a held item that a door ignores. */
    private final class Swing implements Skill {
        private final boolean close;
        private int ticks;

        Swing(boolean close) { this.close = close; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > 40) return Outcome.FAILED;
            if (!p.onGround() || p.isShiftKeyDown() || !MenuActions.canUseMenu(p) || p.containerMenu != p.inventoryMenu
                    || !Protection.permits(p, door) || !Protection.permits(p, door.above())) return Outcome.FAILED;
            var state = p.level().getBlockState(door);
            if (!state.is(BlockTags.WOODEN_DOORS)) return Outcome.FAILED;
            if (state.getValue(DoorBlock.OPEN) != close) return Outcome.SUCCESS;
            // Somebody else is in the doorway or using it. Wait a moment.
            if (!claims.acquire(p, door, SiteExit.this) || !claims.acquire(p, door.above(), SiteExit.this)
                    || close && Place.occupied(p, door)) return Outcome.RUNNING;
            return DoorCheck.toggle(p, door, close, null) ? Outcome.SUCCESS : Outcome.RUNNING;
        }

        @Override public String detail() { return close ? "closing the door" : "opening the door"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }
}
