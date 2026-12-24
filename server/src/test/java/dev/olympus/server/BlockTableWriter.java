package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.Property;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Builds controller/src/blocks.json from the vanilla registry: what survival can obtain, place and wants in a design. */
final class BlockTableWriter {
    private static final List<String> COLOURS = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
            "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
    private static final Pattern COLOUR = Pattern.compile("(?:" + String.join("|", COLOURS) + ")_(.+)");

    /** Never an item in survival, only a passing state, or something no building should contain. */
    private static final Set<String> LEFT_OUT = Set.of(
            // The game or a creative player makes these.
            "bedrock", "barrier", "light", "structure_block", "structure_void", "jigsaw", "test_block", "test_instance_block",
            "spawner", "trial_spawner", "vault", "end_portal_frame", "budding_amethyst", "reinforced_deepslate",
            "petrified_oak_slab", "frogspawn", "chorus_plant", "suspicious_sand", "suspicious_gravel", "player_head",
            "player_wall_head", "chiseled_soulshale",
            // Dangerous, singular or far too dear to build with.
            "tnt", "powder_snow", "wither_rose", "sweet_berry_bush", "dragon_egg", "beacon", "conduit", "heavy_core",
            "lodestone", "netherite_block", "ancient_debris", "diamond_block", "emerald_block", "respawn_anchor",
            "potent_sulfur", "creaking_heart", "turtle_egg", "sniffer_egg", "dried_ghast",
            // Villagers own their bell, and nobody can craft one.
            "bell",
            // Melts, breaks or dies where a house stands.
            "ice", "brittle_ice", "ice_crystal", "icicle", "seagrass", "kelp", "sea_pickle", "lily_pad", "sugar_cane",
            "chorus_flower", "nether_wart", "cocoa", "torchflower_crop", "pitcher_crop", "melon_stem", "pumpkin_stem",
            "wet_sponge", "sponge", "cave_vines", "weeping_vines", "twisting_vines", "cobweb",
            // Turns into its other form at dusk and at dawn.
            "open_eyeblossom", "closed_eyeblossom", "potted_open_eyeblossom", "potted_closed_eyeblossom",
            // Falls apart after one night.
            "straw_bed",
            // The crew's own climbing gear is taken down again.
            "scaffolding",
            // Faces come from neighbours. The drawing language has no word for them.
            "vine", "glow_lichen", "resin_clump", "sculk_vein", "pale_hanging_moss", "sulfur_spike",
            // Machine parts. A drawing cannot say what they should do.
            "piston", "sticky_piston", "observer", "repeater", "comparator", "redstone_wire", "tripwire", "tripwire_hook",
            "detector_rail", "activator_rail", "powered_rail", "rail", "sculk_sensor", "calibrated_sculk_sensor",
            "sculk_shrieker", "sculk_catalyst", "sculk", "crafter", "trapped_chest", "chipped_anvil", "damaged_anvil",
            "cake");

    private static final Set<String> CHOICES = Set.of("facing", "half", "axis", "type", "hinge", "open", "hanging", "face",
            "layers", "lit", "candles", "flower_amount", "segment_amount", "rotation", "vertical_direction");

    private static final List<String> WOODS = List.of("dark_oak", "pale_oak", "oak", "birch", "spruce", "jungle", "acacia",
            "mangrove", "cherry", "poplar", "bamboo", "crimson", "warped");

