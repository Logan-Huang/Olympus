# Play with the crew

## Choose a design workflow

* **Design studio** can run with the server stopped. Select an architect, describe a manor, click **Generate** and adjust the roof, skyline, facade or planting. Export a [Sponge v3 schematic](SCHEMATICS.md). Open a snapshot or use live player sightings for the optional terrain fit. This workflow has no permission to alter the world.
* **Projects** uses real survival builders. Start with the 5 × 5 medieval house described below. For a larger site select **Forest lodge** and review the materials before choosing **Build preview**. In the console use `olympus house lodge 15 9 spruce -1` followed by `olympus build Atlas Hermes Athena`. A well-stocked crew can finish sooner. Empty workers may still be gathering after dusk.

## Visit the house built in testing

On the development Mac, keep the checkout in place. Double-click **Visit medieval house.command** in `distribution/dist`. This private shortcut requires the previously accepted localhost development EULA, a full JDK 25, the built app, the compiled controller, the private Ollama cache and the captured world. Those local files are outside Git. The installer does not include the world or consent.

The shortcut starts a private model server on 127.0.0.1 port 11434 with cloud processing disabled, then launches a **copy** of the seed 1 save on port 25565. It automatically joins Atlas, Hermes and Athena. The original door is at **161, 71, 149**. Each visit reuses the working copy in `.work/house-lab`. Your changes there persist. The reference copy in `.work/ai-house` stays unchanged. Opening the shortcut twice or while another server is listening on the same port can prevent startup.

In the terminal try `@Athena What should we add to the house?`, `@crew How are you?`, or `status`. Type `stop` to save and shut down both services. For a human visit, use a signed-in Minecraft Java 26.4 client and **Multiplayer → Direct Connection → 127.0.0.1:25565**. The server verifies player accounts. It does not need a modded client. A new player appears at normal world spawn. Use the door coordinates to find the house. The crew finished before nightfall, without torches. Bring lighting before exploring at night.

## Visit the forest lodge trial

On the same development Mac, **Visit forest lodge.command** uses the same terminal controls and models in a separate test installation. Join at `127.0.0.1:25565` with only one shortcut running. The north entrance is at **0, −60, 1**. This is a copy of a disposable flat test world with the original planted grove, exposed stone and mob spawning disabled. The crew started with empty inventories and completed the lit 500-placement lodge. The smoke mod is absent from the visitor server. The first launch creates a persistent working copy at `.work/lodge-lab`, leaving the reference at `.work/lodge-trial` alone. This is distinct from the normally generated medieval house visit above.

## Start your own world

On that Mac the **Play with local models.command** shortcut starts the private model service and opens the desktop app. First-run preferences select Qwen3 0.6B for most slots and Qwen2.5 1.5B for Athena and Hephaestus. Saved choices take precedence. Leave the Terminal window open and quit the app when finished. The bundled app has a separate first-run consent screen and a separate save. The desktop app alone also works with your own running local Ollama installation or with no models at all.

On a fresh checkout, see the [package guide](../distribution/README.md) or [development instructions](../README.md). To use your own Ollama service, download the models into that service and run it locally. Keep it on loopback. In **AI providers** select the observed local tags for each player. Do this before starting the server. An assignment uses the permanent slot, so renaming Atlas does not reassign the model. See [the provider guide](PROVIDERS.md) for separate, optional account-based routes.

In **Agents**, bring three players online. In **Messages**, ask Athena to design a house. Start small, for example `Design a 5x5 medieval oak house`. The server checks the design and prepares a preview. In **Projects**, review the materials and inspect the roof and entrance before committing the crew. Projects need three distinct idle players, on the ground in the Overworld and within 24 blocks of the leader.

The development console equivalents are below. Wait for the logins before asking for a design. Wait for the approved preview before building. Add a leading slash in an authorized Minecraft client.

```text
olympus spawn Atlas
olympus spawn Hermes
olympus spawn Athena
olympus architect Athena Design a Nordic 7x6 house in spruce with terrain alignment
olympus project
olympus build Atlas Hermes Athena
olympus group talk What are you doing?
olympus project
```

For direct operation without a controller, replace the design request with `olympus house nordic 7 6 spruce -1`. The last argument permits rotation to suit the site. The crew can fill up to 12 one-block low spots. It still needs visible load-bearing ground, a clear approach and enough room to stand and work. A wood preference can change when builders gather another local species. A small building can still take several minutes of daylight. Check [dimensions, costs and evidence](ARCHITECTURE_TRIALS.md) before starting.

Chat has no movement or construction authority. A dedicated design changes a preview. A new physical order can replace work and interrupt a project. `olympus stop` cancels active inputs, pending joins and queued expansion immediately. Players stay in survival and remain vulnerable. `olympus resume` permits new orders. Use plain `stop` in the server console to save and exit.

## Expand a settlement

Set three idle agents to civilization mode and use `olympus expand 1` to queue one new house, or up to five. With no previous project and no queued expansion, three civilization agents can independently choose a starter shelter. An active project or preview takes priority. The settlement keeps placement receipts for the most recent 32 completed buildings and selects a style that is missing locally. A project start spends one authorization, even if later work halts. Clear unused authorizations with `olympus expand 0`. Queued starts never survive restart. Verify the surrounding area and configure protected boxes before unattended work.

Use `olympus maintain Athena true` to permit limited civilization-mode maintenance for this session. Each repair needs an observed gap and matching planks. A receipt does not establish the current condition of a structure. A handoff needs a designated, visible single chest. After a successful directed transfer between civilization agents, [limited peer follow-up](DECISIONS/0005-player-inference.md) can occur. Stop or pause before changing a work site or its storage.

## Outdoor work and furnishings

The command is `olympus works <alias> <kind> <x> <y> <z> <direction> <length>`. Use the first cell at **standing height** and a cardinal direction. Length is 1–12 unless noted. Provide a flat, clear work lane on the right when looking along the row. For example, an eastward row needs a clear lane to the south. The builder must see the starting surface. Place the required materials in the player's inventory through ordinary survival actions or a chest handoff first.

| Kind | Requirements and result |
| --- | --- |
| road | A shovel with one use per dirt or grass tile. Each tool use must produce a dirt path. |
| garden | A hoe with enough durability and one wheat seed per cell. Choose a row beside water. The builder tills and sows it. |
| bridge | The first cell is above the gap. Use one plank per air cell between two visible, level banks. The builder crouches over each edge and crosses on foot. |
| wall | Cobblestone columns alternate between three and two blocks tall. |
| bench | One wooden stair per seat facing the work lane. |
| lamps | Two vertical logs and one torch at the first cell and every fourth cell after that. |
| workshop | Length 3. One crafting table, one plank, one torch and one chest. |
| balcony | Width 5 or 7, three cells deep with two ladder rungs to the right of the center opening. Supply five logs, three times the width in planks, twice the width plus one in fences, two ladders and one temporary dirt support. Keep the approach clear. |
| porch | Length 5 or 7. Four logs, length plus two planks and two torches. Align with the outside of the facade and keep the work lane on the outward side. |

A refusal, interruption or obstruction leaves actual placed blocks intact. Check the reason under **Agents** or use `olympus inspect Apollo`. A partially built site needs inspection before a new attempt. The game never refunds consumed stock. Standalone outdoor jobs are separate from the house repair journal.
