package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The last twelve sandstone of a small cottage and a crew whose material is in the wrong place. {@code -PlabCase} names one
 * case or several, which then follow each other 8,000 blocks apart, {@code -PlabRuns} times:
 * <ul>
 * <li>{@code scout}: nobody has sandstone. One carries sand for all of it, and whoever sets out for an outcrop finds none on
 *     this flat ground.</li>
 * <li>{@code holder}: one carries all twelve and nothing to climb on, and the yard is bare rock. The others have earth.</li>
 * <li>{@code split}: the holder as before, with only seven of the twelve. The others have sand for the rest.</li>
 * <li>{@code courier}: the holder is sent far away by its player, or killed in {@code death}.</li>
 * <li>{@code rock}: the twelve are stone bricks, and the only bare rock is an outcrop 28 blocks from the wall.</li>
 * <li>{@code ledge}: the same with a low ledge ten blocks from the wall, under broken snow.</li>
 * <li>{@code flat}: the same on level rock that lies wholly under snow. Nobody sees any stone.</li>
 * <li>{@code spare}: only a pair of chests in the room is open, and everybody has the wood for several. How many get made?</li>
 * <li>{@code roof}: one sandstone is open. One of three stands on the finished roof with nothing to climb down on, nobody has
 *     any, and there is sand 42 blocks away on every side.</li>
 * <li>{@code perch}: one sandstone low in the wall is open. The only one is in a pack up on the roof, with nothing to climb
 *     down on. The others have sand.</li>
 * <li>{@code huddle}: one sandstone in the roof is open. Whoever has it has nothing to climb on, one mate has earth, and two without work stand
 *     so close that they would pick up what is thrown.</li>
 * <li>{@code yard}: the pair of chests again, but nobody has wood, and the trees stand 28 blocks west. A look around for a tree
 *     covers sixteen.</li>
 * <li>{@code grove}: the twelve are spruce logs, and the only trees stand 150 blocks west, where nobody has been.
 *     {@code farthest} is how far anybody went from the house.</li>
 * </ul>
 * Everything after the start is the shipped builder.
 */
public final class CrewStockProbe implements SiteLab {
    private final List<String> cases = new ArrayList<>();
    private final List<String> failed = new ArrayList<>();
    private CrewStockScene scene;
    private int next;

    public CrewStockProbe() {
        for (int i = Integer.getInteger("olympus.test.labRuns", 1); i > 0; i--)
            cases.addAll(List.of(System.getProperty("olympus.test.labCase", "scout").split(",")));
    }

    private static int budget(String name) { return Integer.getInteger("olympus.test.labTicks", name.equals("grove") ? 14_000 : 6000); }

    @Override public int limit() { return cases.stream().mapToInt(name -> budget(name) + 400).sum(); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (scene == null) {
            scene = new CrewStockScene(cases.get(next), new BlockPos(200 + 8000 * next, -51, 8), budget(cases.get(next)));
            next++;
        }
        try {
            if (!scene.tick(server, command)) return false;
        } catch (AssertionError error) {
            Olympus.LOG.info("LAB_FAILED case={} {}", cases.get(next - 1), error.getMessage());
            failed.add(cases.get(next - 1));
        }
        scene.close(server);
        scene = null;
        if (next < cases.size()) return false;
        if (!failed.isEmpty()) throw new AssertionError("Not finished: " + failed);
        return true;
    }
}
