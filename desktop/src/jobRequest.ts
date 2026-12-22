/** Only the key crosses the local control boundary after explicit confirmation. */
export const jobs = {
  water_chest: ['Deliver a water bucket', 'Collect or smelt iron, fill a bucket and stock a crew chest. May mine, cut timber and place a chest.'],
  water: ['Fetch water', 'Prepare a bucket and collect source water from a visible bank.'],
  sort: ['Sort inventory', 'Merge plain stacks and organize the pack and hotbar. Custom items stay in place.'],
  sort_chest: ['Sort delivery chest', 'Organize a visible crew delivery chest from this session.'],
  fish: ['Fish from shore', 'Bring a rod or materials to make one and stand near open water.'],
  tame: ['Tame an animal', 'Offer food to a nearby wild wolf, cat or parrot. The agent becomes its owner.'],
  tame_wolf: ['Tame a wolf', 'Bring bones. Taming can take several attempts.'],
  tame_cat: ['Tame a cat', 'Bring raw cod or salmon. Wait for a wild cat to approach.'],
  tame_parrot: ['Tame a parrot', 'Bring seeds and approach a wild parrot.'],
  redstone: ['Build an automatic smelter', 'Bring three hoppers, a furnace, barrel, comparator, repeater and redstone lamp. Needs a clear site.'],
  mob_farm: ['Build a mob trap', 'Build a turtle egg lure with a soul campfire and hopper. Needs passing zombies and a clear site. Keep off the ramp.'],
  gold_farm: ['Build an automatic gold farm', 'Dig two collector slots. Install a turtle egg lure, wither rose and hopper near passing zombified piglins. The trap can hurt players.'],
  nether: ['Go to the Nether', 'Use a lit portal in view or one the crew remembers. Otherwise gather the kit, find lava and build one, which can take most of a day. Arrival can be dangerous.'],
  overworld: ['Return to the Overworld', 'Walk back to the portal and through it.'],
  barter: ['Barter with a piglin', 'Wear gold armor and spend a gold ingot near an adult piglin.'],
  netherite: ['Craft a netherite ingot', 'Prepare four scraps and four gold ingots. Mining ancient debris needs a diamond or netherite pick.'],
  mending: ['Buy a Mending book', 'Look for a librarian or use a lectern with an unemployed villager. A successful trade spends emeralds and a book.'],
  trading_hall: ['Build a trading hall', 'Set up two lit workstations with lecterns. Villagers need access to the stalls.'],
  beacon: ['Craft a beacon', 'Bring a Nether star, three obsidian and five glass or sand to smelt.'],
  nether_portal: ['Build a Nether portal', 'Craft or mine a diamond pick, a bucket and iron. Search on foot for water, gravel and a lava pool, then carry ten obsidian back and light a portal where the job began.'],
  blaze_rods: ['Fetch seven blaze rods', 'Reach the Nether, building a portal if needed, and look for a fortress. Fights blazes with a shield, sword and bow. Comes home hurt at four hearts. The Nether can kill.'],
  ender_pearls: ['Hunt endermen for pearls', 'Needs combat on, a sword and 11 cobblestone or dirt for a roofed stance. Waits for dark and gets 12 pearls.'],
  eyes_of_ender: ['Craft eyes of ender', 'Grinds carried blaze rods to powder and crafts 12 eyes from carried pearls.'],
  stronghold: ['Find the stronghold', 'Uses two eye bearings to estimate X and Z, then digs a stair and searches for the portal room. Bring spare eyes and a durable pickaxe.'],
  end_portal: ['Light the End portal', 'Fills every empty frame in a visible portal room with carried eyes. Refuses if the eyes are too few.'],
  enter_end: ['Go to the End', 'Uses a portal room in view, or works through blaze rods, pearls, eyes and the stronghold first. That is a long trip with several fights. The dragon waits on arrival.'],
  end_crystals: ['Shoot exposed End crystals', 'Use a bow and arrows from the current position in the End. Only clear shots from outside the blast radius. Crystals explode and can damage nearby builds.'],
  enchanting_table: ['Set up an enchanting table', 'Crafts the table from a book (or paper and leather), two diamonds and four obsidian and places it two blocks ahead with carried bookshelves around it. Needs a clear, level five by five patch for shelves.'],
  enchant: ['Enchant gear', 'Enchants the best plain sword, pickaxe, armor piece or bow it carries or wears at a visible table. Spends its own lapis and experience levels on the best offer it can afford.'],
  brew_fire_resistance: ['Brew fire resistance', 'Brews three potions from nether wart and magma cream. Needs glass or bottles, visible water, and a brewing stand or a blaze rod and cobblestone.'],
  brew_long_fire_resistance: ['Brew long fire resistance', 'Fire resistance with redstone added for eight minutes.'],
  brew_healing: ['Brew healing', 'Brews three potions from nether wart and a glistering melon slice (a melon slice and eight gold nuggets). Needs glass or bottles, visible water and a stand.'],
  brew_strong_healing: ['Brew strong healing', 'Healing with glowstone dust added for twice the health.'],
  brew_strength: ['Brew strength', 'Brews three potions from nether wart and blaze powder. Needs glass or bottles, visible water and a stand.'],
  brew_long_strength: ['Brew long strength', 'Strength with redstone added for eight minutes.'],
  brew_strong_strength: ['Brew strong strength', 'Strength with glowstone dust added for a stronger blow.'],
} as const;

