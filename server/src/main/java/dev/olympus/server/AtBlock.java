package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Hold one visible workstation while approaching and using it. */
final class AtBlock implements Skill {
    private final Claims claims;
    private final BlockPos pos;
    private final Skill interaction;
    private final Skill holder;
    private final Navigator route = new Navigator();
    private boolean using;
    private int walking;
    private int blocked;
    private String reason;

    AtBlock(Claims claims, BlockPos pos, Skill interaction) {
        this(claims, pos, interaction, null);
    }

    /** A paired task retains its own claim across both interactions. */
    AtBlock(Claims claims, BlockPos pos, Skill interaction, Skill holder) {
        this.claims = claims;
        this.pos = pos.immutable();
        this.interaction = interaction;
        this.holder = holder == null ? this : holder;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (!Protection.permits(player, pos) || !claims.acquire(player, pos, holder)) return fail("unavailable station");
        if (!using) {
            boolean furnace = interaction instanceof Smelt || interaction instanceof KilnMenu;
            if (++walking > 360 || !Sight.sees(player, pos) && !(furnace && UseBlock.seesFurnaceTop(player, pos)))
                return fail("lost station");
            if (player.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > 4.3) {
                var result = route.tick(player, Vec3.atBottomCenterOf(pos), 1.75);
                return result == Navigator.Result.WALKING ? Outcome.RUNNING : fail("cannot reach station");
            }
            route.stop(player);
            if (!player.onGround()) return Outcome.RUNNING;
            // Wait out a passerby before the very first click. Never replay
            // a chest transfer or a furnace input.
            if ((interaction instanceof Transfer || interaction instanceof StockCheck
                    || interaction instanceof SortItems || furnace)
                    && UseBlock.aim(player, pos, furnace) == null) {
                if (++blocked > 40) return fail(furnace
                        ? "furnace approach still obstructed" : "chest approach still obstructed");
                return Outcome.RUNNING;
            }
            using = true;
        }
        return interaction.tick(player);
    }

    private Outcome fail(String message) {
        reason = message;
        return Outcome.FAILED;
    }

    @Override public int step() { return interaction.step(); }
    @Override public String skillName() { return interaction.skillName(); }
    @Override public String detail() { return reason == null ? interaction.detail() : reason; }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (holder == this) claims.release(this);
        route.stop(player);
        if (using) interaction.stop(player);
    }
}
