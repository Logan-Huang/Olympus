package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.item.Items;

/**
 * A pickaxe for everybody before the first armor for one. A miner who has its own tools keeps the next gems for those
 * without a diamond pickaxe and takes them home, where each can fetch three from a shared chest.
 */
final class CrewGems {
    private CrewGems() {}

    /** Three pickaxes. Fewer are hardly worth the long stair. */
    static final int LOAD = 9;

    /** Gems the others are short of for their first pickaxe, wherever they are to come from. */
    static int lacking(EntityPlayerMPFake p) {
        int gems = 0;
        for (var player : p.level().getServer().getPlayerList().getPlayers())
            if (player != p && player instanceof EntityPlayerMPFake mate && mate.isAlive() && !FieldKit.diamondPick(mate))
                gems += Math.max(0, GemPlan.PICK - mate.getInventory().countItem(Items.DIAMOND));
        return gems;
    }

    /** The load to bring them now, or 0. Nothing is owed while no shared chest stands above ground to put it in. */
    static int owed(EntityPlayerMPFake p, StorageLedger ledger) {
        var dimension = p.level().dimension().identifier().toString();
        int stored = 0;
        boolean chest = false;
        for (var entry : ledger.entries()) {
            if (!entry.crew() || !entry.kind().equals("chest") || entry.at().y() < 48
                    || !entry.at().dimension().equals(dimension) || !ledger.fresh(entry)) continue;
            chest = true;
            stored += entry.credited().getOrDefault("diamond", 0);
        }
        return chest ? load(lacking(p), stored) : 0;
    }

    /** On the way to the chest with at least one pickaxe for somebody else. */
    static boolean carries(EntityPlayerMPFake p, StorageLedger ledger) {
        return ArmorShare.forPick(p) >= GemPlan.PICK && owed(p, ledger) > 0;
    }

    static int load(int lacking, int stored) { return Math.clamp(lacking - stored, 0, LOAD); }

    /** What somebody may still take out for itself. Whoever has a pickaxe leaves the others theirs. */
    static int spare(EntityPlayerMPFake p, int stored) {
        return FieldKit.diamondPick(p) ? Math.max(0, stored - lacking(p)) : stored;
    }
}