export type Job = keyof typeof jobs;
export function isJob(key: string): key is Job { return Object.hasOwn(jobs, key); }

const requests: readonly [Job, RegExp][] = [
  ['water_chest', /^(?:get|fetch|collect|bring|make|craft) (?:me |us )?(?:a |one |the )?(?:water bucket|bucket of water)(?: and)? (?:(?:put|place|store|leave|drop|deposit) (?:it )?)?(?:in|into|inside) (?:a |the |our )?chest$/u],
  ['water', /^(?:get|fetch|collect|bring|make|craft) (?:me |us )?(?:a |one |the )?(?:water bucket|bucket of water)$/u],
  ['sort', /^(?:sort (?:your )?(?:items|inventory)|organize your inventory)$/u],
  ['sort_chest', /^sort (?:the )?(?:delivery )?chest$/u],
  ['fish', /^(?:fish|fishing|catch (?:a |some )?fish)$/u],
  ['tame', /^tame (?:an animal|a pet)$/u],
  ['tame_wolf', /^tame a (?:wolf|dog)$/u],
  ['tame_cat', /^tame a cat$/u],
  ['tame_parrot', /^tame a parrot$/u],
  ['redstone', /^(?:build|make|set up) (?:a |an |the )?(?:(?:complex )?redstone (?:machine|contraption)|(?:automatic |auto[- ]?|automated )smelter)$/u],
  ['mob_farm', /^(?:build|make|construct|set up) (?:a |an |the )?(?:automatic |auto |hostile )?mob farm$/u],
  ['gold_farm', /^(?:build|make|construct|set up) (?:me |us )?(?:a |an |the )?(?:automatic |auto |automated )?gold farm$/u],
  ['nether', /^(?:(?:let'?s (?:all )?(?:go |head |travel )?)?(?:(?:travel|head|come|run|get|move|jump|walk|hop|come with me) )?(?:in)?to the nether(?: with (?:me|us)| together| now)?|(?:take|bring|lead|guide|get) (?:me|us) (?:in)?to the nether|(?:enter|explore|visit) the nether(?: with (?:me|us))?|(?:go |walk |step |come )?(?:through|into|in|use) the (?:nether )?portal(?: with (?:me|us))?)$/u],
  ['overworld', /^(?:return through the portal|(?:come |get |head )?(?:back|home) (?:from|out of) the nether|(?:leave|exit) the nether|(?:come|get) out of the nether|(?:come |head |return )?(?:back )?(?:home )?to the overworld|return (?:home )?from the nether)$/u],
  ['barter', /^(?:trade|barter) with (?:a |the )?piglins?$/u],
  ['netherite', /^(?:get|make|craft|bring|fetch) (?:me |us )?(?:a |one |the )?netherite ingot$/u],
  ['mending', /^(?:get|find|make|set up) (?:me |us )?(?:a |the )?mending (?:villager|librarian|trade)$/u],
  ['trading_hall', /^(?:build|make|construct|set up) (?:a |the )?(?:villager )?trading hall$/u],
  ['beacon', /^(?:get|make|craft|build|bring|fetch) (?:me |us )?(?:a |one |the )?beacon$/u],
  ['nether_portal', /^(?:build|make|light|craft|set up|put up|construct) (?:me |us )?(?:a |an |the |another |our )?(?:new )?(?:nether )?portal(?: to the nether)?(?: for (?:me|us))?(?: (?:here|over here|right here|nearby|near (?:me|us|here|the house|home|base|the base)))?$/u],
  ['blaze_rods', /^(?:get|fetch|bring|collect|gather|farm|hunt) (?:me |us )?(?:some |the )?blaze rods?$/u],
  ['ender_pearls', /^(?:(?:get|hunt|collect|gather|farm|bring|fetch) (?:me |us )?(?:some )?ender ?pearls?|(?:hunt|kill|fight) (?:some )?endermen(?: for (?:ender ?)?pearls)?)$/u],
  ['eyes_of_ender', /^(?:craft|make) (?:me |us )?(?:some |an? )?(?:eyes? of ender|ender eyes?)$/u],
  ['stronghold', /^(?:find|locate|look for|search for) (?:me |us )?(?:the |a |an )?(?:stronghold|end portal)$/u],
  ['end_portal', /^(?:light|fill|activate|open|power) (?:the |an |a )?end portal$/u],
  ['enter_end', /^(?:(?:travel|head|jump) )?(?:in)?to the end$|^enter the end$/u],
  ['end_crystals', /^(?:shoot|destroy|break|take out) (?:the |any |some )?(?:visible |exposed )?(?:end|ender|dragon) crystals?$/u],
  ['enchanting_table', /^(?:make|craft|build|set up|place) (?:me |us )?(?:an |a |the )?(?:enchanting|enchantment) table(?: for (?:me|us))?$/u],
  ['enchant', /^enchant(?: (?:something|your (?:best )?(?:gear|equipment|kit)))?$/u],
  ['brew_long_fire_resistance', new RegExp(`^${brew('(?:long|extended)', 'fire resistance')}$`, 'u')],
  ['brew_fire_resistance', new RegExp(`^${brew('', 'fire resistance')}$`, 'u')],
  ['brew_strong_healing', new RegExp(`^${brew('strong', 'healing')}$|^${brew('', 'healing (?:ii|2)')}$`, 'u')],
  ['brew_healing', new RegExp(`^${brew('', 'healing')}$`, 'u')],
  ['brew_long_strength', new RegExp(`^${brew('(?:long|extended)', 'strength')}$`, 'u')],
  ['brew_strong_strength', new RegExp(`^${brew('strong', 'strength')}$|^${brew('', 'strength (?:ii|2)')}$`, 'u')],
  ['brew_strength', new RegExp(`^${brew('', 'strength')}$`, 'u')],
];

/** "brew a long fire resistance potion" and "make a potion of long fire resistance", as on the server. */
function brew(modifier: string, effect: string) {
  const level = modifier ? `${modifier} ` : '';
  return `(?:brew|make) (?:me |us )?(?:an? |one |some |the |three )?(?:${level}(?:potions? of )?|(?:potions? of )?${level})${effect}(?: potions?)?(?: for (?:me|us))?`;
}

/** User-entered shortcuts only open typed review dialogs. Replies never pass through here. */
export function jobRequest(message:string) {
  const line=message.trim().toLowerCase().replace(/[.?!]+$/u,'').replace(/\s+/gu,' ');
  const words=line.replace(/^(?:(?:can|could|would) (?:we|you) |please )?(?:go )?/u,'');
  const request = line.replace(/,? please$/u, '').replace(/^(?:please )?(?:(?:can|could|would|will) (?:you|someone|somebody|anyone|one of you) )?(?:please )?(?:go )?/u,'');
  if (/^(?:(?:can|could|would|will) (?:we|you guys) )?(?:finish|resume|continue|complete|help finish) (?:building |constructing |work on |working on )?(?:our |the |this )?(?:unfinished |partially built |gallery |rustic |starter |shared |group )?(?:house|home|base|shelter)(?: for (?:me|us))?$/u.test(request))
    return { type: 'continueGallery' } as const;
  const job = requests.find(([,pattern]) => pattern.test(request))?.[0];
  if (job) return {type: 'work', job} as const;
  const logs=/^(?:fetch|collect|gather|get|chop) (?:(?:those|some|the) )?(?:(\d{1,2}) )?(?:wood|logs?|materials)$/u.exec(words);
  if(logs) {
    const count=Number(logs[1]??8);
    if(count>=1&&count<=64) return {type:'gather',count} as const;
  }
  if(/^(?:build|start building) (?:it|this|the (?:preview|plan|house)|the approved plan)$/u.test(words)) return {type:'build'} as const;
  if(/^(?:build|make|construct|design|preview) (?:us )?(?:a |an )?(?:(?:big|giant|large|larger|bigger|small|starter|cozy|rustic|nordic|medieval|modern|japanese|fantasy|greek|gothic|spruce|oak|birch|dark oak|gallery|forest|11 ?(?:by|×|x) ?7|15 ?(?:by|×|x) ?9) ){0,4}(?:house|home|lodge|cabin|cottage|mansion|shelter|base)(?: (?:in|with) (?:oak|spruce|dark oak|birch|covered porches))?(?: for (?:all of us|us|everyone|the crew))?$/u.test(words)) {
    if(!/^(?:design|preview) /u.test(words) && /starter (?:base|shelter)$/u.test(words)) return {type:'base'} as const;
    return {type:'design'} as const;
  }
  return undefined;
}
