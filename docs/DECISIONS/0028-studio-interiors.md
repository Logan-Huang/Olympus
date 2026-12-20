# 0028 · Studio interiors and design checks

Accepted December 19, 2026

An owner's generated cottage, Emberridge Cottage, had no bed. A fence, window sills and flowers blocked the door of its second building, and the rooms were nearly bare. These were not one-off faults. The composer had one fixed bed spot that a corner tower could fill, and it never furnished outbuildings. It set outbuildings three blocks behind the house with a north door that faced the house's back wall. It added sills, plinth stairs and flowers in that gap without checking doors. Each house got the same six-block row of furniture, one carpet line and one lantern. Across 672 composed designs, 27 % had no reachable bed and 7.7 % had a blocked door. 6.4 % had a door that no one could walk to from the street.

Interiors now come from a closed set of kits, as the buildings do in [0024](0024-studio-concepts.md). `desktop/src/studio/interiors.ts` defines:

- five palettes: rustic, cottage, coastal, modern and royal. The modern palette gives each room its own accent colour.
- five floor patterns: boards, checker, border, tiles and stripes. Each has a contrasting strip along the walls.
- eight room kits: lounge, dining, bedroom, kitchen, library, bar, workshop and garden. The composer also uses hall and studio kits.
- multi-block pieces: L-shaped sofas, a sunken pool, planters, long tables with place settings, a bar with stools, beds with nightstands, book walls, a fireplace, window boxes, lamps, banners and hanging lanterns on chains.

Each piece is a template of survival-obtainable blocks with a footprint and the cells it must leave free. A piece is placed only where the cell behind a wall piece is solid and where every free cell in the room stays reachable from an entry. Entries and the cells inside them stay clear.

The composer finds rooms by walking from each ground door. It cuts doorways through inner walls into any closed part of the house, and it places ladders against outer walls to reach upper floors. The bedroom goes in a quiet room. If there is no quiet room, it goes in the main room. The main room always gets a feature piece. Outbuildings face an open yard joined to the street, and if they are shut in they also get a back door. A path to each door is planned around buildings, and clutter is cleared from both sides of every door.

`desktop/src/studio/audit.ts` checks every composed plan, whether its concept came from the local designer, the owner's settings or Astra:

- At least one bed has both halves, a floor beneath it and a free cell beside it that can be reached on foot.
- Both sides of every door and doorway are clear at foot and head height, with a floor.
- Every door and doorway can be reached on foot from the plot entrance.

`checkedConcept` throws `DesignCheckError`, which carries these reasons, and the Studio shows the reason instead of the design. The preview and export then use the survival frame.

The concept code gains three optional parts, giving `…/features/palette/floor/rooms`. An example is `manor/l/hip/pyramid/2/0/tall/trimmed/porch+lanterns/modern/checker/lounge+dining+bar`. Saved nine-part codes still compose with defaults for the archetype and theme. When the controller asks Astra for a concept, the schema requires the palette, the floor and up to three unique room kits, all closed zod enums. The prompt asks for distinct, fully furnished rooms. It also tells the model that the desktop always adds a bedroom with a bed and joins buildings through open doorways. `Protocol.concept` accepts the same closed sets. If the longest finish and the longest code would push the receipt past the inbox's 320 characters, the server drops only the interior parts. The desktop then furnishes the design from its defaults. The interior uses its own random stream, so choosing a palette, floor or rooms never moves a wall.

Consequences: interiors add blocks to the preview and the export, but survival Projects builds still use the tested frame. All 672 surveyed designs and 1,500 random concepts pass the checks. The interior tests set minimum levels for furnishing, variety, light and patterned floors. VerifyStudio checks samples against the 26.4 registry for support, attachment and two-block pairs. A new kit, palette or pattern needs coordinated changes in `desktop/src/studio/concept.ts`, `controller/src/concept.ts` and `Protocol.concept`. Its pieces also need footprints that keep beds, doors and paths clear.
