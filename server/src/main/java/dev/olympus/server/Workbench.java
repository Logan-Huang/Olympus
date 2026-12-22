package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Locate, approach, open, use and close a real table for a single batch. */
final class Workbench implements Skill {
    private final Claims claims;
    private final Skill holder;
    private final Craft craft;
    private final Survey survey = new Survey();
    private final Navigator navigation = new Navigator();
    private final StepAround around = new StepAround();
    private BlockPos table;
    private CraftingMenu opened;
    private int ticks;
    private String detail = "looking for crafting table";

    Workbench(Claims claims, Craft craft) {
        this(claims, craft, null, null);
    }

    Workbench(Claims claims, Craft craft, BlockPos table, Skill holder) {
        this.claims = claims;
        this.craft = craft;
        this.table = table;
        this.holder = holder == null ? this : holder;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 1800) return fail("workbench timeout");
        if (opened != null) {
            if (player.containerMenu != opened || !Protection.permits(player, table)) return fail("lost table");
            var result = craft.tick(player);
            detail = craft.detail();
            return result;
        }
        // A newly placed table can fall between the landscape survey's
        // sampled rays. Try a direct, in-reach sight check first. Retain
        // the full survey for walking to a distant or alternate table.
        if (table == null && ticks == 1) {
            var nearby = Workshop.withinReach(player, Blocks.CRAFTING_TABLE, pos -> true);
            if (nearby != null && claims.acquire(player, nearby, holder)) table = nearby;
        }
        if (table == null) {
            if (!survey.tick(player)) return Outcome.RUNNING;
            var tables = survey.tables(player);
            for (var candidate : tables) {
                if (claims.acquire(player, candidate, holder)) {
                    table = candidate;
                    break;
                }
            }
            if (table == null && !tables.isEmpty() && ticks < 120) {
                detail = "waiting for shared workbench";
                return Outcome.RUNNING;
            }
            if (table == null) return fail("no visible unclaimed crafting table");
        }
        if (around.walking()) {
            if (around.tick(player, table)) return Outcome.RUNNING;
        }
        if (!Sight.sees(player, table) || !Protection.permits(player, table)) return fail("lost table");
        if (!claims.acquire(player, table, holder)) {
            detail = "waiting for shared workbench";
            return ticks < 120 ? Outcome.RUNNING : fail("workbench busy");
        }
        if (player.getEyePosition().distanceTo(Vec3.atCenterOf(table)) > 4.3) {
            detail = "walking to crafting table";
            var result = navigation.tick(player, Vec3.atBottomCenterOf(table), 1.8);
            if (result != Navigator.Result.WALKING) return fail("cannot reach table");
            return Outcome.RUNNING;
        }
        navigation.stop(player);
        if (!player.onGround()) return Outcome.RUNNING;
        if (around.tick(player, table)) {
            detail = "walking round somebody at the crafting table";
            return Outcome.RUNNING;
        }
        if (!UseBlock.open(player, table, Blocks.CRAFTING_TABLE)
                || !(player.containerMenu instanceof CraftingMenu menu)) return fail("cannot open table");
        opened = menu;
        return Outcome.RUNNING;
    }

    private Outcome fail(String message) {
        detail = message;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (holder == this) claims.release(this);
        navigation.stop(player);
        around.stop(player);
        craft.stop(player);
        if (opened != null && player.containerMenu == opened && !player.isRemoved()) player.closeContainer();
    }
}
