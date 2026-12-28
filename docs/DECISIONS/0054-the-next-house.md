# 0054 · The next house

Accepted December 26, 2026. Extends [0046](0046-building-crews.md).

After ten minutes of life most of a crew is down for diamonds, and the chests hold bread and four boards. Whoever ordered a house then got six builders out of 25, who began with nothing. The numbers are in [progress](../PROGRESS.md#the-order-after-ten-minutes-of-life), and [which version each of them belongs to](../PROGRESS.md#which-version-in-which-case).

## Who is called

A house that a player has ordered calls the miners up. This takes back a rule made on purpose the day before: a trip down a mine came before a house, and anybody on one was not asked at all.

- Everybody up on the ground goes first. A call goes out only when none of them has just come, at most once in 20 ticks.
- The nearest miners come first, and only as many as the site has work for. Whoever would arrive after the house is half done stays down. So does whoever comes out more than 96 blocks from the site.
- An order of a player, a fight, a meal, a talk and a diamond that somebody has begun with go first. Somebody who is paused or works for a project is not asked.
- They leave between two blocks and take the way that they know, as with a full pack.
- A miner whom the site has just sent away for want of work, or who did not get there, is left alone for a while.
- Whoever ordered the house reads once how many are coming.
- Houses that the crew builds for itself call nobody.

The stones in the packs of those on their way count for the site as on the way, as long as they keep coming. Without that the site sent its first six to the rock for 64 each, while the miners had some 2,000 with them.

`MinerCall` holds the choice without any state of the world. `AgentManager.callMiners` makes one pass over the residents for it.

## The stock

While nobody waits for a house, residents bring raw material for the next one into the boxes of a finished house (`Stockpile`).

- At most a third of the crew at once, and half as many of those who still need a diamond pickaxe. They have their tools and armor, 14 health and 14 food, and it is day. No house is being built nearby.
- One trip is one load of 64, or two for whoever leaves for the trees before tick 5,000 of the day. Then everybody is asked anew. Nobody has this as a job, and nothing is remembered about anybody.
- The goal is 500 logs and 96 sand, about one lodge. What all residents have in their packs counts, so that no tree falls for nothing.
- The logs are of one kind. The architect gets to know of which wood the crew has and knows most, and the crew gathers the kind that the same count names. With our own versions of that morning one house was drawn in birch with 131 logs of it at hand and a slope full of oak, and another in oak with 282 logs of birch in the boxes.
- As long as fewer than 512 stones lie there, two residents at a time dig them out of a pit beside the houses, two loads each. It is the same kind of pit as beside a building site. Whoever is at the next site closes it, at the sign-off at the latest.
- Stone and glass burn ahead, up to 200 and 96 pieces, in a row of at most eight furnaces outside one house of the village (`Hearth`). Whoever brings a load there fills the row in one round and goes, and the next one takes out what is done. Nobody waits at it, walks there only to look, or comes after dusk. Coal burns first, then boards of another wood than the next house needs.
- From the order on one of the crew goes past that row, takes out everything, raw pieces as well, and brings it to the site (`HearthRun`). Without that the first 150 stones came with two who had tidied the furnaces away by chance. After a restart nobody knows what lies in the row. A furnace that nobody has opened since is worth the way and counts for nothing until then.
- At least half of the boxes stay free for everything else.
- Trees and sand within 48 blocks of a finished house stay there, for the look and for the next house. Only when nobody knows a tree farther off may one look for more nearby.

A site takes from there what its blocks are made of, and not only finished blocks of the plan (`HouseStock`): logs, cobblestone, sand, coal and tools. Chests in a house of the settlement count too, with three stacks each, since one visitor at a time enters. Private storage stays private. Whoever carries stones for the fire lights it before going to the chests.

Who goes there is asked before the walk to the site, and not at the site (`StoreShares`). The deal waits until nobody new has come for three ticks, 24 at the most. Everybody who has at most 16 blocks more to walk takes a stack, then a second and a third, and what is left goes at once to others in twos, the shortest way round first. A pack that holds much of a kind already gets less of it. Nobody gets three kinds that the whole crew waits for as long as somebody else goes, stairs and slabs are halved, logs go in shares of 16 and boards of 32 to all who carry something anyway. With one or two people to go they take everything. A load whose carrier comes no nearer for 100 ticks is for the next one.

One of the crew goes straight to look at the ground. Nobody sets out for the trees or the rock for what lies in a house of the crew or is on its way from there. The store and a tree are compared by the way and by how much one brings on it, so a tree at the site is still right for a few logs. The numbers are in [progress](../PROGRESS.md#what-a-player-notices).

## Consequences

- A diamond trip ends sooner when a player orders a house. The way up is the dangerous part of it, see [open](../PROGRESS.md#open-after-december-26).
- The first house of a new world gets nothing from the stock. There is no house yet to put anything into.
- It did not cost more trees near the houses: within 50 blocks there were 84 before ten minutes of life and 63 after with the first form of the stock, 93 and 60 without it. One run each.
- A house of deepslate, sandstone or terracotta gets only its panes from the row, and the burnt stone waits for another one.
- Gathering takes time from the crew's own work: in the first run with stones and furnaces as well some 56,000 builder ticks in ten minutes, against 38,000 in our own runs of that morning without them†.