    /** First match wins. */
    private static final Map<String, Pattern> FAMILIES = new LinkedHashMap<>();
    static {
        family("honey", ".*candle|bee_nest|beehive|honey.*");
        family("purpur", "purpur.*|end_rod|.*shulker_box");
        family("wool", ".*_wool|.*_wool_(?:stairs|slab)|.*_carpet(?<!moss_carpet)|.*_(?:wall_)?banner|.*_bed|loom");
        family("clay", ".*terracotta|bricks|brick_.*|clay|flower_pot|decorated_pot");
        family("dyes", ".*_stained_glass(?:_pane)?|.*_concrete(?:_powder|_stairs|_slab)?");
        family("glass", "glass|glass_pane");
        family("amethyst", ".*amethyst.*|tinted_glass");
        family("copper", ".*copper.*|.*lightning_rod");
        family("iron", "iron_.*|raw_iron_block|lantern|anvil|cauldron|hopper|heavy_weighted_pressure_plate|blast_furnace"
                + "|smithing_table|stonecutter");
        family("gold", "gold_block|raw_gold_block|light_weighted_pressure_plate");
        family("quartz", ".*quartz.*|daylight_detector");
        family("nether_brick", ".*nether_brick.*|brewing_stand");
        family("prismarine", ".*prismarine.*|sea_lantern");
        family("end_stone", "end_stone.*");
        family("blackstone", ".*blackstone.*");
        family("basalt", ".*basalt");
        family("resin", ".*resin.*");
        family("pale_oak", "pale_moss_.*");
        family("mushroom", ".*mushroom.*|mycelium");
        family("red_sand", "red_sand|.*red_sandstone.*");
        family("sandstone", "sand|.*sandstone.*");
        family("deepslate", ".*deepslate.*");
        family("tuff", ".*tuff.*");
        family("mud", "mud|packed_mud|mud_brick.*");
        family("mangrove", "muddy_mangrove_roots");
        family("calcite", ".*calcite.*");
        family("sulfur", ".*sulfur.*");
        family("cinnabar", ".*cinnabar.*");
        family("dripstone", ".*dripstone.*");
        family("andesite", ".*andesite.*");
        family("diorite", ".*diorite.*");
        family("granite", ".*granite.*");
        family("moss", "mossy_.*|moss_.*|.*azalea.*|spore_blossom|.*dripleaf|hanging_roots|rooted_dirt");
        family("snow", "snow.*");
        family("ice", ".*packed_ice.*|blue_ice");
        family("ocean", "dried_kelp_block|dead_.*coral.*");
        family("froglight", ".*froglight");
        family("obsidian", "obsidian|crying_obsidian|ender_chest");
        family("diamond", "enchanting_table|jukebox");
        family("books", "bookshelf|chiseled_bookshelf|lectern|cartography_table");
        family("redstone", "redstone_.*|note_block|target|dispenser|dropper");
        family("coal", "coal_block|campfire");
        family("lapis", "lapis_block");
        family("bone", "bone_block");
        family("slime", "slime_block");
        family("nether", "netherrack|soul_.*|magma_block|glowstone|nether_wart_block");
        family("cactus", ".*cactus.*|dead_bush|.*dry_grass");
        family("farm", "hay_block|.*pumpkin|jack_o_lantern|melon|composter|farmland|wheat|carrots|potatoes|beetroots");
        family("ground", "dirt|coarse_dirt|grass_block|podzol|gravel|dirt_path");
        family("workshop", "crafting_table|chest|barrel|furnace|smoker|torch|wall_torch|ladder|lever|grindstone|fletching_table");
        family("stone", "stone.*|cobblestone.*|smooth_stone.*|cracked_stone_bricks|chiseled_stone_bricks");
        family("flowers", "dandelion|golden_dandelion|torchflower|poppy|blue_orchid|allium|azure_bluet|.*tulip|oxeye_daisy"
                + "|cornflower|lily_of_the_valley|sunflower|lilac|rose_bush|peony|pitcher_plant|pink_petals|wildflowers"
                + "|short_grass|tall_grass|.*fern|bush|red_shrub|firefly_bush|leaf_litter");
    }
    private static void family(String id, String names) {
        var pattern = Pattern.compile(names);
        FAMILIES.merge(id, pattern, (a, b) -> Pattern.compile(a.pattern() + "|" + b.pattern()));
    }

    private BlockTableWriter() {}

    public static void main(String[] args) throws Exception {
        Files.writeString(Path.of(args[0]), table());
    }

    /** One line per block, so that a change shows up as a readable difference. */
    static String table() {
        var out = System.out;
        var err = System.err;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        System.setOut(out); // The bootstrap redirects both streams into its log.
        System.setErr(err);
        var byFamily = new LinkedHashMap<String, List<String>>();
        for (var family : BlockFamilies.all()) byFamily.put(family.id(), new ArrayList<>());
        var homeless = new ArrayList<String>();
        for (var block : BuiltInRegistries.BLOCK) {
            String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
            if (left(id, block)) continue;
            String family = familyOf(id);
            if (family == null) { homeless.add(id); continue; }
            byFamily.get(family).add(row(id, block, family));
        }
        if (!homeless.isEmpty()) throw new IllegalStateException("No family for " + homeless);
        var lines = byFamily.values().stream().flatMap(List::stream).toList();
        return "{\n" + String.join(",\n", lines) + "\n}\n";
    }

    private static boolean left(String id, Block block) {
        return LEFT_OUT.contains(id) || block instanceof AirBlock || block instanceof LiquidBlock || block instanceof CommandBlock
                || block instanceof InfestedBlock || id.startsWith("infested_") || block instanceof BaseFireBlock
                || block instanceof AbstractSkullBlock || block instanceof SaplingBlock || block instanceof CandleCakeBlock
                || id.endsWith("_ore") || id.endsWith("_golem_statue")
                || id.startsWith("potted_") && potted(id) == null
                || block.asItem() == net.minecraft.world.item.Items.AIR && !id.startsWith("potted_")
                || id.endsWith("_cauldron") || id.endsWith("_vines_plant") || id.endsWith("dripleaf_stem")
                || id.contains("coral") && !(id.startsWith("dead_") && id.endsWith("_block"))
                || id.endsWith("mangrove_propagule") || id.endsWith("amethyst_bud");
    }

    /** The plant of a potted block. Saplings are fine in a pot, where they never grow. */
    private static String potted(String id) {
        String plant = id.substring("potted_".length()).replace("azalea_bush", "azalea");
        return plant.equals("wither_rose") ? null : plant;
    }

    private static String familyOf(String id) {
        if (id.startsWith("potted_")) {
            String plant = potted(id);
            return plant.equals("bamboo") || plant.endsWith("_sapling") || plant.equals("mangrove_propagule")
                    ? wood(plant) : familyOf(plant);
        }
        if (id.endsWith("_poplar_leaves")) return "poplar";
        String wood = wood(id);
        if (wood != null) return wood;
        for (var e : FAMILIES.entrySet()) if (e.getValue().matcher(id).matches()) return e.getKey();
        return null;
    }

    private static String wood(String id) {
        String bare = id.startsWith("stripped_") ? id.substring("stripped_".length()) : id;
        for (var wood : WOODS) if (bare.equals(wood) || bare.startsWith(wood + "_")) return wood;
        if (id.equals("shroomlight")) return "crimson";
        if (id.equals("nether_sprouts")) return "warped";
        return null;
    }

    private static String row(String id, Block block, String family) {
        String item = id.startsWith("potted_") ? potted(id) : switch (id) {
            case "farmland", "dirt_path" -> "dirt"; // Worked from dirt with a hoe or a shovel.
            default -> BuiltInRegistries.ITEM.getKey(block.asItem()).getPath();
        };
        var line = new StringBuilder("\"" + id + "\":{\"item\":\"" + item + "\",\"family\":\"" + family
                + "\",\"shape\":\"" + shape(id, block) + "\",\"props\":{");
        String comma = "";
        for (var property : block.getStateDefinition().getProperties()) {
            var values = choices(id, block, property);
            if (values.size() < 2) continue;
            line.append(comma).append('"').append(property.getName()).append("\":[\"").append(String.join("\",\"", values)).append("\"]");
            comma = ",";
        }
        line.append('}');
        int light = block.defaultBlockState().getLightEmission();
        if (light > 0) line.append(",\"light\":").append(light);
        if (block instanceof FallingBlock) line.append(",\"falls\":true");
        return line.append('}').toString();
    }

    private static <T extends Comparable<T>> List<String> choices(String id, Block block, Property<T> property) {
        String name = property.getName();
        if (!CHOICES.contains(name)
                || name.equals("half") && !(block instanceof StairBlock) && !(block instanceof TrapDoorBlock)
                || name.equals("type") && !(block instanceof SlabBlock)
                || name.equals("open") && !SchematicRules.woodenOpening(id) && !(id.contains("copper") && id.endsWith("door"))
                || name.equals("lit") && !(block instanceof CampfireBlock) // A candle needs a lighter, which no crew carries.
                || name.equals("facing") && block instanceof HopperBlock) return List.of(); // Sideways needs a neighbour to click.
        var values = new ArrayList<String>();
        values.add(property.getName(block.defaultBlockState().getValue(property)));
        for (var value : property.getPossibleValues()) {
            String text = property.getName(value);
            if (!values.contains(text)) values.add(text);
        }
        // Set down facing the floor, these want a click from under the floor.
        if (name.equals("facing") && (block instanceof BarrelBlock || block instanceof DispenserBlock || block instanceof ShulkerBoxBlock))
            values.remove("down");
        // Quarter turns are enough for signs and banners, and a rotated drawing keeps them exact.
        if (name.equals("rotation")) values.removeIf(v -> Integer.parseInt(v) % 4 != 0);
        return values;
    }

    private static String shape(String id, Block block) {
        return switch (block) {
            case StairBlock ignored -> "stairs";
            case SlabBlock ignored -> "slab";
            case WallBlock ignored -> "wall";
            case FenceBlock ignored -> "fence";
            case FenceGateBlock ignored -> "gate";
            case DoorBlock ignored -> "door";
            case TrapDoorBlock ignored -> "trapdoor";
            case IronBarsBlock ignored -> id.endsWith("_pane") ? "pane" : "bars";
            case ChainBlock ignored -> "chain";
            case LanternBlock ignored -> "lantern";
            case BaseTorchBlock ignored -> "torch";
            case LadderBlock ignored -> "ladder";
            case AbstractBedBlock ignored -> "bed";
            case CarpetBlock ignored -> "carpet";
            case MossyCarpetBlock ignored -> "carpet";
            case FlowerPotBlock ignored -> "pot";
            case LeavesBlock ignored -> "leaves";
            case VegetationBlock ignored -> "plant";
            case SporeBlossomBlock ignored -> "plant";
            case HangingRootsBlock ignored -> "plant";
            case ShelfMushroomBlock ignored -> "plant";
            case CactusBlock ignored -> "plant";
            case BambooStalkBlock ignored -> "plant";
            case BigDripleafBlock ignored -> "plant";
            default -> !Block.isShapeFullBlock(block.defaultBlockState().getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO))
                    ? "other" : block instanceof RotatedPillarBlock ? "column" : "cube";
        };
    }
}
