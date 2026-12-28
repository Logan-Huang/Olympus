# Progress · December 26, 2026

## December 26 · A house that a player waits for

Goes on from [houses go up faster](#december-25--houses-go-up-faster). Nothing is installed or restarted, and nobody's world was touched. All runs were in disposable worlds with the ordinary rules, no external model and `OLYMPUS_PERFORMANCE=balanced`. Times are ticks from the order, 1,200 to a minute. "Last block" is when the last block lay, "signed" when the crew signed the house off, up to 700 ticks later. The one is never compared with the other. Where neither is named the house is signed. Unless it says otherwise there is one run of each. Two runs of the same version are easily 500 ticks apart, in the table below 7,180 and 6,623 for example.

**What "before" means here.** Three older versions are compared, and [this table](#which-version-in-which-case) says which of them was measured in which case: `ce927572`, the main branch before both deliveries, `7ff5f7c9`, the first delivery, and `e1cbcb037`, our own state of midday on December 26. A whole house always names its version. In a scene "before" is our own state of that day without the one change that the sentence is about. It is neither `ce927572` nor `7ff5f7c9`, unless one of them is named. Commits of side branches are not part of the delivery.

### The order after ten minutes of life

This is what an owner sees. 25 residents have a house, iron tools and armor, and have lived for 12,000 ticks when somebody orders a lodge of 1,240 blocks. The scene hands out that iron before it begins. By their own work only 0 to 2 of the 25 have an iron shovel by the time of the order†. Seed 1, [how to repeat it](TESTING.md#the-order-that-a-player-gives). The delivered version finishes the lodge on seeds 1, 2, 3, 5 and 6. **On seed 4 it does not:** 302 of 1,240 blocks after 20,000 ticks, [for want of oak](#open-after-december-26).

| Order | Version | Plot | 100 | 600 | 1,200 | Last block | Signed | Log |
|---|---|---|---|---|---|---|---|---|
| Dusk | before both deliveries, `ce927572` | into the slope, floor at 68, 148,68,190 | 4,937 | | | | not finished, 582 of 1,240 after 20,000 | r7-main-idle1 |
| Dusk | the same | the same | 4,515 | | | | not finished, 599 of 1,240 after 20,000 | r7-main-idle2 |
| Dusk | first delivery, `7ff5f7c9` | hill, 169,71,181 | 1,148 | 9,195 | 16,700 | 19,752 | 19,997 (16:39) | r6-first-idle |
| Dusk | the same version without the call, `15eea764` | slope, floor at 63, 148,63,202 | 4,726 | 11,441 | 16,410 | 17,695 | 17,699 (14:45) | s09-idle-old |
| Dusk | with the call, `2a28ad0e` | hill, 169,71,186 | 1,691 | 4,356 | 6,322 | 7,024 | 7,244 (6:02) | s09-idle-call |
| Dusk | with the call, some hours later, `ee0407de` | slope, floor at 63, 148,63,203 | 2,217 | 3,976 | 5,950 | 7,124 | 7,180 (5:59) | r3-n94-idle |
| Dusk | the same, with more lines in the log, `1f3c82e3` | hill, 161,71,187 | 1,609 | 3,427 | 5,761 | 6,537 | 6,623 (5:31) | r1-n94lab-idle |
| Dusk | with the call and an earlier form of the stock, `5b8c815a` | slope, floor at 64, 149,64,202 | 1,451 | 4,035 | 5,818 | 6,318 | 6,516 (5:26) | s09-idle-stock |
| Dusk | with the call and the stock, three drowned, `500a0988` | slope, floor at 64, 149,64,202 | 2,122 | 4,556 | 6,422 | 8,088 | 8,145 (6:47) | r3-n95pre-idle |
| Dusk | the same, with more lines in the log, `30ef45d2` | slope, floor at 63, 148,63,203 | 1,352 | 4,241 | 6,386 | 6,998 | 7,034 (5:51) | r1-n95lab-idle |
| Dusk | the same, with three repairs of the way up, one of them out again, `64383068` | slope, floor at 64, 149,64,202 | 1,251 | 3,962 | 6,051 | 7,172 | 7,177 (5:58) | r1-n95e-idle |
| Dusk | the same, some hours later, `9e20f689` | slope, 12 blocks further, 156,63,212 | 948 | 3,874 | 5,700 | 6,144 | 6,247 (5:12) | s08-door5-idle |
| Dusk | without that one, furnaces on grass, boards before earth, `72250b13` | slope, floor at 64, 149,64,202 | 746 | 4,081 | 6,471 | 7,342 | 7,347 (6:07) | r7-n95f-idle |
| Dusk | the way home without stops as well, `8b51eb4d` | slope, floor at 63, 148,63,203 | 1,896 | 3,921 | 5,160 | 6,085 | 6,090 (5:04) | r1-n96-idle |
| Dusk | the same, with a change for doors and other made pieces that is not in, `9057c4bf` | beside the pit, floor at 66, 372 dug and 55 filled, 138,66,188 | 692 | 3,740 | 7,063 | 7,993 | 8,086 (6:44) | s08-door6-idle |
| Dusk | the same without that change, one kind of wood for the stock, miners led off their way come home over the ground, `edb0ea54` | slope, floor at 64, 149,64,202 | 1,074 | 4,069 | 5,922 | 6,737 | 6,869 (5:43) | r7-n98-idle |
| Dusk | the same, with a faster pace on mine stairs, `066ddfb7` | slope, floor at 64, 149,64,202 | 1,083 | 3,932 | 5,632 | 7,012 | 7,208 (6:00) | r6-n99-idle |
| Dusk | nearly the same as in the row of 6,869, `a2245c5e` | beside the residents' house, floor at 67, 387 dug and 82 filled, 142,67,188 | 1,456 | 3,855 | 6,259 | | not finished, 1,236 of 1,240 after 20,000 | s09-idle-five |
| Dusk | the version of the 6,090, with digging before laying and the furnaces on the side of the home, neither of them in, `73ae70a9` | slope, floor at 64, 149,64,202 | 995 | 3,752 | 5,520 | 5,949 | 5,991 (5:00) | s07-idle-owner |
| Dusk | as in the row of 7,208, with sand from a beach, holes, the way out of a house and pits on the way, `8e46fc32` | slope, floor at 63, 148,63,203 | 1,590 | 3,789 | 5,931 | 6,553 | 6,555 (5:28) | r7-n101-idle |
| Dusk, seed 2 | with three repairs, as in the row of 7,177, `cb150771` | dry, 78 blocks from the middle, -78,69,-3 | 906 | 3,799 | 10,029 | 13,497 | 13,587 (11:19) | r7-n95d-idle2 |
| Morning | the same version without the call, `15eea764` | hill, 170,71,181 | 823 | 4,544 | 9,364 | 10,020 | 10,212 (8:31) | s09-morn-old |
| Morning | with the call, `a4cdd320` | slope, floor at 63, 148,63,202 | 2,026 | 4,057 | 6,149 | 6,992 | 7,037 (5:52) | s09-morn-call |

- **The plot counts.** The game does not take the same plot every time, because only ground that somebody has seen counts. On the hill 287 blocks were dug in the one run that says so, on the slope 520 to 560 with the floor at 64, and 640 to 650 one block beside it with the floor at 63. Only rows with the same plot can be compared. The call helps on both, by far more than two runs of the same version differ: 17,699 against 7,180 on the slope and 10,212 against 7,244 and 6,623 on the hill, though not at the same hour.
- **Against the first delivery.** On the same hill, 5 and 10 blocks beside, the house stands in about a third of the time with the call: 19,752 ticks to the last block against 7,024 and 6,537. That is one run of the first delivery against two. In it 18 of the 25 were still below ground after 8,000 ticks, and four to six were at the site until then. Nobody died.
- **Against the version before both deliveries.** Two runs of `ce927572` on one plot had 51, 91, 127, 167, 358, 420, 438 and 532 blocks at every 2,400 ticks, and 61, 101, 103, 219, 305, 402, 517 and 589. 582 blocks lay after 19,918 and 19,013 ticks. Two houses of versions of December 26 on a similar slope a few blocks beside had as many after 3,578 and 3,772 (s08-door6-idle and s09-idle-five). Up to there they were about five times as fast. The three houses of the [delivered version](#which-version-in-which-case) had them after 2,752, 2,499 and 2,445 on the plot that the game takes now, between seven and eight times as fast, but on other ground. So that number holds the choice of the plot as well as the building. The new plot is not flatter, and the earthwork is about the same, 609 blocks against 621, but the house sits in the ground there. Under the floor of `ce927572` 169 of 364 columns were air, under the new one 61†. There is no factor for the whole house, because `ce927572` finished neither.
- **Why it stands still.** Nobody calls the miners up: in the first of the two runs 16 of 25 were below ground at blocks 420 to 438. In both only five to ten people built at a time, and logs, one trip after the other, took 29 to 31 percent of the builders' time. In the first run twelve trips for oak took 1,326 to 6,777 ticks each and brought 0 to 53 logs, and once no block was laid for 1,566 ticks†.
- **Won in scenes, not in the house.** Daylight as home, furnaces on short grass and boards before earth each won their own scene. The whole house then took 7,347 ticks, against 7,177 on the same ground without them. Two runs of nearly the same version took 7,177 and 6,247, on plots 12 blocks apart. So one run against one shows nothing smaller than about 1,000.
- **The way home without stops.** 6,090 ticks, against 7,034 (`30ef45d2`) and 7,180 (`ee0407de`) on the same ground. That is about 1,000 less, but it is one run.
- **No faster until noon.** Six runs stood on the slope with the floor at 64: 6,516, 8,145, 7,177, 7,347, 6,869 and 7,208, in the order of the versions. The seventh, with two changes that are not in, took 5,991, the shortest of the seven. It is one run. With the floor at 63 the last version of this table took 6,555, against 7,180, 7,034 and 6,090 for the versions of the rows above. Later ones stand [below](#which-version-in-which-case).
- **One house was never finished.** From 7,600 ticks on the last four blocks were missing. The resident with the last slabs had walked into the residents' house beside the site behind somebody else. The door was shut, and no ordinary walk opens one. Now whoever is inside and has work outside goes out by the door. In `ShutInProbe` three of three come out after 31 to 48 ticks and none did before†. The owner's case has not been run again with it.
- **Other worlds.** One run each on seeds 2 to 6. On seeds 5 and 6 the lodge was finished after 6,221 and 5,516 ticks. On seed 4 it was not finished, see [the oak](#open-after-december-26). On seed 3, never used before, the same house took the [delivered version](#which-version-in-which-case) 8,097 ticks, about 1.3 to 1.7 times as long as on seeds 1 and 2, one run. The [middle of the house](#open-after-december-26) was slow. No older version has a run there. On seed 2 the same house on the same plot took 4,799 ticks instead of 13,587 until it was signed, one run each. The older side is our own state of that morning, `cb150771`, and not the version the user plays. What made the difference was sand. In the ten minutes before the order two trips brought 130 grains, against 22 with the older version, and one resident came from the furnaces at home with 68 finished panes and 130 stones. Nobody had to go for sand after the order. Before, 13 trips after it brought 77 grains and took 35,060 ticks of the builders' time. Whether the crew finds a beach before the order is luck as well.
- **Slow for another reason.** One run on the slope, with changes that are not in, needed 13,697: the house was drawn in birch because that lay in the chests, and there was not enough of it nearby.
- **What it was.** 17 of the 25 were down for diamonds and nobody asked them. Six built. At dusk 86 blocks stood after 4,000 ticks. The miners also had nearly all of the crew's 2,326 stones.
- **What changed.** A house that a player waits for [calls the miners up](DECISIONS/0054-the-next-house.md). In the first four runs with the call 17 to 21 of them came and began to work after 1,388 to 2,086 ticks on average, the last one after 2,098 to 5,111.
- **The hour hardly matters any more.** With the call the morning run lies between those at dusk.
- **No gain from the stock has been shown.** The twelve finished runs with it took 5,991 to 8,145 ticks, 6,939 on average. Only three of them stood on ground that also has runs without it: 7,034, 6,090 and 6,555 with the stock, 7,180 at dusk and 7,037 in the morning without. The 6,090 also had the new way home. The first of them had 323 logs in the chests at the order and needed one trip for more instead of 14 to 20. The others had 187 to 241 logs, but much of it was not the oak that the house needs, and still sent 7 to 13 trips. Since then the stock is gathered in the one wood that the house will be drawn in. In the first run with that the crew spent 3,214 builder ticks on trips for wood after the order, against 11,960 on average in five runs of the rows above it†. The house was not faster for it. Of the time on trips for the stock 44 percent went into walking out and home, and 26 percent since one walk brings two loads†.
- **The way home matters.** The run of 8,145 had the slowest called miners, 2,465 ticks on average from the call to their first work, against 1,388 to 2,192 in the others. That is still too low, because one of them counted as at work deep in the mine and came up only at 7,200. From block 1,200 to the last block it took 1,666 ticks, much of it waiting for the last oak slabs, stairs and doors.
- **The fire with the stock.** In its first run the first furnace was filled 2,356 ticks after the order, because whoever came with stones went to the chests first. After the repair it was 1,234 and 231. Without a stock it was 296 to 780.

Deaths in these runs:

| Run | Before the order | After the order |
|---|---|---|
| Dusk, `ce927572`, 582 blocks | | bot18, by a creeper, after 4,200 |
| Dusk, `ce927572`, 599 blocks | | Atlas, by a witch, after 3,200. bot22 drowned after 16,900 |
| Dusk without the call | Ares, by a cave spider in a mine, 5,900 before | bot23 drowned after 16,700, on the way up from a mine |
| Dusk with the call, 6,623 | | Atlas, by a zombie, in the first 100 ticks |
| Morning with the call | | Athena drowned after 1,980. She was coming up without a call, found no way out and cut into a flooded shaft |
| Dusk with the call and the stock, 8,145 | | Daedalus drowned after 2,800, bot18 after 3,100 and Hestia after 5,500, all three called up and on a way that they had cut themselves. Daedalus and Hestia died in the shaft where Athena had |
| Dusk with the call and the stock, 7,034 | bot16, by a creeper, 3,000 before | |
| Dusk with three repairs of the way up, 7,177 | bot23, by a skeleton, 330 before | |
| Dusk, 5,991 | Atlas, by a zombie, 440 before | |
| Dusk, 6,869 | | bot25, by a zombie, after 2,140 |
| Dusk, 7,208 | | bot22, by a drowned one, after 6,140 |
| Seed 2, the house in the lake, see [open](#open-after-december-26) | Hades, by a zombie, 3,200 before | |

Nobody died in the other runs of the table.

### The same lodge from nothing

25 residents with empty packs, seed 1, order after 600 ticks:

| Version | Plot | Last block | Signed | Log |
|---|---|---|---|---|
| `ce927572`, before both deliveries | 148,68,190 | never | not finished, 462 of 1,240 blocks after 19,400 | r1-base4-lodge1b |
| Just before the first delivery, `72ed3fdf` | 148,63,202 | 12,854 | 13,268 | r6-kinds-lodge1 |
| The same | 148,63,202 | 15,548 | 16,245 | r6-fin7-auto |
| The same | 148,63,202 | 16,287 | 16,791 | r2-fin1-lodge1 |
| Just before the first delivery, `b9ac552b` | 148,63,202 | 17,800 | 18,185 | r3-f8-lodge1 |
| The code of the first delivery, `74ac8355` | 148,63,202 | 11,932 | 12,435 (10:22) | r3-g3-lodge1 |
| The same | 148,63,202 | 12,699 | 13,194 | r6-h2-lodge1a |
| The same | 148,63,202 | 14,622 | 14,964 | r6-h2-lodge1b |
| December 26, `9df23164` | 148,63,202 | 7,879 | 8,076 | r1-n87a-lodge1b |
| `00cca02e` | 148,63,202 | 7,407 | 7,522 (6:16) | r1-n91a-lodge1b |
| `b4c7cdd8` | 148,63,202 | 7,653 | 7,657 | r7-n92a-lodge1b |
| `bd034f9f` | 148,63,202 | 8,116 | 8,169 | r1-n92b-lodge1b |
| `fb2e8d96` | 148,63,202 | 7,644 | 7,648 | r7-n93a-lodge1b |
| `ecee742e` | 148,63,202 | 7,899 | 8,095 | r1-n93b-lodge1b |
| `aff93162` | 156,63,212 | 7,452 | 7,646 | r3-n96-lodge1b |

- On the plot at 148,63,202 the last block of the first delivery lay after 13,084 ticks on average (three runs) and that of the six of December 26 after 7,766, 41 percent less. Signed it is 13,531 against 7,861 (6:33), 42 percent less.
- The delivered version took 7,971 and 7,650 ticks to the last block, one block beside, see [below](#which-version-in-which-case). That is 40 percent less than the first delivery and no less than the six of December 26 above.
- The old version chose another plot, so its row does not compare exactly. It had fewer than 462 blocks when each of the six was finished.
- Nobody died in the seven of December 26. In the last two that counted falls there were 8 and 3, for 23 and 7 health.
- r6-fin7-auto used the automatic performance profile, and so did some early runs of this chapter. On a busy machine it lets residents plan more slowly, so their times do not compare exactly.
- Between those six no single change shows. Small ones are measured in their own scenes below.

What a crew has when it begins makes the rest of the difference, same seed and crew, iron tools for everybody:

| Material at hand | Version | Plot | Last block | Signed | Log |
|---|---|---|---|---|---|
| Nothing | `ab61b5af` | 148,63,202 | 7,411 | 7,445 | s09-kit62-lodge1b |
| 128 logs, 192 cobblestone and 64 glass in a house of the crew, of which it used only finished blocks of the plan | `a387a8d7` | 148,63,202 | 7,483 | 7,487 | s09-store61-lodge1b |
| The same, and everything a block is made from is used | `873d9753` | 148,63,202 | 6,569 | 6,599 | s09-store61b-lodge1b |
| | `d53b0f01` | 148,63,202 | 6,464 | 6,523 | s09-store62u-lodge1b |
| Every block of the lodge in a house next door | `7ff5f7c9`, first delivery | 148,63,202 | 6,475 | 6,847 | s02t-tick-delivery |
| | `3a1a2cf0` | 148,63,202 | 4,870 | 4,871 | s09-full74-lodge1b |
| | `4e3e836f` | 148,63,202 | 3,925 | 4,036 | s09-full88-lodge1b |
| | `6d6b33e2` | 148,63,202 | 4,619 | 4,622 | s01b-full93a-lodge1b |
| | `1f3c82e3` | 148,63,203 | 4,256 | 4,259 | s01b-full94b-lodge1b |
| | `aff93162` | 148,63,203 | 3,831 | 3,923 | r3-n96b-full |
| | `4b289734`, not all of it in | 148,63,203 | 4,041 | 4,080 | r3-n100-full |
| | `157a3ac3`, not all of it in | 148,63,203 | 4,143 | 4,157 | r3-n102-full |
| | `5d1640b1` | 148,63,203 | 4,300 | 4,343 | r3-n104-full |
| | `e1cbcb03`, midday on December 26 | 148,63,203 | 5,409 | 5,508 | r3-n106-full |
| | `41df2f54` | 148,63,203 | 4,112 | 4,115 | r3-n108-full |
| | `e90756e1` | 148,63,203 | 4,201 | 4,259 | s05-meet-full |
| | `5fd247a1` | 148,63,203 | 4,366 | 4,368 | s09-full112 |
| | `35ca60d7` | 148,63,203 | 3,952 | 3,975 | s09-full113 |
| The same on other plots | `4fe57cd8` | 149,64,202 | 3,745 | 3,790 | s08-near |
| | `2f80c540` | 149,64,202 | 4,630 | 4,705 | s09-full111 |
| | `1f3c82e3` | 156,63,212 | 3,776 | 3,778 (3:09) | s01b-full94a-lodge1b |
| | `b2140768` | 156,63,212 | 4,404 | 4,497 | s02x-tick-after4 |
| | `aff93162` | 156,63,212 | 4,902 | 4,969 | s01c-n96-full |
| | `b7d73982` | 156,63,212 | 4,345 | 4,347 | r1-n98-full |
| | `6651a5eb` | 156,63,212 | 4,556 | 4,558 | r6-n109-full |

One run each, in the order of the versions within a plot. With a full store the last block of the first delivery lay after 6,475 ticks and that of the later versions after 3,745 to 5,409. Signed it is 6,847 against 3,778 to 5,508. Among the later ones no version stands out. r3-n96b-full and s01c-n96-full are one and the same version: in the slower run the builder with the biggest load, 53 logs, 155 planks and 66 stone bricks, got into the water between home and plot and hung there from about 600 to 2,000 ticks after the order. What they carried did not count as there, so four others went for logs and came back with none†. In r3-n106-full, the slowest, one resident drowned.

### Which version in which case

Ticks from the order to the last block, seed 1. The logs stand in the tables above, for the saved state in its row.

| Case | `ce927572`, before both deliveries | `7ff5f7c9`, first delivery | `e1cbcb03`, midday on December 26 |
|---|---|---|---|
| Order after ten minutes of life, at dusk | not finished, 582 and 599 of 1,240 blocks after 20,000 | 19,752 | not measured |
| The same, always from one saved state at the order, plot 149,64,202 | not measured | not measured | 4,894, 5,794, 4,551, 5,914 and 5,149, on average 5,260 (s01-a1 to s01-a5) |
| Order after ten minutes of life, in the morning | not measured | not measured | not measured |
| Order after ten minutes of life, seed 2 | no comparison. The house was drawn over a pond in front of the owner†, 134 of 1,240 blocks after 20,000 (r7-main-seed2b) | not measured | not measured |
| Every block in a store | not measured | 6,475 | 5,409 |
| From nothing | not finished, 462 of 1,240 blocks after 19,400 | 11,932, 12,699 and 14,622 | not measured |

**The delivered version.** It is `858cc835`. The runs are of `c7bc9873`, two commits before it, and [that is the difference](#checks). Here is every run of these cases, the slow ones too, on seed 1 unless another is named. Two kinds start from a state that was saved at the order. In the five from s01b-new1 on and on seeds 2 to 6, more lines stand in the log of the test and nothing else in the game is different. On seed 4 the scene also puts the owner, the home and the store on the ground and never on a trunk. One run is [not counted](#open-after-december-26), s04-seed3.

| Case | Plot | 600 | 1,200 | Last block | Signed | Log |
|---|---|---|---|---|---|---|
| Order after ten minutes of life, at dusk | 148,63,203 | 2,845 | 5,321 | 6,162 | 6,359 (5:18) | r6-cand2-02-idle-a |
| | 148,63,203 | 2,536 | 4,404 | 4,975 | 4,979 (4:09) | r1-cand2-03-idle-b |
| | 148,63,203 | 2,485 | 4,272 | 4,775 | 4,814 (4:01) | r1-cand2-04-idle-c |
| The same on seed 2 | -78,69,-3 | 2,217 | 3,958 | 4,605 | 4,799 (4:00) | s04-seed2 |
| The same on seed 3 | -27,68,46 | 4,496 | 7,563 | 7,834 | 8,097 (6:45) | s04-seed3b |
| The same on seed 4 | -149,69,39 | | | | **not finished**, 302 of 1,240 after 20,000 | s01c-seed4 |
| The same on seed 5 | -12,63,30 | 2,655 | 4,868 | 6,221 | 6,421 (5:21) | s01c-seed5 |
| The same on seed 6 | -100,69,542 | 3,102 | 4,648 | 5,516 | 5,715 (4:46) | s01c-seed6 |
| The same on seed 1, always from one saved state | 149,64,202 | 2,573 | 4,223 | 4,622 | 4,818 (4:01) | s01b-new1 |
| | 149,64,202 | 2,762 | 4,577 | 4,757 | 4,953 (4:08) | s01b-new2 |
| | 149,64,202 | 2,693 | 4,902 | 5,260 | 5,272 (4:24) | s01b-new3 |
| | 149,64,202 | 2,648 | 4,277 | 4,973 | 5,043 (4:12) | s01b-new4 |
| | 149,64,202 | 2,632 | 4,702 | 5,089 | 5,239 (4:22) | s01b-new5 |
| Every block in a store, always from one saved state | 156,63,212 | 1,191 | 2,501 | 3,317 | 3,411 (2:51) | r6-cand2-05-full-a |
| | 156,63,212 | 1,131 | 2,927 | 4,524 | 4,616 (3:51) | r6-cand2-06-full-b |
| From nothing | 148,63,203 | 4,945 | 7,117 | 7,971 | 7,993 (6:40) | r6-cand2-17-lodge1-a |
| | 148,63,203 | 4,582 | 6,579 | 7,650 | 7,845 (6:32) | r1-cand2-18-lodge1-b |
| | 148,63,203 | 4,619 | 6,561 | 7,603 | 7,798 (6:30) | r6-cand3-17-lodge1-a, on `858cc835` |

The slowest of the first three waited about 1,200 ticks for panes. 96 lay ready in the furnaces at home, the two who were sent for them sat in holes, and then nobody went again†. The two houses out of a store are one version from one state and 1,200 ticks apart. In these houses one resident died after the order, bot18 in s01b-new3, by zombies in a mine, 3,100 ticks after it. On seed 3 Hestia died by a skeleton 4,900 ticks before it.

**Five houses against five.** They start from one saved state at the order, with 21 of the 25 in the mines, all on the plot 149,64,202. The old side is our own state of midday on 26 December (s01-a1 to s01-a5), not the version the user plays, and the new side is the delivered version (s01b-new1 to s01b-new5). To the last block it is 5,260 ticks on average against 4,940, a difference of -320 ± 732 (95 percent). **No difference shown: five against five shows only what is larger than about 850 ticks.** The old side took 4,551 to 5,914, the new one 4,622 to 5,260. Signed it is 5,399 against 5,069, -330 ± 737, and shows none either.

As an explanation only, and not as a gain: block 300 came 264 ± 174 ticks earlier, block 600 421 ± 157 and block 900 317 ± 261. At block 1,200 95 ± 448 are left, and at the last block the 320 from above. Half the house, 620 blocks, lay after 2,717 ticks instead of 3,146, all five new ones before all five old ones. From there to the last block it took 2,223 instead of 2,114. So the second half has not become quicker.

Both sides start after the same restart, and the first half takes longer than without a restart. Six furnaces at home hold 184 finished stones, and nobody remembers them. On the old side whoever tidied old furnaces away found them by chance†, 1,450 to 1,900 ticks after the order and one furnace in one run after 3,770. In three houses without a restart it was 197 to 364, and the first bricks lay after 600 to 1,000 ticks in four such houses against 1,200 to 1,800†. Those houses differ from the others in more than the restart. The new side [looks into the furnaces](#what-a-player-notices), so the restart costs it less. That is a part of what these ten houses compare, and it says nothing about a server that was not restarted.

Single houses of later versions with the order after ten minutes of life, at dusk. They are examples, since one house against one shows nothing smaller than about 1,000 ticks:

| Version | Plot | Last block | Signed | Log |
|---|---|---|---|---|
| `c852fa7b`, with bricks and panes burned beforehand | 149,64,202 | 4,386 | 4,529 (3:46) | s09-idle-stockall |
| The same | 156,63,212 | 5,151 | 5,158 | r1-n103-idle |
| `18afcccf`, without them, fewer errands to the furnaces | 148,63,203 | 4,845 | 5,035 | s07-idle-aisle |
| `083c6370` | 149,64,202 | 4,077 | 4,120 (3:26) | s09-idle-hearthrun |
| `3441cefb`, `e1cbcb03` with repairs at the furnaces | 148,63,203 | 4,695 | 4,790 | r7-n107-idle |
| `5188cd78` | 148,63,203 | 6,297 | 6,494 (5:25) | r7-n110-idle |

In the first of them two people who had lost their way happened to empty the furnaces of the stock, so part of its time was luck†.

### What a player notices

Numbers with † are by the commit or the notes of whoever measured them. All others were read in the log of the run.

- **Who comes.** The whole crew sets out at once instead of one after the other. A line in the chat says how many more are on their way up from the mines.
- **Wood.** Trees beside a plot are felled whole and from the foot. One oak at the lodge on seed 1 kept three logs up in the air in four of nine lodges, and in none of the four since. Two of the 451 trees begun in those four were not finished when the house was signed. In a scene two oaks beside the plot stood untouched to the end and are now gone after 980 ticks (`PlotBankProbe`, case `oaks`, one run each). Large oaks cost 12 percent less time a log, small ones 3 to 6 percent (`TimberPaceProbe`, 64 loads a side)†. Somebody called home from a tree leaves it for later: home after 264 ticks instead of 1,740 (`CalledFellerProbe`).
- **Wood that nobody has seen.** A few scouts leave in the first ticks, each to another side. With the only spruces 230 blocks away the first one was seen after 529 ticks instead of 4,907†, and the house stood after 3,344 instead of never (`FarWoodProbe`).
- **Sand that nobody has seen.** Scouts walk circles of 70 and 135 blocks before the one of 200, because a beach in a hollow shows from only 32 blocks away. In `SandSearchProbe` a pond 150 blocks away was not found in 6,000 ticks before. In two runs since it was seen after 1,776 and 1,675, and the sand was home after 3,511 and 3,008. The near circles are walked at night as well, which no run has shown yet. The status line says what the scouts look for. At a beach beside water one person now brings 64 pieces home, at 51 ticks each, instead of 18 at 146 (`BeachProbe`, on the ground of seed 791)†. A whole house with that has not been run.
- **Beaches with next to nothing.** Where three grains lie, the place is closed and not the search for sand. Whoever has less than half a load goes on to the next known place, three at the most, and each to another one. A hut whose near beaches were poor stood after 2,451, 2,673 and 2,592 ticks instead of 3,351, 3,059 and 2,925, 17 percent earlier on average (`SandSearchProbe`, case `poor`). One of 14 trips brought only one to three grains instead of 11 of 17†. The first sand came home later for it, after 676 to 955 ticks instead of 309 to 698. It is a scene with one hut of 44 panes and not a whole house, and the side without the rule was our own state of some hours earlier, so other changes may have a share in it.
- **Stone.** Digging now also works on slopes, beside water, in ditches and through granite, where crews came home short or with nothing. In recent lodges a stone costs about 45 ticks of a builder's time, against about 55 in our own lodges of the night to December 26, several changes together†. In `PitAfterProbe` every pit was closed in the end, at some sites after the house was signed, and nobody was left in one.
- **A poor place is left alone.** Whoever finds three stones and no more goes home with them instead of on to the next three. In `LeanPlaceProbe` the house stood after 3,687 and 3,757 ticks instead of 4,970 and 5,013.
- **Caves.** Miners choose the next cell of a cave while they walk and do not stop in each one. In the ordinary life of the settlement a block of way along a cave takes 12.1 ticks instead of 14.3, 15 percent less, and they stand for 34 percent of that time instead of 47. That is from the ten minutes of life and the house after them, the three houses of the delivered version against r7-n101-idle, r1-n103-idle, r7-n107-idle and r7-n110-idle, 5,707 blocks of way against 8,419. It is seed 1 only, the ways are not the same ones, and other changes lie between the two sides as well. On the bench it is 6.3 instead of 10.4 (`CaveStepProbe`, twelve caves, one run each side). The settlement gains less, because its ways are pieces of about one block between two looks.
- **Fire and bricks.** The furnaces stand together on level ground near the site. An errand to them took 146, 240 and 391 ticks in three lodges and 77 in the first one with that rule†. A furnace is set up from twelve stones on: the house in `KilnRowProbe` stood after 3,553, 3,690 and 3,616 ticks instead of 4,363, 4,176 and 3,791. They are also set down where short grass grows, as a player does. Before, half of the first places beside the lodge on seed 1 were refused for it. In a scene with such grass the house stood after 2,422 and 2,654 ticks instead of 2,733 and 2,770. What the fire has given is laid before anybody leaves again: 24 bricks lay after 80, 74 and 82 ticks instead of 1,564, 2,350 and never (`DiggerFireProbe`).
- **Errands to the furnaces.** In one order of the owner's case ten errands for panes took 4,936 ticks of builders' time, and in four others 18,100 ticks went into looking for a place for a furnace†. Three causes are gone. A furnace goes beside another one or stays in the pack. Nobody sets out without what the fire takes, and coal in a mate's pack counts as fuel. A mate on the way to the furnaces keeps the others at home only while they come nearer: one had stood at a pond for 1,110 ticks with fifteen pieces done behind them. Nobody looked for such a place in the one run that was read for it since†. No run shows what the repairs bring for the whole house. One gap is known: whether a lane stays open between the furnaces is asked only when a furnace is set down, and not for a step of a scaffold or a block of the wall.
- **Furnaces at home after a restart.** The crew keeps a list of where its furnaces stand and not of what lies in them. After a restart nobody went to a row full of finished stones, and later somebody packed it up. Now whoever fetches bricks for a site or keeps the stock looks into them, and until then they count for nothing. In `HomeOrderProbe`, case `forgot`, the house stood after 803 and 625 ticks with none of 176 pieces left. Before, it had 144 of 226 blocks after 6,000 ticks, and all 176 still lay there, one run. Without an order the 128 stones and 16 panes were in the boxes after 941 and 806 ticks and all seven furnaces still stood. Before, nothing came and one furnace was left (`HomeRowProbe`, two runs each side). In one whole house from the saved state (s06b-row-cut-a) the six furnaces were empty by 175 ticks after the order. The mark for it was the first brick by 800 and was missed: it lay between 800 and 925†. No shorter time for a house is claimed from that.
- **Pillars out of the pack.** A pillar takes the earth first, then cobblestone and deepslate last. A block that comes down again takes 13 to 16 ticks instead of 25 with four blocks of earth in the pack (`ColumnKindProbe`). Somebody with an axe and more than sixteen boards climbs on the others, also while the house lacks wood. Before, one builder waited 242 ticks for a block of earth with 84 boards in the pack.
- **Ground.** The first stones come out of the plot itself. Ground that nobody gets at is left by the whole crew and not tried by each of them: 882 and 451 ticks of looking on a steep plot instead of 4,971†. The time until the plot is clear did not get shorter by that. Boards for the floor are laid before anybody fetches earth for the gaps under it: 143, 144 and 142 of them lay after 400 ticks instead of 28, 56 and 29, and the house stood after 1,444, 1,595 and 1,463 instead of 1,711, 1,740 and 1,683 (`HillFloorProbe`). Houses half in a ditch on a slope used to stop for good and are finished now†.
- **Lawns, paths and walls of sandstone.** Earth between tufts of grass counts as earth now, and an errand for it goes one round and brings a load. One run each side:

  | Scene | Before | After |
  |---|---|---|
  | Lawn of 192 on a meadow, nobody has earth (`LawnProbe`) | 26 lay after 6,000 ticks, then it stopped | all after 2,389 |
  | Earth brought home in one round there† | 0 to 7 | 42 to 48 |
  | Path of 32 coarse dirt (`GravelPathProbe`) | 20 after 3,000 | all after 716 |
  | Walls of smooth sandstone, sand from a beach (`SandstoneProbe`) | 20 after 6,000 | done after 4,195 |
  | The same with the sand in the packs | done after 4,095 | done after 4,367 |

  In the last row one of the crew went 776 blocks for firewood with six finished stones in the pack.
- **Solid parts of a house.** 1,711 blocks in nine full layers stopped at 787 after 8,000 ticks. Now all of them lie after 1,739, laid in steps that somebody can walk over (`ScaffoldProbe`, case `mass`, ten builders, one run of the final version).
- **The last blocks.** The last corner post of a lodge in a scene, with its logs in the pack of somebody up on the eave, stood after 468 to 535 ticks instead of 772 to 835 (`CrewPaceProbe`, case `postup`)†. A builder who only stands in the way in the opening of a window gets out: three of three houses finished instead of none (`ClickProbe`, case `sash`). Among the last blocks the piece goes to whoever is nearest to the gap. In the six lodges of December 26 from nothing it took 288 to 859 ticks from block 1,200 to the last block, in an early one of this chapter 3,900†. Nobody leaves for the woods any more with the pieces in the pack that the wall still lacks. Of eight floors with one row of logs and no tree anywhere, all planks lay in none within 600 ticks before and in all eight since (`RiverSiteProbe`, case `logless`). Two builders at a lodge took one log from each other six times in 420 ticks. A block now changes hands once in 400 ticks†.
- **A log without a side to click.** The first temporary block beside a lying log is left to those who have a log, make one or can still go for one. Before, whoever stood near got that cell again and again and could do nothing there: 416 seconds of the crew in one full store lodge, against 13 in one with it†. This keeps the cell free for others. No faster house comes from it, since hardly any of those sent back had a piece for another place.
- **Stairs and slabs.** One person makes all that the house still lacks in one visit to the bench, as soon as everybody of the crew has had a turn at the site. A ring with 36 stairs on top stood after 597 to 1,003 ticks in nine copies, 722 at the median, instead of 1,041, 1,114 and not at all within 1,500. That is a small scene only, no whole house has shown it.
- **A house without sand.** A lodge stood at 1,141 of 1,240 blocks to the end, because nobody had seen sand for 96 panes, and the three doors, the flowers and the lamps waited for the last pane. They no longer do. A door is also hung when the ground outside lies one step lower. A hut without sand stood without doors for 4,000 ticks before†.
- **The last message.** When all blocks stand and only a crafting table of the crew is left in the yard, the owner reads that the house is finished and which block is left. Before, it said that the work had stopped. Whoever idles on the edge of that table steps off it, so that the others can take it away.
- **Handing over.** Whoever throws a piece to a mate walks on at once instead of 41 ticks later†. In the scene 77 of 78 gifts arrived. In three whole lodges before that change 77 of 179 did†, and nobody has counted since.
- **Chests and doors.** Residents run through a house and open its doors in passing, which takes 35 percent less time†. Part of a stack is taken out by halves, as a player does: twelve people together stood 701, 585 and 728 ticks at the boxes instead of 1,987, 4,664 and 1,386 (`StoreDoorProbe`, both with the older walk). With the new walk through houses and the later repairs as well a trip took 198, 197 and 210 ticks on average for twelve people, against 420, 385 and 356 on our own state of the morning of December 26 without any of them, and 162, 158 and 146 for one alone against 308, 335 and 271. The door was shut after all six rounds, and the older walk had left it open now and then. That is one run of the scene each and not a lodge, and the gain belongs to all of the changes together. Houses of a settlement count as stores as well.
- **Down from the roof.** Somebody stuck up on an eave of eight or nine blocks steps off when there is no other way. Three of three houses were finished instead of none of nine, for four health each time, in a scene that was not kept†. Nine blocks and a hurt builder are covered by unit tests alone.
- **Ready for the next house.** While nobody waits for a house the crew gathers logs, sand and stones in a finished one and burns stone and glass in up to eight furnaces outside, one row for a whole village, see [the stock](DECISIONS/0054-the-next-house.md#the-stock). In `HearthProbe` 296 of 296 pieces lay ready after 9,503 ticks, in `QuarryProbe` 512 stones after 9,344, one run each. The houses of the delivered version with the order after ten minutes of life have it. Sand that somebody carries in a mine counted as ready before, and 0, 40 and 88 of 96 panes were done at three orders. Now only what lies in the boxes and the fire counts. In two runs since 88 and 64 panes were in the fire at the order†.
- **Visits to a store.** Nobody walks home any more for a handful of pieces that the wall does not need yet. One of the crew brings all that is missing, and the first one there leaves enough for the last. In the first whole house with that (`4b289734`, 4,080 ticks) the crew went nine times, against 16 in one of our own older versions, for 1,883 builder ticks against 5,182†. The house was not faster.
- **Loads out of a full store.** The crew is asked for them before the walk to the site and not when it gets there. Everybody who passes the store takes up to three stacks, others fetch the rest at once, two stacks each, and logs, boards and stairs go into several packs. Before, all bricks were promised to the three who were asked first, and four people had all logs†. Two lodges each side from the same saved state, 25 people, plot 156,63,212, ticks after the order:

  | Blocks laid | 300 | 600 | 900 | 1,200 | Last block | Signed |
  |---|---|---|---|---|---|---|
  | Our own version of that afternoon without it, `95677e48` (s09-askalone, s09-askalone2) | 1,046 and 1,052 | 1,514 and 1,517 | 2,189 and 2,155 | 3,022 and 3,259 | 3,667 and 3,774 | 3,680 and 3,844 |
  | With it, on `ec6a2407` (s09-deal7, s09-deal8) | 741 and 693 | 1,112 and 1,206 | 1,690 and 1,710 | 2,714 and 3,007 | 3,442 and 3,857 | 3,446 and 3,891 |

  Block 1,200 lies 280 ticks earlier on average. For the whole house nothing is shown: the second one was later than both old ones, and the last 40 blocks took longer than on that older version, 728 and 850 ticks instead of 645 and 515. Cells for boards did not wait less either. The two sides also differ by repairs for holes, water, mines and pillars, which these houses cannot tell apart from it. In its first form, without those repairs between the sides, block 1,200 lay after 2,980 instead of 3,342, two houses each†, and one of those two never got finished, see sand in a corner below.
- **Nothing twice from a store.** Nobody walks to the rock or the trees any more for what lies in a house of the crew. Before, three visits had brought the last logs, and six more people went to the trees for 50 others, 3,723 ticks of builders' time†.
- **A row that is shut.** Whoever lays a row walking backwards and is held up gives it back after 40 ticks without headway. Before, one of the crew pushed against a block for 521 ticks in a test house while five cells waited behind. In `RowHaltProbe` the row is free after 43 ticks instead of 435. Of 458 rows in earlier runs only 14 were slow†, so a whole house gains little.
- **The last pieces in one pack.** Whoever has most of a kind gives of it as soon as cells are open that it cannot reach soon, and lays those beside it first. Somebody who has the boards of a mate makes doors, chests and stairs of them at the bench instead of going for logs: six small sites with such pieces took 532 ticks on average instead of 735 (`ClickProbe`, case `joiner`)†. The ranges overlap.
- **What is missing.** When the crew cannot find something, the message names first what holds the house up, with the number, and it comes when the scouts have been round the near circle.
- **Open doors.** The door that a mate has just opened is no short cut through that house any more. In `HomeEdgeProbe` a walk past such a door spent 102 ticks inside before and none now, and the way out of such a house took 115 ticks instead of 205, one run each†.
- **In the middle of a lake.** In two of twelve runs of the owner's case somebody swam round in a lake until the house was done, three people in all. Whoever comes up in open water now swims for the nearest shore where one of the crew has stood, and otherwise keeps to one direction. 21 of 25 are ashore within 2,400 ticks instead of none (`OpenWaterProbe`). At a lake whose only bank is steep, two of six.
- **Under a bank that is too high.** In three of six houses somebody swam against a bank that nobody can climb, with a low place round the corner, for 400 to 1,100 ticks. Now they swim along it. After 200 ticks without any low place they cut a step into natural ground, under the open sky only. One run each side (`BankCornerProbe`):

  | In the water beside | Before | After |
  |---|---|---|
  | the bank beside the yard | five took 357 ticks each, the other five 34 | those five take 70 |
  | a steep hill | 9 of 10 took more than 200 ticks, two never got out | none, the slowest took 152 |
  | walls all round | none of 5 out | 5 of 5, 404 on average |
- **Several raw goods for one piece.** When coarse dirt needs gravel and earth and two people have them, they meet at the one who has more. Seen once, in the scene with the path: somebody with gravel asked for eight earth, got it and made 16 coarse dirt†. In a whole test house it never came to that. Mud bricks, lanterns, carpets and stained glass have only been tried in unit tests, and copper that ends at the stonecutter is not covered.
- **Under a block in the water.** Whoever came up below the edge of a block, a few centimetres under the air, stayed there and drowned with full health. Of 80 falls into a pond beside a house 21 ended so, and none does now (`PondProbe`, 20 falls for each of four shapes). The slowest took 266 ticks beside a lid and 449 in a nook.
- **Down from a pillar.** On a pillar of their own some builders took the drop on all sides for a hole and put up to 25 more blocks under their feet, ten times in five logs. One stood on 27 blocks for 9,000 ticks and forty jobs. Out in the open nobody raises the floor any more. Whoever is left on a pillar without a job takes it apart from under the own feet, twelve blocks down to where one can step off in some 1,150 ticks. Before, they stayed up there. With a job it took 1,241 instead of never within 4,000 (`TowerProbe`, one run each). Only blocks that the crew laid itself are taken.
- **Under a roof in the water.** Whoever cuts a way up through a roof with water up to it stands on the floor for that, if there is one right under the feet. Afloat it goes at a fifth of the speed: 370 ticks for a roof instead of 81, and 14.7 health†. The reflex against leaks no longer takes the last two blocks of earth for a dam while the head is under such a roof. That had made a cut of 87 ticks one of 387, and somebody came up with 7 of 20 health†. Both faults were our own, of December 26. In the last long run of `smokeHoles` 87 of 88 got out and nobody was hurt. The one left was in the hole that water seeps into. The run hardly touched the two repairs.
- **On a ledge beside the yard.** At a cottage two builders on an errand stood on two cells each for 3,300 and 3,600 ticks. The watch for holes left everybody near a site to the site, and the site knew nothing about somebody on an errand. Now the watch takes them out. In the scene, one run each side, two were not up within 4,000 ticks before, and now after 241 and 69 (`LedgeTripProbe`). In one house somebody went back onto the same ledge, for some 500 ticks†.
- **On the sill of an upper window.** Whoever fell from the roof onto such a sill began a way round that led nowhere and stood there for 530 ticks. Now they step off after 66, for two health as before†, and the two stairs in their pack are in after 296 to 323 ticks instead of 703 to 892 (`WallTopProbe`, case `fallen`, three rounds each). At a lodge of December 26 the same fall cost 427 ticks for another reason, waiting for the next course†. That is not cured.
- **Mine stairs after a restart.** A stone that somebody lays to get up on it comes out again when it is in the way. After a restart nobody knew which stones those were, and each one shut its stair. The trip notes keep the last 64 now. Whoever comes to such a stone is past it after 33 to 41 ticks instead of 263 to 280, and none of the jobs fails instead of 24 (`StairStoneProbe`, one run, three people with the notes and two without for each kind of stone). Blocks laid by others or changed since stay shut as before.
- **Sand in a corner of the wall.** In one full store house the last three blocks never came: sand had slid into the lowest course after the crew had looked at the ground there, and it was on no list. Such sand is taken away now as soon as somebody sees it. In the same scene the crew also took a narrow yard with a bank all round for the open ground outside and walked in and out through the last gap. With both repairs the brick is in after 123 to 248 ticks in six of six turns, and five of the six houses get finished, instead of none (`SandCornerProbe`).
- **Looking for a place to stand.** Only a builder with a piece that goes in somewhere looks for a place to stand. In two full stores each side the wait for a turn fell from 3.1 and 4.6 ticks to 0.3 and 1.1, and the house was not done earlier†. The side without it was a somewhat older version.
- **Holes in the ground.** Nobody leaves a house for a hole that no creeper made. A hole of a few blocks is filled out of the pack or not at all, because 84 of 101 trips for earth came back without any†.
- **Water beside the plot.** Three builders had a river of 17 blocks before a floor that begins right behind it, and none of them ever got there. Now they stand at the plot after 146, 219 and 257 ticks (`RiverSiteProbe`). If the spot in front of a plot lies in water, a builder goes to dry ground beside it, and a walk to a goal in the water ends on the nearest bank. On a trip that leads downhill every bank counted as too low, and a builder on a ledge two blocks above a pool did not see the water. Neither got across within 3,000 ticks. Now it takes 471 and 87, one run each. Whoever swims below a bank that is one block too high digs a step into it. From a sandbank below its banks that takes 514 ticks and never worked before†.
- **Material nobody gets to.** A house stood at 257 of 288 blocks to the end, because its sandstone lay on a rock that nobody could climb, and the owner heard nothing. Now the owner reads once that nobody can get to it and how much is missing, about four minutes after the order in that scene†.
- **Pits on the way.** On the way to a building site, crews no longer jump into a pit whose other side they cannot see. On seed 1 one lies between the home and the plot, two dry cells above water. Eight of 240 ways with a load ended in there, and took 483 to 2,083 ticks instead of about 310. Now none of 560 does (`PondWayProbe`, one run before and three after). Four of the 560 went round it and then walked to and fro in a hollow beside the plot, for 770 to 1,302 ticks. The way into that has steps of one block and no drop, so the rule does not see it. People had hung there in eight lodges†. For some hours the rule also took hillsides with steps of two blocks for pits. It no longer does, and the walking bench goes down its terraces in 118 ticks again.
- **Long hollows.** Residents in a long hollow that is shut in on all sides give up after one round and dig themselves out. They are out after 135, 168 and 252 ticks. Before, all three ran from one end to the other for 2,400 ticks, until the scene ended (`basin` in `smokeHoles`, 23 by 4 and two deep).
- **A way up under a lake.** A stair of one's own that comes out under a lake goes on level below it until the ground allows a way up. 25 of 25 are home in the scene instead of 12, with nobody dead on either side (`UnderLakeProbe`, one run each). A stair whose end leads nowhere is cut on upwards at once: all 25 were home before as well, now with a quarter less time in all, and a few of them some 35 ticks later (`StairEndProbe`).
- **Out of the water by a ledge.** Whoever stands on a ledge at the edge of a pool climbs the bank from there and leaves by the dry side. They get out at 15 of 15 places in the scene instead of 6, after 93 to 1,563 ticks†. It still takes about 300 ticks until somebody notices that they are caught.
- **Ways.** Walls, ravines and houses are gone round earlier, see [the walking bench](#dead-ends-walls-and-old-paths).
- **What a crew has seen.** A block counts as finished only when somebody has seen it. Before, a crew knew of 149 blocks in three half-built test houses that nobody had looked at†. Now it walks round and through such a house first.
- **Server time.** The tick of the order fell from 75.8 to 32.6 ms. The ordinary tick costs the same as in the first delivery. While 25 build, the crew takes 9.3 ms of a tick on average against 9.8, the whole thread 17.9 against 17.4, and the slowest one in a hundred 37.0 against 33.8. One tick was over 50 ms on each side. As the house is done in a third fewer ticks, the crew's work for the whole house fell from 67.1 to 41.9 seconds. One pair, on an equally fast machine†, on two plots 12 blocks apart.

### Only reckoned

A replay on paper lets the builders of real runs work through the same house with other rules. It sorts what is worth trying. It is no forecast: it promised 600 ticks for part loads out of a full store, and four real runs showed nothing. It says:

- Wood is the largest item. If it cost a fifth less, a lodge from nothing would be done about 490 ticks earlier, and about 300 each for digging and 250 for cobblestone. If everybody always had the right piece, it would be 350.
- In the owner's case 24 furnaces that burn after 800 to 1,200 ticks would bring 260 to 400. More than 32 bring nothing.
- Burnt stone and glass in the chests would bring 470 to 630, and with those furnaces together 800. The stock burns both ahead since, and whole houses have not shown a gain of that size.

### Tried and left out

Each of these was measured, replayed or counted in the logs. None showed a gain, or it lost something else: a chest at the wall, equal shares from a full store, part loads, calling a round to share the last pieces, posts and boards before the bricks, bricks under posts first, thirty furnaces instead of 25, one pane at a time, waiting for fuller loads at the furnaces, leaves before the ground, a rule for the next cell or the next place, digging where fewer mates dig, an axe after the third log, stones first for the first wave, the floor one block higher, furnaces in the stone pit, climbing a mine stair in one go. The last one took 15,785 ticks for 25 climbs of 48 treads instead of 14,810, and 25,836 instead of 14,970 with one tread missing. A limit of twelve miners below a depth has one run in the owner's case, 6,020 ticks. It was fast because 558 stones lay at the site after 800 ticks†, and more people than the limit were down at the order. Do not start one of them again without a new reason.

### Open after December 26

Five checks were red on `c7bc9873`. For the first of them there is a repair in the delivered state, `858cc835`, and [the table below](#checks) says what was played again on it:

- **FAILED: `smokeSchematicResume`, three of three on `c7bc9873`.** With the repair it passed six of six. Three builders carry just what a house of 246 blocks takes, in a world without trees. The server stops and starts again, and they finish it. On `c7bc9873` they stood still at 230, 241 and 228 blocks, three to five oak logs short. This is a fault of this delivery (`30963196`), and nobody had played the scene since it came in. A plan of up to 8,192 cells is read in the first turn of the first builder. The packs of the others did not count yet, so fences, ladders, stairs or a chest that they already carried were made a second time, out of the logs for the wall. Now that waits until everybody has had a turn. The scene had passed three of three on the state of the night before (`b09b2b77`). It was not steady before either: from the start of December 25 until then 6 of 37 runs on our own states were red, at 230 to 243 blocks. Not all of their causes are known.
- **FAILED: `smokeTwinRestart`, one of two runs.** The server stops in an orderly way and starts again. The first run passed. In the second both houses were finished, but a furnace of the crew still stood beside the lodge when it was called finished. Somebody was on the way to it, which keeps all others off it for up to 1,200 ticks, and a finished house waits only 200 for its furnaces. That rule is the same without a restart. Residents with no other work, a pickaxe and room in the pack fetch such a furnace afterwards, after a restart not before 1,200 ticks†. The scene stops about 100 ticks after the house, so it shows that this begins and not that the last furnace goes. On the roof of the small house two single layers of snow were gone, because a helper block had been set into each of them. That is [old](#december-25--houses-go-up-faster) and changes only the look.
- **FAILED: `smokeTwinRestart -PtwinStop=crash`, the only run.** Both houses were finished after the power cut, but a crafting table still stood beside the lodge. It had been set down less than 200 ticks before the cut and was on no receipt. Nobody fetches such a table, and it stands until a player takes it†.
- **FAILED: `smokeHoles`, one shape of all.** 243 of 245 cases are good. In the hole that water seeps into one of three got out. Earlier versions had 33 to 50 percent there†, see further down.
- **FAILED: `smokeLoadedReturn -PstairQueue=true`, the only run.** It is red on `ce927572` too, and the fault is the scene's. A damaged house of the test world stands at the top of the stair. The resident with the twelve logs of the scene comes up and mends it with one of them, as it should, and the scene counts that as a loss. A mended scene counts the logs only as far as the top. It passed two of two, and the crowded case one of one, on a branch that is not in this delivery (`b22cc0df`).

A first repair of the furnace and the table after a restart (`59e37656`) was clean in one run after an orderly stop. After a crash four furnaces stood when the lodge was called finished, and two and a block of earth some 100 ticks later. So it is not in.

- **A lodge of oak with no oak near.** On seed 4 the delivered version did not finish the lodge (s01c-seed4, one run). 100 blocks lay after 6,028 ticks, 300 after 17,698, and after 20,000 it was 302 of 1,240. Nobody died. The plot was found and lies on a plain of snow with no tree within 64 blocks†. Of 59 trips for oak that came to an end after the order, six brought 49 logs together and 53 brought none. Such trips took 68 percent of the builders' time†. Two causes are known, and neither is repaired in this version:
  - Whoever finds a grove bare tells nobody else. Fifty times somebody stood in a grove and found no oak to fell, 49 times in one and the same grove about 290 blocks away. It had held about 50 logs in all, and 49 of them came home†. Of 48 empty trips that were looked at for this, 33 went where somebody else had found nothing before†.
  - On the crew's map a tree with snow on top is snow. That was so for 551 of 580 columns of leaves on its own map†, so in this world it knew no trees to go to. Spruces stood 200 to 500 blocks away, one patch with 111 logs at 268 to 301†.

  The owner was told once, 7,133 ticks after the order, that the crew has seen oak and nobody can get there. That is not the main reason, and in the 12,867 ticks after it nothing more was said. This is the first thing to look at next.
- **Miners who stay in the mine.** On seed 3 the lodge had 300 blocks after 1,635 ticks, as early as elsewhere, and then took 2,861 ticks to block 600. The nine other finished houses of the delivered version with this order took 717 to 1,201 for that. In that stretch 14.5 of the 25 were at the site on average, against 21.5 and 23 on seeds 1 and 2. Eight or nine went on prospecting through the whole house while 32 to 64 cells were open†. At the order eighteen were down there. Nine of them were called, and the nine deepest, at Y -35 and below, never. A miner is called for the first time only when the way up ends within 96 blocks of the site, and nobody has measured whether 96 is the right limit. For two of the nine the end of the way can be read in the log: 97 and 103 blocks away†. That is the reading of one run.
- **An order from high above ground that nobody has seen.** The first run on seed 3 (s04-seed3) is not counted in any table. The scene had put its owner on top of a tree trunk, seven blocks above the ground, and the trunk was felled before the order. The lodge was finished in the air over ordinary ground, 19,944 ticks after the order, and that says nothing about a third world. It did show three things about the game. Where the crew knows no plot, the house goes in front of whoever orders it and level with their feet, so an order from a tree, a roof or a tower gives a house in the air. People more than five blocks below the floor are sent to a point in the air beside it: 120 such walks, each to its limit of 501 ticks†. And leaves count as level ground†. None of the three is repaired.
- **A stone roof over deep water.** In all five runs from the saved state on our state of midday on December 26 (`e1cbcb03`) the same resident drowned at the same place, under a stone roof over deep water. Two later commits (`4b36a092`, `210b9c78`) let people feel their way through the hole they cut. Seen once since, with 3 health left, in no scene yet. In the five houses of the delivered version from that state they lived, but nobody came to that place, 28 blocks of water under stone. So this proves nothing about it.
- **Up under a beach.** A climb out under a beach costs everybody a little health, and two to three jobs fail.
- **Drowning on the way up from a mine.** Six residents drowned in eleven runs with ten minutes of life, three of them in one run. All six were on a way up that they were cutting themselves, and ran into water. Three died in the same shaft of seed 1, in two different runs. Four had been called up for the house, one was coming up without a call, and one was in a run without it. So the fault is older than the call, but the call sends more people up at once. Nobody who came up by a known way has drowned. That is why the repair of the known way below comes first, and the one against drowning is the net under it. Two more stood in water until the house was finished, alive. The repair is in: whoever has a roof over the water looks for air beside it, goes back, or breaks through, and nobody cuts into water while there is a dry side. In `AirShaftProbe` all 25 live instead of none, though the ten without tools under earth or beside an opening only reached air and were not out when it ended. In the eleven runs of the owner's case right after that nobody drowned. Seven of the eleven before had nobody drowned either, so that is a good sign and no proof. In the five from the saved state on `e1cbcb03` one did each time, see the stone roof above.
- **Saved from the water and still not there.** In five of the last 16 runs somebody stood dry and unhurt in a cell below ground that they had sealed against water, or beside water, and did not come to the house any more. Seven people, for 2,900 to 13,600 ticks, all to the end. The reflex that keeps them from drowning does not let go, and the watch for holes finds no way out that it may open. It had happened twice before the repair against drowning as well.

  The repair is in and has not been in a whole house yet. Whoever has shut themselves in opens their own dry stones again, looks behind them and shuts them when water shows. In `WetCellProbe` one resident sits eight blocks under the grass, with at most 1,600 ticks†:

  | Ticks until out of the cell, and up on the grass | Before, one run | After, one run of the whole repair |
  |---|---|---|
  | Eight own stones, water at the height of the head | never, never | 255, 362 |
  | Own stone overhead with water on it | never, never | 344, 449 |
  | Water on three sides | 413, 518 | 173, 278 |
  | A stream down the own cut into a shut gallery | 165, never | 165, 1,549 |
  | One stone laid against lava | 541, 648 | 244, 351, and that stone stays |
  | Only the stone against lava is left | stays shut | stays shut |
  | Under a wide lake | lets in two blocks of water | lets in none, out of the cell after 239, never up |

  Whoever stands in a stream on their own stairs now wades to where it is dry after 200 ticks on one spot. Before, the reflex against drowning held them although their head was in the air, and five people of the test houses stood so until the end. And a stone taken out goes back before anything else when water shows behind it.

  Open: somebody right under a lake gets out of the cell and still not up. A lake that runs through one's own tunnel is left after 292 ticks, and nobody gets up from there within 1,600 either. With the stream in the gallery some 1,200 of the 1,549 ticks go by before anybody notices. A cave that is full to its roof is not left at all: the resident breathes and stays. One of the five in the test houses broke off fifteen times for want of a floor in sight, and nobody knows why.
- **A hole that water seeps into.** In the scene with water hidden in the walls (`seep` in `smokeHoles`) all eight with earth in the pack are out within 564 ticks. Of 16 without any, five were still in it after 2,400, one run. Between six and eight stayed in it before the pillars were taken down from above, and twelve and thirteen with the first form of that, which never reached a player. In a longer run twelve were out within 2,400, three after 3,819, 6,840 and 9,495, and one with an empty pack was still in it after 12,000. Between two tries they wait 600 ticks and then 2,400. On the way there somebody hung in one spot for 8,430 ticks†, because the way out had left the controls to the swimming reflex and never got its turn again. It has it back as soon as the head is out of the water. A unit test shows that, and it did not happen again in the run, which proves little for something that came once in 16. In the last long run 23 of 24 got out, eight with earth and 16 without, the slowest after 7,098 ticks. What the installed version does in this hole has not been measured.
- **Late ways up.** Of 136 ways of called miners in seven runs 52 went without a hitch. Those took about 114 ticks, 13 for a block of height and 2.2 for a block of way (a fit, right within about 100). On seed 1 the 68 others together took some 92,000 ticks more than that:
  - 26 followed the way that they had recorded and it ended below the ground. A miner who had been led more than three blocks aside forgot the whole way, began a new one down there and counted as home at its start. 54,000 ticks. 
  - 23 did not reach a tread deep down and cut a way up instead, at 45 to 50 ticks a step. 19,300. In most cases the watch for holes had just pulled them off their own stairs.
  - 14 stood at the last treads at the entrance and tried them again and again, one 22 times. 8,400.
  - 2 were not called a second time and went on digging. 9,800.

  The watch now lets miners on their stairs alone. Whoever stands in daylight at the height of the entrance counts as home and does not try the last tread again. The way home goes on without a stop after every twelve treads: 14,154 ticks instead of 14,810 for 25 people and 48 treads in `StairRunProbe`.

  | Seed 1, called miners | Ways | Without a failed trip | Failed trips each | Longer than a clean way, mean and median | Call to work, mean |
  |---|---|---|---|---|---|
  | Two runs of our own version of that morning, before the repairs | 37 | 23 | 1.1 | 428 and 80 | 1,447 |
  | Two later ones, also before the repairs, with the stock | 41 | 18 | 2.6 | 757 and 101 | 2,060 |
  | With three repairs, two runs | 34 | 7 | 2.7 | 795 and 248 | 2,142 |
  | One of them out, daylight as home | 22 | 4 | 3.8 | 487 and 223 | 1,870 |
  | The way home without stops as well, two runs | 39 | 21 | 1.6 | 128 and 4 | 1,630 |
  | Over the ground for whoever was led off, two runs | 39 | 22 | 0.8 | 87 and -108 | 1,583 |
  | The same with a faster pace on the stairs, seven runs | 126 | 75 | 1.0 | 35 and -312 | 1,514 |

  **Only all of them together helped, in four runs.** With the first repairs the known way broke more often than before, for no single cause: a tread too high or with a block on it, a roof too low for the step. One resident counted as home three blocks below the entrance and never came to the house. That fault is mended. In those four 77 of the 78 called miners came up, and a zombie killed one on the way. In a trial with the same way home, the one with a limit on the miners, three of 19 did not. What is left is the depth. On a clean way a block of height costs 16 ticks on the stairs, level treads included, as in the runs before with 16 to 18. The stops on the way cost 2 to 3 more and are gone.

  **The faster pace on the stairs is on trial.** Going up a straight stair without coming to rest on each tread takes 11 to 12 ticks for a block of height instead of 16 in seven runs of the owner's case, and in `StairRunProbe` 25 people need 9,451 ticks instead of 14,154. From the call to the first work it took 1,076 ticks at the median, against 1,517 in five runs without it, and 1,514 on average, against 1,671. 14 of 126 came more than 1,000 ticks late, against 6 of 97, but nine of the 14 in the first two runs. In the first run water had run down the stairs, the crew had set 71 stones against it, and those stood in the way†. In the second three people broke off at one and the same place of a known way, and two of them never came. Whether the pace has a part in that is open. Three faults in it are mended since and have not been in a whole house yet†.

  The same scene on `c5548b75`, as delivered, against the morning of December 26. Ticks of all 25 people together, one run each side:

  | Way up | Before | After |
  |---|---|---|
  | 48 treads, nothing in the way | 14,154 | 9,451 |
  | 120 treads | 35,472 | 23,515 |
  | One tread missing | 14,217 | 9,703 |
  | A stone on a tread | 29,457, 22 of 25 up† | 10,442, all up |
  | The block under a tread dug away, from the middle on | 41,520, 17 of 25 up† | 5,077, all up |
  | Walled off, dry behind it | 21,012 | 11,707 |
  | Walled off, with a spring behind it | 30,114 | 30,926, no better |

  The repair that kept the way of somebody led aside was taken out on a suspicion that was not confirmed: the way breaks as often without it. It is not put back, because no run needs it. A way home straight over the ground is in since, see the table. An earlier form of it needed 2,780 ticks from the call to work in its one run and was left out.
- **Seed 2 has one run on the delivered version.** It took [4,799 ticks](#the-order-after-ten-minutes-of-life), and what came before shows what can go wrong there. First the game put the house into a lake there: the order at dusk had 48 blocks after 5,000 ticks and 999 of 1,240 after 20,000. All 1,793 plots near the point in front of the owner had water in them, and then the game took the spot right there without looking at it. Now the plots within 48 blocks of the owner on every side are weighed by the same sum, and with no dry one the order is not begun and the owner is told so. With that the house stood on dry ground after 13,587 ticks. 1,110 blocks lay after 6,111. The rest waited for sand for the panes. What the delivered version does there with no sand at the order has not been measured.
- **An order where the crew knows no plot.** Counted on saved maps and not played: from 708 places on seed 1 the search always finds one. On seed 2 it finds none from 90 of 556 and on seed 3 none from 226 of 567, always because the ground under the crowns of trees is not on the crew's map†. The order is then refused with a text, or the house goes right in front of the owner, unchecked. When the crew arrives and sees that most of the floor is water, nothing calls the site off.
- **Few seeds, few runs.** Apart from one run each of this version on seeds 2 to 6, everything about the owner's case comes from seed 1. One of these six worlds has a house that was not finished, so nobody can say how often that happens elsewhere. The cottage has one run of that case on an older state (142 blocks, 25 residents, seed 1: 2,341 ticks). On the default seed the lodge from nothing was not finished either, [see the checks](#checks). Two orders at once and the restart have, but not after ten minutes of life.
- **A called miner who does not come up.** One resident was called 38 times in the first run with the stock and never came, and another 102 times on seed 2. It is the first case of the list above.
- **Material that nobody can climb to.** A house whose only sandstone lies on a rock without a way up stops, at 257 of 288 blocks in the scene. The owner is told since. The house still stops.
- **Sand and gravel under something.** Sand and gravel with a block on top of it are not dug. In one test house 20 of 24 reports of gravel that brought nothing were of that kind†.
- **After sand in a corner.** In the sixth house of that scene all pieces stand, and a block of earth is left in the shut yard, the step that somebody climbed out by. Nobody sees it from where they look. In 96 kept logs of houses no such block stood longer than 200 ticks†. Sand or gravel that a player puts by hand into an open cell of the drawing counts as ground and is taken away. Why the real house laid the brick beside that corner so late is not explained.
- **The last 40 blocks out of a full store.** From block 1,200 to the last block they take 515 to 850 ticks in the four houses above, 14 to 22 percent of the time. What is late there most often are stairs along the eave†.
- **The last door.** In three of 17 houses whoever held the last door was sent round the house with it. That is about 30 ticks for a house†.
- **Few hands on the wall in the middle of a house.** In four houses out of a full store only seven to eight of 25 people were laying a block or on the way to one between tick 1,600 and 2,800 of the work, while 47 open cells, falling to 14, had nobody at them†. Why has not been found yet.
- **The hollow west of the plot on seed 1.** The ground between the pond and the plot has a wide hollow with steps of one block. Whoever goes round the pond on the wrong side walks to and fro in it. In a simulation on the real heights a way that begins in there takes 346 ticks on average and up to 584. On the server four of 560 ways ended up in it, see pits on the way above. What was tried against it is in [0053](DECISIONS/0053-planned-ways-at-a-run.md#tried-and-dropped).
- **The first design of the Studio** (2,227 blocks, seed 791, a steep hill) had 812 blocks after 18,600 ticks. An older version of this work had 459 after 19,400. It needs mud, wheat and spruce, and the crew spends its time on trips for them.
- **The fire starts late in the owner's case.** 8 of 25 furnaces stood at 1,200 ticks with 529 stones at the site. Four changes are written.
- **Glass is what the wall waits for most** once the bricks come early. In the house where it was seen first (s06b-row-cut-a) seven furnaces stood after 1,600 ticks where 19 to 22 stood in the five before it, and three of them held 15 or 16 panes each. One resident carried four furnaces about for a thousand ticks after one place had been refused. In s01b-new3 three loads of 12 to 16 panes went into one furnace each, in s01b-new1 and s01b-new2 none of more than eight†.
- **The first bricks lie in a pack.** They stay there for 260 to 700 ticks, with 22 to 32 open cells for them, while whoever has them runs errands to the furnaces†.
- **The door of the storehouse after a restart.** Nobody remembers it. The first visit costs one person about 400 ticks for 13 blocks†.
- **Under a cap of sandstone.** In every house from the saved state Hephaestus and bot16 end their way up under sandstone and have to begin again†.
- **Never at the house.** In those houses two or three people do not reach the plot before it is done†.
- **Ways that end without a block.** In 15 houses of the owner's case 13 percent of the ways with the piece in hand ended without laying it, and 75 percent of the 59 a house that somebody began without the piece†.
- **Deaths away from the house.** In the houses of the first table ten residents were killed by mobs, five of them after the order, see the deaths there.
- **Two at each other's box.** Now and then two stood in front of each other's box, waited, tried again from the same place and gave up after four times. Whoever cannot click a box goes to another one now. In one run of `StoreDoorProbe` since nobody gave up in 39 visits. One came out a pane and a brick short, because two others had each taken one too many. No whole house has been counted for it.

### Checks

Nearly everything was played on `c7bc9873`. The delivered state is `858cc835`, two commits later, and differs from it in two conditions: at the start of a site nobody makes stairs, slabs, fences, ladders and the like, and nobody saws boards, before everybody of the crew has had a turn there, for at most 100 ticks. What touches that was played again. An empty cell in the last column was not.

| Check | On `c7bc9873` | Again on `858cc835` |
|---|---|---|
| `./gradlew build` | 3,238 of 3,238 unit tests | 3,239 of 3,239 |
| `smokeSchematicResume` | **FAILED**, three of three: [no logs left for the wall](#open-after-december-26) | six runs, all PASSED |
| `smokeTwinRestart` | one PASSED, one **FAILED**: a furnace left at the lodge, two layers of snow gone from a roof | one run, PASSED |
| The same with `-PtwinStop=crash` | **FAILED**: a crafting table left at the lodge | |
| `smokeHoles` | **FAILED** on one shape, the hole that water seeps into. 243 of 245 cases good | |
| `smokeLoadedReturn -PstairQueue=true` | **FAILED** by [a fault of the scene](#open-after-december-26), on `ce927572` too | |
| The lodge from nothing | two PASSED, times [above](#which-version-in-which-case) | one run, PASSED |
| The lodge from nothing in birch and with glass for its stone bricks (`-PhouseWood=birch`, `-PhouseGlass=true`) | PASSED, last block after 10,963 and 7,893 ticks, signed after 11,030 and 7,895, both on 148,63,203 | |
| The lodge from nothing with the automatic performance profile | PASSED, last block after 8,635 ticks, on 156,63,212. It compares with no other | |
| The lodge ordered after ten minutes of life (three runs) and out of a full store (two) | PASSED, times [above](#which-version-in-which-case) | |
| The order after ten minutes of life on other seeds, one run each | PASSED on 2, 3, 5 and 6, **FAILED** on 4: [not finished](#open-after-december-26) | |
| The cottage with ten residents (`-PhouseDesign=cottage`) | PASSED | PASSED, signed after 2,993 ticks |
| The first design of the Studio on seed 791 (`-PhouseDesign=default`), 20,000 ticks | not played | not finished, as before: 956 of 2,227 blocks. The mark was 838. Nobody could get mud, wheat and spruce wood |
| The lodge from nothing on the default seed, 20,000 ticks | not played | **not finished**, 1,133 of 1,240 blocks. The mark was 1,141 and is missed. The last block went in after 9,443 ticks. Sand for the panes was missing from then on, and one door lies behind a bank of more than five blocks |
| `smokeTwinSites -PtwinCase=plain`, two orders at once | PASSED, both houses finished | PASSED, both houses finished |
| The same with `-PtwinCase=hostile` | PASSED | |
| `smokeTest`, `smokeBase`, `smokeWilderness -PwildernessSeed=1`, `smokeCoordination` | PASSED | |
| `smokeCraters`, `smokeSwim`, `smokeNavBench -PnavStrict=true`, `smokeSiteHoles` with 16 cases in three runs | PASSED | |
| `smokeCombat` (three runs), `smokeCombatLoad`, `smokeSalvage -PgearRecovery=horse` | PASSED | |
| `smokeLoadedReturn -PstairQueue=true -PrushHour=true`, `smokeSchematic -PschematicHands=winter -PschematicCrew=2` | PASSED | |

On other states: `./gradlew build` on `ee0407de` passed 2,794 of 2,795 unit tests. `FlightPlanTest.rocketChoiceIsBoundedPerTick` has a limit in real time and failed at a load of 18. Alone it passed ten of ten. `npm test` on `46dac73c`, with nothing changed in either package since, passed 159 of 159 for the controller and 237 of 237 for the desktop†.

## December 25 · Wooden axe or sword at dusk

`smokeCombat -PswarmDefense=true` was red because it asked for a wooden sword. Since residents make their first tools at once, a free worker with three logs makes a wooden axe and a wooden pickaxe. Only the scene was changed. It now asks for a weapon, a pickaxe and the workbench back in the pack.

Measured with the fights of `MeleeDuelProbe`, new kit `woodaxe`: flat and rough ground, 20 and 10 health, eight rounds, one seed, 32 fights per cell. Wins, and ticks per fight:

| Against | Wooden sword | Wooden axe |
|---|---|---|
| One zombie | 32, 140 | 32, 96 |
| Two zombies | 32, 325 | 32, 213 |
| Three zombies | 31, 445 | 32, 330 |
| Baby zombie | 32, 119 | 32, 97 |
| Armored zombie | 32, 466 | 32, 280 |
| One spider, two spiders | 32 and 32, 102 and 164 | 32 and 32, 95 and 166 |
| Zombie and skeleton | 20, 466 | 19, 337 |
| All 256 | 243 won, 5 died | 243 won, 7 died |

The axe costs a little more health against a baby zombie (1.6 instead of none). Against a zombie with a skeleton seven died with the axe and four with the sword, too few to tell apart. Either way that pair is dangerous without a shield.

## December 25 · Riders and spears

On a branch from ae80e9fd. Nothing is installed. The mount used to decide whether its rider could be a target. A zombie with a spear on a zombie horse was refused by `Combat` and still feared by the danger watch, so residents only ran from it. Now a hostile in the saddle counts for what it is itself, the mount is spared, and a lowered spear is met by the rules in `Tilt`, see [defense controls](FISHING_AND_DEFENSE.md#defense-controls).

`RiderProbe`, flat ground at midnight, normal difficulty, one resident against the pair from 8, 15 and 22 blocks. Three rounds before, six after. Ticks until all enemies are dead, and health lost:

| Case | Before | Now |
|---|---|---|
| Diamond armor and shield, idle | flees for the whole minute, 239 to 275 blocks | 63 to 139, up to 2.3 |
| The same on a walk | flees, walk not measured | 133 to 147, up to 2.5, all arrive |
| The same cutting stone | flees, stone not measured | 59 to 134, up to 1.3, all 40 stones cut |
| Stone tools, no armor | flees | 111 to 133, up to 11.0 |
| Stone sword alone | not measured | 97 to 143 and once 518, up to 14.0 and once 21.0 with healing in between |
| Spear on foot | 59 to 97, 3.1 to 3.8 | 86 to 124, none |
| Baby zombie on a chicken | flees | 53 to 87, 0.7 |
| Husk and parched on a camel husk | flees, up to 5.7 | 149 to 555, 3.4 to 9.7 |
| Skeleton on a skeleton horse | 257 to 313 with the fist | 52 to 125 with the sword |
| Skeleton on a spider, vindicator on a ravager | 86 to 144, 324 to 362 | 86 to 152, 323 to 358 |
| Drowned on a zombie nautilus, in a pool | never fought | 5 of 6 won in 147 to 476, one open with 20.2 lost |

Nobody died in these 72 rounds and no mount that is to be spared was hit. On the commit before, the resident with a stone sword alone died in one of three rounds, and one spider stayed alive after its rider for a reason the scene did not show.

Open: a drowned that stays in the water throws its trident at a resident who waits on the shore. A mob in a boat or a minecart is still only fled from. A plain `Quarry` ends with any fight, because it cannot be paused.

## December 25 · Houses go up faster

On the session branch `claude/modest-knuth-7nkgm4`. Nothing is installed or restarted, and nobody's world was touched. All runs were in disposable worlds with the ordinary rules, empty packs, no external model and `OLYMPUS_PERFORMANCE=balanced`. [How fast real players build](PLAYER_PACE.md) is the yardstick, [how to repeat it](TESTING.md#two-orders-at-once-and-the-building-scenes) the recipe.

Ticks to the finished house, 20 to a second. **Corrected on December 26:** the cottage and the single lodge are counted from the start of the scene and not from the order, which came 600 ticks later. From the order the delivered state (`74ac8355`) took 4,955 for the cottage and 12,435 for the lodge, and 13,194 and 14,964 in two more lodges that this table left out. See [the same lodge from nothing](#the-same-lodge-from-nothing).

| House | Before, with its version | Best | The last versions, delivered is `74ac8355` |
|---|---|---|---|
| Cottage, 142 blocks, 10 residents, default seed | 13,339, the first full run of the night (`c7290582` and the furnace errand) | 4,378 (`93c9755c`) | 6,035 (`72ed3fdf`), 5,849 (`b9ac552b`) and 5,561 (`74ac8355`) |
| Lodge, 1,240 blocks, 25 residents, seed 1 | not finished, 364 blocks at 16,600 (`e8f0d9f8`) | 13,040 (`74ac8355`) | 14,058, 16,849 and 17,396 (`72ed3fdf`; the first with one more log line, the second in the automatic performance profile), 18,791 (`b9ac552b`), 13,040 (`74ac8355`) |
| Lodge, 25 residents, default seed | not finished, 607 blocks at 16,600 | not finished, 1,141 blocks | not finished, 1,141 blocks (`72ed3fdf`), 64 sand short |
| Two orders at once, seed 1, lodge from 476 to 1,240 | 15,486 | 8,039 (`72ed3fdf`) | 8,039 (`72ed3fdf`), 10,473 (`b9ac552b`), 12,698 (`74ac8355`) |
| The cottage beside it, 130 to 142 | 1,972 | 1,644 (`74ac8355`) | 1,833 (`72ed3fdf`), 1,855 (`b9ac552b`), 1,644 (`74ac8355`) |

- **The same code differs a lot from run to run.** The cottage took 4,378 and 5,391 ticks on two states that hardly differ. Take a single run as an example and not as a promise.
- **Cottage:** all thirteen ordered cottages of the night were finished. **Lodge on seed 1:** thirteen of nineteen were finished. **Lodge on the default seed:** none. It needs 96 panes, and no crew has brought enough sand home there. On `2a4c2109` everything but the glass and the three doors behind it stood after about 18,000 ticks (1,141 of 1,240).
- **Running:** in the same cottage residents ran 4 percent of the time on the way at 04:15 and 50 percent on `93c9755c`. They got 0.078 and 0.151 blocks nearer to the goal in each tick. One run each, and the early one was stopped unfinished after 6,000 ticks.

What made the difference, largest first as far as it could be measured alone:

- **Ways** are planned ahead and run in straight lines, see [0053](DECISIONS/0053-planned-ways-at-a-run.md). A trip for material ends as soon as its bearer is back on the ground of the site. The way home had cost a lodge 17,540 and 19,310 builder ticks, and takes 9,405 now.
- **Stone** comes from a stair of the crew's own into the rock, 40 blocks and more from the house, which is closed again afterwards. Before, half of all trips for stone came home empty.
- **Ground** is cleared column by column without waiting for each drop. In the lab a cell costs 29 builder ticks instead of 44, on a slope 18 instead of 35. On the plot of seed 1 that alone showed no gain, because rock without a pickaxe and too few open cells held the crew up. A fix that opens more cells is written and left out until the rock rule is with it: the plot was not clear any earlier (21 cells left at tick 6,000 against 17).
- **Furnaces** are lit by whoever has nothing to do, and nobody waits for one that is still burning. They still burn far too little at the beginning, see below.
- **Gifts** go hand to hand on the way, and nobody counts any more on the pack of somebody who is cut off or lost. In a scene with the only logs on a small island a row of beams stood after 382, 382, 516 and 546 ticks instead of 997 (one run).
- **Tables** can be used by several at once. The two beside one had waited 67 and 69 ticks for a third who was still on the way, and take 14 now (one run each).
- **An axe** is made before a long load of logs, and whoever finds no free tree within reach goes home or to the next known wood. By the rule fixed before the runs it stays: on the default seed 4.46 logs for 1,000 builder ticks against 4.29, 21 percent of trips with three logs or fewer against 23, 1,400 ticks standing for wood against 1,800 (one lodge each, and the same direction on seed 1). It saved 5,500 of 143,000 builder ticks, since much of the time that was spent on looking is now spent on longer ways.
- **A lake without a way round** takes 325 ticks in `smokeSwim` (80 by 40 blocks, a wall at both ends) (263 in the final round) against 731 on ce92757, no damage. With the runner alone it had been 1,873: from a few steps away nobody sees still water, since its surface lies a ninth below the bank, so the lake looked like ground that ends. Now a walk looks once more, level with the water, and compares the way round with the swim while it runs.
- **Boards for a floor that stands.** In a house that stood already but for four boards and logs, everybody sawed all their logs on the first ticks for a floor nobody had seen yet, and four or five logs were missing in the end (`ScaffoldProbe`, case `window`, three of three). By the code a wait of 100 ticks that this work took away (e577dc88) had hidden it, since one look round takes 75. Nobody has put the wait back to prove that. The crew now looks at such a floor first: 335 of 335 three times, after 527, 704 and 873 ticks against 610, 638 and 758 on ce92757.
- **Steps** lead up to doorways on a slope, and a doorway that would lie behind a high bank is named in the status.

Checked on the delivered state (`74ac8355`), on a machine with four cores and a load of about 25:

| Check | Result |
|---|---|
| `./gradlew build` | passed, 2,126 of 2,126 unit tests. Two of them have a limit in real time, `SchematicFileTest` (5 seconds) and `TreeBookTest` (2 seconds to save on shutdown). They failed in earlier runs in which the build got about a seventh of a core, and passed three of three times alone |
| `smokeTest`, `smokeBase`, `smokeWilderness -PwildernessSeed=1` | passed, the shelters after 1,626 and 1,835 ticks |
| `smokeSwim` | all six trials, no damage |
| `smokeNavBench -PnavStrict=true` | 148 legs arrived, four into powder snow refused as intended, 84 percent of the long legs at a run, no damage. Costliest tick 20 ms on the busy machine |
| `smokeSchematicResume` | passed |
| `smokeTwinSites -PtwinCase=plain` | both houses finished |
| `smokeTwinRestart`, three runs | both houses finished in all three. Two passed, one failed the audit for one layer of snow on a roof, see below |
| `ScaffoldProbe`, case `window`, three houses | 335 of 335 each |
| Ordered cottage, and lodge on seed 1 | finished |

Controller 159 of 159 and desktop 236 of 236 ran on an earlier state of the night. Neither package was changed after it.

Tried and left out, with the numbers in [testing](TESTING.md): planks from the top of a column, a chest for the site, half loads for the last blocks and a share of the stairs along the eaves, wood from a mate for the first pickaxe, a wider search for sand, a new way of working in the stone pit, and a memory of back walls for the runner. None of them showed a gain, or each lost something else.

Open:

- **The lowest row of a lodge.** Everything but the floor stands on 64 stone bricks. In four lodges the first stones were home after 3,091 to 4,133 ticks and the 64th came out of the fire after 6,632, 7,718, 8,242 and 8,475, with more than 160 stones in the packs from tick 6,000 on in three of them. A furnace that burns takes nothing on top, sand for the panes goes in before the stones, and whoever finds no empty furnace leaves for wood with the stones in the pack. How much an earlier row is worth is open: the lodge with the latest row was finished first.
- **Bricks in the middle of the house.** In the lodge of 14,058 ticks a counter wrote down what the wall could take. At each reading from tick 5,600 to 9,400 it had room for 34 to 72 stone bricks and at most seven were in packs on the site, while 92 to 359 planks lay there and at most ten of them had a place. One lodge. The stones were there: about 264 in packs at the site at tick 4,400 with one furnace burning, about 140 at 5,600 with none. Those who brought them had no wood for the fire, and three of them walked off again for six logs each.
- **Small rests of stone.** In the lodge of 17,396 ticks 39 cobblestones lay in 16 packs at the end, one to three in most. A furnace is not lit for fewer than four, and the plan counts them as there, so nobody dug. Seven blocks took from tick 14,383 to 16,887.
- **Sand on the default seed.** The crews see enough of it, 81 dry blocks below a rim, but a trip walks at its own height and goes no more than three blocks down. In a scene at that rim the old code brought home none in two tries at the bed. A way down brought 12 to 21 of 32 wanted, but one of those who found sand did not get home in time and was hurt. It is left out until everybody gets back. Until then the doors wait for the panes.
- **A stair to the stone can stay open after the house.** The crew stops closing when the last block is laid. Afterwards only an idle resident closes it, only in civilization mode, and nobody has measured how long that takes. In seven older runs four of nine closings were given up with five or seven blocks open where it was looked at ("place dirt no accessible support"). The cause is known: where the ground falls away behind the fourth step, a place in the air counts as a hole, nothing holds there, and the real ones wait behind it. This is older than this change, and the repair is not in it.
- **Beside a bank** 4 of 75 builders laid nothing in 3,000 ticks and 4 more needed 2,390 to 2,735 for the first block. They stand on the bank and try one floor block after the other from there (`HillWaysProbe`). Its limits hold today's state and are no target.
- Between cells of different height the way still turns at right angles, and steep ground is still walked for the most part.
- The last sixty blocks of a lodge take about 1,300 ticks. In the real house most of them wait for the block next to them.
- In the walking bench a doorway in front of a house loses 4 of 12 walkers at the limit of 500 ticks, three times the shortest way. The older code lost all four of four. The ways round a ravine vary a lot on both, 368 and 610 ticks on the old code, 626 or not at all on this one. An unfinished house that is open on one side is never found on either. A repair for the ravine helped there (288 ticks three times) and made the doorway worse (7 of 12), so it is not in.
- Looking for material without a report is the most expensive walk: 335 legs and 59,508 builder ticks in one lodge, a third of them in vain. It leads 28 blocks straight ahead whatever hill lies there. `trip_times` now counts it.
- **Starts near one end of a lake without a way round.** In a simulation with 26 starting places it took 330 ticks on average to get back to the water, and up to 686 where somebody first runs to the far end. Water a whole block below its bank is not seen from afar at all. Neither has been measured on a server.
- **Over the roof.** On `b9ac552b` 1,239 of 1,240 blocks of a lodge stood after about 14,050 ticks. The last door was in the pack of somebody on the way home from the stone pit, who looked for the way down on the roof of the house, beside a bank as high as the eaves, until tick 18,000. In six of eight lodges at least twelve walks with 26,810 ticks together went over the roof although start and goal were on the ground, up to 4 percent of all walking there. This is older than the last change.
- **The end of a finished lodge.** In the run of 12,698 ticks all 1,240 blocks stood after about 10,780. Two residents then walked for earth twice to take the last temporary blocks off the ridge, and looked for the second load from up on the roof, where no way leads to any. Seven others waited. In the two runs before it the same step took up to 270 ticks.
- **Snow on a finished roof.** For a face a resident may set a temporary block into a cell with one layer of snow, and the layer is gone afterwards. That happened to the small house at tick 1,000, before the restart (`schematic_helper`). The rule for these blocks is the one of ce92757. The audit still counts it as a fault.
- Those who carry most of what the wall waits for still leave: 110 of 195 planks were away for 1,600 ticks for two blocks of earth, and three went for firewood with the crew's first stones.
- The number of diggers falls with the ground that is left, so the last 290 of 800 cells took 1,600 ticks.
- A resident breaks a row faster than a player could, since `BlockCut` and `Excavate` do not wait for the five ticks a client pauses after each block.

## December 25 · Residents run

Measured alone, before it was joined with the work above. A resident used to run only where the straight line to the goal was clear, and walked block by block with a stop at each turn everywhere else. Now ordinary ground is planned ahead and run in straight lines at any angle, see [0053](DECISIONS/0053-planned-ways-at-a-run.md).

[Navigation bench](TESTING.md#check-navigation-benchmark), one run each on 131 legs, ticks of all legs on which both arrived:

| Course | Old feet | Now |
|---|---|---|
| Wall, pocket and slalom | 1,077 | 347 |
| Hills, wood and village, 8 legs | 2,963 | 1,551 |
| Snow drifts, 3 legs | 424 | 366 |
| Ice, soul sand, honey, bushes, magma, farmland and slabs, 12 legs | 1,546 | 1,047 |
| 25 across a field | 2,433, all arrive | 1,939, all arrive |
| 25 through one door | 21 arrive | 25 arrive |
| 24 who meet on a path two blocks wide | 16 arrive | 24 arrive |

- No damage, nobody in the water, nobody on ground to keep off. Powder snow on every side is refused, as before.
- One leg is slower: the third in the village takes 133 ticks instead of 125 on a detour.
- **In ordinary life** ten residents on the cottage covered 0.078 straight blocks for each tick on the way, and 0.123 with this change (default seed, 6,000 ticks, one run each). On seed 1 it was 0.082 (one run) and 0.106, 0.115 and 0.126. Both sides were measured on 808daf47, before the last changes to building were merged in.
- **After a push** `HoleExit` and `HouseWalk` no longer hold the keys for the old step. In `PushedStepProbe` a piston put the old code into powder snow in 3 of 3 pushes. Now all nine pushes beside powder snow, an edge and water end safe (one run).
- Java unit tests: 1,773 of 1,773.

All walkers together first cost more than the old feet, up to 13 ms in the worst tick. They now share one budget for planning, see [0053](DECISIONS/0053-planned-ways-at-a-run.md#what-it-costs).

### Dead ends, walls and old paths

[Navigation bench](TESTING.md#check-navigation-benchmark), ticks of all legs, one run each on a machine with other test servers. "Before" is the run of December 25, 15:13 UTC, on an older base, so other changes lie in between as well. The courses with a new house or a pit across a known path came later. Their first run already had the first three of these changes.

| Course | Before | Now |
|---|---|---|
| Four round an open house | 1,586 | 959 |
| Ravine whose end is out of the straight line (rift2) | 626 | 282 |
| 25 through one door | 3,409 | 3,148 |
| 24 who meet on a path two blocks wide | 4,196 | 4,051 |
| 25 across a field | 2,033 | 1,932 |
| A new house across a known path | 448 | 285 |
| A new pit across a known path | 256 | 250 |

- Now 153 of 157 legs arrive and none fails. The other four are in a ring of powder snow and refuse to go, as they should. No damage.
- In between, single legs at the house and at the new house and pit failed in several runs, some of them because of a rule that ended walks which went to and fro. That rule is out again.
- The worst tick is 16.5 ms in the first leg after the start, 7.5 ms in the ring of powder snow and 3.3 ms elsewhere.
- Slower: one of 27 simulated walks between two banks takes 1,889 ticks instead of 878.
- Tried and left out: dropping the part of a way that comes back over a place still ahead. Over 141 simulated walks that saved 109 of 29,760 ticks, but one of 44 walks round a house no longer arrived.
- Focused unit classes only. The full suite runs on the joined version.

In seven lodge runs `HoleWatch` took somebody out of a hole 39 times. In 33 of these cases they were at a tree between leaves, and 24 of those 33 walked out without cutting or placing anything. Two changes, both with unit tests and not yet seen on a server:

- A leaf stays allowed when its cutter was only called away. Before, it counted as one that does not open, and three trees were given up with exactly that leaf in the way.
- An opened leaf starts the 30 ticks of vain walking again. Walking to and fro in one place still counts up to 300 ticks.

## December 24 · Integration with e8f0d9f

The local merge keeps the crew scheduler, materials, workshops and megabases from e8f0d9f together with xhigh schematic generation, terrain previews, crew recovery and site permission checks from 9b4ba00. See [0052](DECISIONS/0052-astra-schematic-files.md).

- The [two orders](TESTING.md#two-orders-at-once-and-the-building-scenes) finished in two disposable seed 1 runs with 25 residents. The last run passed at 12,077 ticks. The lodge went from 476 to 1,240 verified and the cottage from 130 to 142. Both yards passed cleanup.
- The [sealed window](TESTING.md) exposed two integration failures. First the crew waited at 33 of 34. Then it fitted the beam and replaced the glass but waited at 34 of 34 for an injured worker. With verified ownership of the glass and final site inspection, the two-person windowRest case passed at 772 ticks. The protected-area and snowy eave fixtures passed at 713 and 193 ticks.
- The general smokeTest passed both phases at 362 and 1,743 ticks. The three-person shelter checks passed at 1,657 ticks for smokeBase and 1,433 ticks for smokeWilderness on seed 1. With a simulated xhigh response, the ordered and automatic house [bridge fixtures](TESTING.md#astra-house-drawings) finished all 97 blocks at 877 and 682 ticks. Standalone Sunspire replay preserved 41,561 occupied cells across 198 states in a 97 × 97 × 50 file.
- The offline Studio repair scenarios passed for the cottage (622 blocks, two answers) and Aurelia (56,375 blocks, 29 answers across the master plan and sections).
- Windows, JDK 25 and Node 24.24.0. Java build passed with 1,665 tests passing and one skipped. Controller passed 159 tests, desktop passed 236 and its production build passed. Native host passed 58 with five ignored. No live server or external AI was used for these checks.

## December 24 · Both houses get finished

On `main`, not installed on a running server. Everything ran in disposable worlds, with no gifts of items during play, no external model and the shipped rate limits. The numbers were measured before the food and shield work was merged in, unless a line says otherwise. The reference is the snapshot that came with the [reproduction brief](CLAUDE_CONSTRUCTION_JOB.md).

The [two orders](TESTING.md#two-orders-at-once-and-the-building-scenes) stood still because of many small things at once. Builders walked over the whole plot for each block and climbed a new pillar for every few. A teammate on a fruitless trip counted as supply for hours. A cell was given up because of snow nobody had looked at. Doors were drawn with a hinge the game never sets. After a restart old temporary blocks turned into obstacles. The change is described in [ADR 0046](DECISIONS/0046-building-crews.md).

| Scene, seed 1, 25 residents | Before | Now |
|---|---|---|
| Lodge, undisturbed | 657 of 1,240 after 36,000 work ticks | finished, 16,856 |
| Cottage, undisturbed | 136 of 142 after 36,000 | finished, 2,294 |
| Longest pause of the lodge | 3,720 | 1,812 |
| Clicks nobody could make, lodge | 5,587 | 5 |
| Lodge with a raid | 654 after 36,000 | finished, 13,534 |
| Cottage with a raid | 141 of 142 | finished, 2,241 |
| Lodge over a restart | 613 after 36,000 | finished, 12,743 |
| Cottage over a restart | 141 of 142 | finished, 2,644 |
| Last twelve blocks of the cottage, three builders | 0 of 4 runs | 3 of 3 runs, 1,192 to 2,160 ticks |
| Deaths | 0 | 0 |

- **Speed with full packs.** One builder on the cottage 2,297 → 1,282 ticks, four builders on a small lodge 4,611 → 2,724. Sixteen builders finish the 1,240 blocks in 2,566 ticks where the old crew stood at 966 after 4,000. One run each. How that compares with real players is in [player pace](PLAYER_PACE.md).
- **Material.** Over the whole lodge about a third of the crew's time goes into fetching, a quarter into waiting, mostly for the course below, and a fifth to a quarter into walking. Laying blocks is one percent. Fetching and waiting are the next things to make faster.
- **Hand-overs.** About a third of the hand-overs between builders succeed, as before. The longest one is shorter.

**Together with the food and shield work.** One run each on the code that is on `main`:

| Scene, seed 1 | Lodge | Cottage | Longest pause of the lodge |
|---|---|---|---|
| Undisturbed | finished, 16,051 | finished, 2,067 | 1,559 |
| With a raid | finished, 18,246 | finished, 1,899 | 3,419 |
| Over a restart | finished, 24,783 | finished, 2,704 | 6,923 |

Nobody died and nothing was left over. Of two earlier restart runs on this merge one failed. Both houses stood, but a furnace and one block of dirt were left in the yard. The furnace is fixed: a builder waited on top of it, so nobody could take it away, and the rule for breaking blocks did not let a crew take a furnace from its own yard. `KilnTopProbe` shows both. **The dirt can still happen.** It was a step in a pit three deep beside the house, and the clean-up does not look below the ground beside the plot.

On the same code `build` with 1,649 unit tests, `smokeBase`, `smokeWilderness` on seed 1, `smokeSchematicResume` and the wall and snow runs passed. `smokeCoordination` fails now and then, and did so before this work: with two servers on the machine it passed five of five here and five of six on the old `main`. In about one of twenty hand-overs the donor picks up its own logs and has to try again, which the scene counts as a failure. With more servers on the machine the split of work also comes too late for its 400 ticks.

**Required checks.** On that code `build` and all the checks the brief lists passed. `smokeSiteHoles` failed in two of its 42 cases. The next section is about them.

## December 24 · Builders that got stuck

Not installed on a running server. Two of the 42 hole cases failed after the work above. Both pass now, and all 42 passed in one round on the final code. Limits and scenes are unchanged. `mate` still goes over its limit now and then: a helper without tools waits indoors while a teammate closes the last opening, and has to break a few boards by hand. It is out every time, after 174 to 264 ticks where 200 are allowed. The old code did the same (245 and 249).

| Case | Before | Now, eight copies |
|---|---|---|
| `door-boards`: a nearly finished house with a ditch before its only door. Longest time in the ditch, 200 ticks allowed | 229 to 444, none of eight copies passed | 124 to 174, all passed |
| `closet-bare`: a builder in a closed shaft of finished walls, then on top of the wall | five of twelve copies stayed up there or fell back in for good | out in 109 to 124, all passed |

- **At the door** the builders spent up to 250 ticks indoors turning toward ground behind finished walls. They now look only at what shows through a gap from where they stand. For the rest they look out of the door first and leave the house (`lookRound`, `outFirst`). The same goes for a trip for earth or wood that starts indoors.
- **On the wall** two things went wrong. A builder set out for logs from up there, where no walk leads down, and it stepped back into the shaft it had just left, because that was the only lower place it had seen. It now comes down before a trip and refuses a step off the wall while a shaft is the only known way (`firstDown`, `hop`). The way down is still a drop of up to five blocks and costs about half a heart.
- **A third one turned up while checking.** One of four big runs hung for good at 1,236 of 1,240 blocks. A roof corner needs a column of supports, and the climbing pillar of a teammate stood in its place. The crew ticked those cells off as supported, the teammate took the pillar down again, and the next support up had nothing to rest on. The gap is older than this work. A support now counts only while a block stands there (`select` in `SchematicBuild`). The one exception is a support the crew took away on purpose because it shut the last open side of its own block (`unseal`). Without that exception a raid run of the first version of this fix hung at 1,236 of 1,240 for good: the crew removed that support 44 times and laid it again each time. `PropGoneProbe` shows it: never finished within 2,400 ticks before, 327 now.
- **A fourth one, also older.** In about one of ten runs of `smokeSchematicResume` a builder needed one block of cobblestone or a torch while the only one was in the pack of a teammate on a climbing pillar. Asking for it failed, so it set out to make a pickaxe. In that treeless world the tools cost the last logs of the house, and the crew stood still. Such a trip came up in 2 of 21 runs of the old code (4,167 and 4,515 ticks where the others take 1,300 to 2,400) and in 2 of 16 with only the fixes above, both of them stuck for good. Nobody sets out any more while the packs at the site hold all that is missing, for up to 1,200 ticks (`CrewStock.soon`). Ten of ten runs then passed without such a trip, in 1,125 to 1,994 ticks.

**Checks on the final code**, all in disposable worlds:

| Scene | Result |
|---|---|
| Hole cases | 42 of 42 passed |
| Two houses, plain | whole after 1,972 and 15,486 ticks |
| Two houses with raids, three runs | whole after 2,661 to 4,192 and 13,026 to 15,743 ticks. The old code took 2,504 and 19,970 in one run on the same day |
| Two houses with a restart | whole after 2,284 and 10,356 ticks |
| `smokeSchematicResume`, three runs | passed in 1,591 to 1,936 ticks |
| Base, wilderness seed 1, wall, snow, `KilnTopProbe`, `PropGoneProbe` | passed |
| `./gradlew build` | 1,653 tests, none failed |

The spread between runs is large. The small house alone took 940 to 1,317 ticks in seven runs of the new code and 890 to 1,296 in seven of the old, so no change of speed is claimed.

Still open: `CrewStockProbe` leaves two of its twelve cases unfinished after 6,000 ticks, `flat` (the stone lies under snow and nobody has seen any) and `roof` (nobody has the last sandstone, and the nearest sand is 42 blocks away). The old code leaves the same two.

## December 24 · Materials, Astra and large bases

- **One shared book of finds.** What one resident sees, holds or finds in a chest counts for all of them and is saved with the world. 57 families are to be found, six are known from the first day. Each material is unknown, discovered, obtainable or in stock ([ADR 0044](DECISIONS/0044-materials-and-drawing-language.md)). In the scene six families were in the record 64 ticks after three residents had found them, and all six were back after a real restart with only a newcomer on.
- **The drawing language** has shapes, sections and repeats in place of 96 single strokes, and knows direction, halves and joints of a block ([ADR 0048](DECISIONS/0048-drawing-language.md)). Of the 1,311 blocks of the game 1,072 can be drawn, 56 can never be placed by a player and 183 are left out on purpose.
- **Shapes in the world.** 810 stairs, doors, lamps, walls, beds and the like were ordered in small yards and compared with the drawing: 685 exact, 123 with a difference that does not matter such as a leaf's distance, one wrong, one never laid.
- **From a drawing to a house.** A cottage of 622 blocks in the new language went through Studio, the owner's approval and the building site. Six residents laid 608 of its blocks in 16,721 ticks. The model's answer was a prepared stand-in, because no paid request was made.
- **Large bases** are planned as one master plan with up to 64 sections ([ADR 0050](DECISIONS/0050-megabases.md)). A drawing of 268,800 blocks is analysed in 3.0 seconds outside the server thread. A castle of eight sections and 2,032 blocks was finished by twelve residents in 17,177 ticks, with nothing wrong and nothing forgotten. The blocks lay ready in a depot. Nothing larger was built.
- **Late game.** One enchanted shovel after four looks at the table brought 12 mycelium and mushroom blocks home. Glowstone (30 dust) and blackstone (25) came home in 1,413 ticks from a staged cavern. Quartz comes home but slowly: 92 pieces in 19,115 ticks over all trips that returned with any, about 208 ticks each. A traveller died in a lava lake on the last run. The step that led there is removed, and no scene has run since. An order for 40 quartz blocks was still at 0 after 6,400 ticks. Residents leave alone what somebody built in the Nether, shown by unit tests only.

## December 24 · Chests in the houses, and blasts

- **Storage.** Chests in a finished building belong to the crew's storage. New chests go into a house, and those that stand about are emptied, taken down and carried in. In the scene with a real restart in between four chests outside became none after 2,022 ticks, 176 of 208 goods lay indoors and another resident had fetched the other 32. A full pack was unloaded in 130 ticks without a new chest outside, and a player's private chest was not touched. A full house, joined chests and `/olympus sharehouse` have not run in a scene.
- **Damage record.** Every block that a blast destroys near a building is noted with its state: 241 of 241 in the scene, none wrong, and the same after a restart. Before nothing was noted. ([ADR 0051](DECISIONS/0051-damage-record.md))
- **Repairs.** Damaged houses are usually rebuilt, with known gaps after a restart or a Stop. After three creepers at once 37 of 310 blocks were gone, the house was whole again after 6,980 ticks and the chest contents were back. The scene with a restart has not passed in five runs: twice the house was whole and only a furnace or the crew was late, three times one or two blocks stayed open or the run crashed on a fault that is fixed. After Stop and Start 9 of 39 blocks were still open. Residents sometimes use up iron they picked up from a broken chest. Craters in the yard are mostly filled (57 open cells to 21, 139 to 38) but not completely, because residents dug new stairs there. They no longer start a mine beside a building, which no full scene has confirmed yet.
- **Creepers near the houses.** Over eight situations with six rounds each there were 31 blasts near a house before and 7 now, 73 house blocks lost and 33. Six of the 7 blasts are a lone player with no resident near, whom nobody protects. Without that case it is 25 to 1. The game rules, the spawning and what a creeper can destroy are unchanged, so zero is not promised.

## December 24 · Astra schematic generation

The local controller now requests GPT-6.3 Astra at xhigh for Studio and surveyed houses. The shared writer creates [Sponge v3 files](DECISIONS/0052-astra-schematic-files.md) from the returned title, states and coordinates. Studio accepts larger plots and directional, decorative, farming and redstone states. Mapped sites still restrict materials to their survey.

With Node 24.24.0, the [offline file test](TESTING.md#astra-house-drawings) packed the owner's Sunspire schematic into a synthetic completion, passed it through the standalone controller and reopened the resulting file in Studio. The title, 97 × 97 footprint, height 50, all 41,561 occupied coordinates and 198 distinct states matched. An independent Studio export and reopen also matched. This measures fidelity only. Live Astra quality, model support for the requested effort on the owner's account and generation time remain unverified.

Both disposable three-resident bridge scenarios exercised a simulated xhigh provider over the authenticated connection. The ordered house passed at 860 ticks and the automatic founding house at 716. Each matched 97 occupied blocks and 53 air cells after cleanup. The JDK 25 build, Astra schematic smoke, starter base and seed 1 wilderness checks passed. The controller passed 116 tests and the desktop passed 206. The native host passed 56 with five ignored. Both desktop builds succeeded. No live generation, installation, order or restart.

## December 24 · Sunspire Citadel

The local [Sponge v3 exports](SCHEMATICS.md) include a 97 × 97 footprint with 50 layers and 41,561 occupied cells. The optional 25 × 31 greenhouse cutouts contain 3,597 and 3,533 cells. The Node 24.24.0 Studio reader and mesh builder reopened all three. The Java 26.4 registry, a standalone copy of the support verifier with a light estimate for crops, and the Olympus analyzer with an empty recipe snapshot found no unsupported blocks. The crop light estimate propagated fixture light through air and crop cells without sunlight. The 15 enchanting shelf positions, 7 × 9 clear portal opening and four hopper routes were checked from the plans. No test world, crew order or model call was used. Check live redstone, growth and collection in isolation before relying on output rates.

## December 23 · Lighthouse preview and drawing failures

At 22:16 Eastern the 10 × 10 Lighthouse request reached the controller's geometry check. The old error discarded the particular reason. A repeat on the same plot and brief at 22:29 reproduced a disconnected component (`FLOATING`) in 44.9 seconds. The Studio displayed the failed check and the provider stayed ready. The second authorized preview at 22:35 passed in 40.2 seconds with the revised support instructions. Studio rendered 603 blocks, 27 high, on the shoreline at 441, 731 and enabled survival review. These were the two authorized live previews. Neither placed an order. The controller restarted between them, so the second request used the new general guidance. Only the offline tests exercised the remembered correction.

Studio repeats the mapped allowed materials and finite counts in the drawing instructions. It accepts equivalent cuboid notation and still checks entry, support, stock, bounds and block limits. Validation failures carry a fixed code through the fallback wait. They no longer trip the provider circuit breaker for a geometric error. The active plan remembers only a digest and code for the latest rejected draft. The next matching request gets a fixed hint, and a successful match clears it. There is no automatic paid retry.

The [offline design checks](TESTING.md#astra-designs) passed with 112 controller and 203 desktop tests. The Java build passed with 1,140 tests passing and one skipped. The disposable Astra conversion scenario verified 97/97 cells in 817 work ticks. The live lighthouse was previewed only.

## December 23 · Protected snow and the sandstone ridge

At 22:07 Eastern Frostpine Lodge had verified 653/1,240. The spawn square covered 384 of its 587 remaining cells, including all 71 outstanding stone bricks. Multiple workers were attempting to clear the same restricted indoor snow. Northwind Cottage had verified 137/142 outside that square. The five outstanding cells were all sandstone near the two ends of its roof. The server repeatedly logged that workers could not reach a face to click.

Fresh commissions check the entire site for protection before reserving it. Existing orders keep their progress and recheck permissions as they pick work. In the disposable [site test](TESTING.md#check-site-permission), approval failed for an interior restriction with clear corners. When protection was added after approval, four workers placed all 150 permitted planks before the restriction lifted and finished 180/180 in 613 work ticks.

Three supplied workers on the [snowy ridge](TESTING.md#check-snowy-ridge) made zero placements in 8,000 work ticks with the old approach. They now look steeply upward, can start a pillar on one replaceable snow layer and walk around to inspect the far eave. They verified 130 existing cells, placed all 12 missing blocks and removed the temporary supports in 796 work ticks. The [winter workshop](TESTING.md#check-winter-workshop) passed at 54/54 in 2,170 ticks with all roof snow intact. The [snow floor](TESTING.md#check-snow-floor) passed at 55/55 in 210 ticks and the 11-high wall at 33/33 in 334 ticks.

With the same world, 25 identities and both original orders, the installed server reloaded 653 and 137 verified blocks at 22:11 Eastern. The operator requested a zero vanilla spawn radius for this installation. Sixty of the next 64 verified lodge cells were inside the old protection square. The cottage reached 142/142, then workers kept trying to walk four blocks up to a roof support. The placement planner already checked whether a high ledge had a walkable route. Clearance now checks this too. With a tracked step left above the [snowy eave](TESTING.md#check-snowy-eave) and receipts for all 142 cells, the three-worker test cleared it in 180 work ticks without replacing house blocks.

The original crew finished Northwind at 22:18:22 Eastern before installation of the cleanup change. Its receipt contained 142 verified cells and zero temporary blocks. A first attempt to apply the high-ledge walk check during active construction also stalled the [restart scenario](TESTING.md#check-resume) at 243/246 with dirt in a required plank cell. Limited the new clearance checks to the end of construction. The restart then passed at 246/246 in 2,799 work ticks with 99 prefilled. The eave passed in 180 and the ridge in 793. The empty-inventory base took 1,640 work ticks. At normal speed on seed 1 the crew finished a lit shelter at (169, 70, 157) before nightfall in 2,000 work ticks.

## December 23 · Snow inside unfinished rooms and workshop access

Between 18:36 and 18:48 Eastern, Frostpine Lodge moved from 473 to 475 of 1,240 and Northwind Cottage from 112 to 130 of 142. Logs showed repeated failures to install furnaces and crafting tables, retries for stone bricks and glass, and floor cells with no reachable click. The live survey showed snow but did not establish its depth. One worker's failed supply attempt could delay the whole crew for 1,200 ticks. Other workers now get a chance to supply the same item before a shared retry.

The [mixed-depth floor](TESTING.md#check-snow-drift) stalled at 150/180 after 2,000 work ticks before the fix, exactly the 30 deeper cells short. Four workers now clear the drifts and place 180/180 in 525 work ticks. The [single-layer floor and chests](TESTING.md#check-snow-floor) still passed at 55/55 in 159 work ticks.

The initial [workshop](TESTING.md#check-winter-workshop) on single-layer snow stalled at 50 prebuilt cells with zero clicks in 3,600 work ticks. Two workers completed it in 2,382 work ticks after the fix. The stronger test with two-layer ground finished at 54/54 in 2,857 work ticks, including all four paid placements. The crew cleared both indoor patches and left all 25 roof patches at their original depths. During active construction the crew rechecks up to 32 planned room cells per site tick using its own observations. A floor with two air cells and higher cover in the drawing counts even before the roof is finished.

The Java build passed with 1,138 tests passing and one skipped. The [three-worker base](TESTING.md#check-base) started empty and finished 33 blocks in 1,644 work ticks. On [generated seed 1](TESTING.md#seed-one-shelter) at normal speed, Atlas, Athena and Hermes spawned at (166.5, 70, 152.5), (159.5, 70, 167.5) and (161.5, 70, 157.5). They enclosed the shelter at (161, 71, 150) before nightfall with 31/31 placements in 1,700 ticks, without lighting. Live recovery on the existing snowy orders remains unverified.

The 19:00 Eastern restart loaded the tested server jar with the same world and 25 original residents. Both builds resumed by 19:01:19 with their previous counts. By 19:02:10 the crew had placed one additional glass block at Frostpine (477/1,240) and one additional sandstone at Northwind (131/142). Both totals were unchanged at 19:03:28. The new log had 18 installation failures and 181 deferrals reporting no reachable click. These are event counts and can include many retries at the same position. The restart restored both orders but sustained recovery and live snow cleanup remain unverified.

At 19:04:15 Frostpine had reached 485/1,240 with eight additional stone bricks verified. Northwind remained at 131/142 with 11 sandstone outstanding. Repeated misses clustered at the ends of its highest roof course. The [reproduction brief](CLAUDE_CONSTRUCTION_JOB.md) includes the cottage geometry and a controlled 12-block partial start.

## December 23 · Snowy construction sites and mapped previews

Two existing builds were competing for help. The smaller order had eight workers and zero verified placements on a snowy site. The planner aimed above the outline of a single snow layer. On the [five-worker floor](TESTING.md#check-snow-floor) this reproduced zero progress through 500 work ticks. After aiming at the actual surface, verifying the sight line from the worker's eye and allowing another aim before a walk, the crew verified 55 cells in 55 clicks over 192 work ticks. Two plain chest pairs opened as 54-slot inventories on perpendicular axes. Two explicit singles stayed single. A prior single is left intact. The separate six-worker parallel floor check completed 72 cells in 308 ticks.

Volunteers favour more outstanding work per worker with a footprint cap. Existing file identities stay stable while generated filenames get readable titles. Projects can show each active schematic by world, origin and fingerprint. Studio and Projects render a 20-block margin of the mapped surface around a selected drawing. It is a height field from observed map colours. Cliffs and block appearances are approximate, unmapped columns stay empty and the preview geometry is excluded from exports and costs.

The earlier 87-stroke Winter Spruce design took 39.1 seconds and used 1,240 placements. Astra now gets guidance for hollow roofs, differentiated wings, entrances and access to storage. The shared material checks allow wood slabs, fences and glass panes where supplies permit. The model still authors the geometry. No new paid design was sampled for this change. The offline Astra construction check verified 97 of 97 placements in 497 work ticks. Neither design latency nor build throughput is a controlled comparison with earlier templates.

The [ice haul](TESTING.md#check-ice-timber) reproduced bot18's repeated failure at 520, 63, 635. With no roof over solid ice, surface navigation now takes precedence over a mine stair search. The worker reached the yard with 35 stacks by tick 212. The original timber check passed at tick 470 and the loaded site return delivered 448 cobbled deepslate while retaining 15 diamonds.

At the foot of the bank the loaded worker exhausted the 1,200-tick limit. A single detour along visible ice brought the same load home by tick 397. At the cottage one builder reserved 58 sandstone while two waited. The field supply unit check now divides that shortage into 20, 20 and 18 with three available workers. A trip still reserves its whole assigned amount after the first pickup.

Windows with JDK 25 and Node 24.24.0 passed the Java build (1,138 passed, one skipped), 111 controller tests and 203 desktop tests. Vite built with the existing chunk size advisory. The final rerun passed the three-agent shelter at tick 1,663, the seed-1 wilderness shelter at tick 1,730 and the six-agent two-floor check in 310 work ticks.

Checked both previews in the installed desktop with 338 of 338 columns mapped at Frostpine and 49 of 49 at Northwind. The same world, 25 identities, project coordinates and fingerprints survived the final restart. Both orders recorded fresh placements and bot18 completed the return to the yard. Some retries for unreachable supports and waiting builders remain. The three-way sandstone split is a unit result only.

## December 23 · Design studio and loaded miners

Studio now keeps the in-flight request, original plot and book in the app while tabs change. The navigation indicator remains visible elsewhere. Messages shows the brief, dimensions and designer instead of printing the survey or drawing JSON. The survey also checks mapped surface blocks within 96 blocks for materials missing from the foundation sample. The original 26 × 13 snowy plot had no sampled trees or rock despite nearby spruce and stone. Finite stock counts still apply to other materials.

Three Studio requests failed at about 30 seconds. The drawing budget is now 105 seconds with 110 seconds overall in the controller, 115 on the server and 120 in the inbox. A later attempt still failed at 32,791 ms. Its rejected output was not recorded, so the exact cause is unknown. The controller now gives Astra the numeric coordinate bounds, asks for compact strokes and accepts up to 2 MiB of event framing for drawings. Ordinary messages keep the original limit. Provider telemetry records the stage and response sizes without retaining rejected drawing content. The 96-stroke limit and geometry checks remain in force.

One owner-approved preview through the installed dashboard returned in 39,123 ms while Messages was open. The saved Winter Spruce House plot produced a 26 × 13 × 14 drawing with 87 strokes and 1,240 occupied cells, including 20 chests, seven furnaces and five crafting tables. The 449,899-byte stream contained 2,307 characters of final JSON. Studio displayed the 3D preview and enabled survival review. The Sponge v3 export reopened with every occupied coordinate and block type matching. No construction order was placed. The same world and 25 resident identities were verified after restart.

On Windows, Node 24.24.0 passed 111 controller and 200 desktop tests. Four isolated UI checks covered successful and rejected receipts while away from Studio, both with and without a running server. The production web and native debug builds passed. The locked native suite passed 56 tests with five ignored. JDK 25 passed 1,136 tests with one skip. The disposable three-worker shelter placed 33 blocks by tick 1,642, the seed-1 shelter lit a torch by tick 3,000 and the stocked town retained 309 and 181 placements at tick 8,146.

When local unloading and the normal return route are unavailable, a loaded miner can now cut the visible ceiling and pillar up one block at a time. The [dry shaft check](TESTING.md#check-chest-ascent) reached Y65 from Y33 and stored raw iron by tick 645. On the live server bot5 completed the ascent after combat in 24 seconds. Subsequent walks to storage reported unsafe terrain. The live deposit remains unverified.

## December 23 · Timber across frozen and open water

The live log showed bot8 repeatedly rejecting visible spruce around the frozen inlet as `out of reach UNSAFE`. The walking check rejected the ice underfoot and the shared vision cache discouraged other gatherers from trying the same trunks. On open water, a short tree approach had no swimming fallback and the gathering job aborted even deliberate swims.

Disposable runs with one empty-handed worker and no external model measured the following.

- [Frozen inlet](TESTING.md#check-ice-timber), generated terrain, 100 target TPS. From (564, 63, 669) the original first-kit job ended on tick 242 with zero logs and no displacement. The revised job climbed onto the bank and held three spruce logs on tick 436, dry and unhurt.
- [Open water](TESTING.md#check-swim), flat test channels at normal speed. Before the swimming change the eight-block trial timed out at 2,400 ticks on the near bank. In the full six-trial run the eight- and 24-block jobs collected three logs apiece in 359 and 471 ticks, spending 29 and 83 ticks in water. Both retained 300 air and took zero damage. The longer crossing ended on packed ice.
- Java build passed with 1,136 tests passing and one skipped. All 21 [strict navigation legs](TESTING.md#check-navigation-benchmark) arrived without damage.
- [Three-worker shelters](TESTING.md#check-base) passed at normal speed. The empty-inventory base finished 32/32 with a torch. On seed 1, Atlas, Athena and Hermes spawned at (158, 71, 151), (162, 71, 155) and (151, 75, 154). The enclosure at (157, 71, 149) finished 31/31 before nightfall, unlit, at the 1,000-work-tick check.

After the approved in-place restart, the running jar matched both test builds. The world ID, seed and all 25 agent identities, modes and priorities matched the pre-stop snapshot. During nine seconds of ordinary play the observed log counts for bot9, bot12 and bot22 rose from 2, 0 and 2 to 5, 4 and 5 spruce logs. The swimming measurements above come from disposable worlds.

## December 23 · Food and shields for miners

Not installed on a running server. Everything ran in disposable worlds, with no gifts of items and no change to the terrain.

**What was wrong**

- Miners were not allowed to hunt at all. Of 18 miners in the three runs before this change, two took anything to eat on the first descent. At 17 food or less a wound does not close, so one hit stayed for the rest of the trip.
- The path search refuses a goal more than 32 blocks away. Every hunt that was allowed to look farther failed at once, also the emergency hunt of somebody starving.
- A single ingot was smelted with a board even with coal in the pack. One miner stood there with eleven iron and could not make a pickaxe, because the furnace had burned the wood for the handle.
- Coal burns on after the last ingot. A furnace that was still hot counted as "in use": it could neither be used again nor packed. In the three runs before, packing failed 38 times and worked 19 times.
- In 30 of 43 samples of a miner that was hurt and too hungry to heal, there was rotten flesh in its pack. It was only eaten close to starvation. One miner died with six health and seven pieces of it.
- With exactly three iron the pickaxe comes first, which is right. But the miner then went straight to the diamonds, where there is hardly any iron, and the shield never came.

**What changed**

- A miner with fewer than three portions takes an animal from a herd in plain sight, up to 48 blocks away, as long as two of the kind stay (`Hunt.forMine`). It does so by hand while it has no axe. On the default seed three of six miners still had none between tick 2,500 and 4,500, and had walked past the herds by then. If there is none in sight it walks back to a herd that somebody in the crew saw within 72 blocks (`HerdWalk`, `event=herd_walk`). The report only says where to walk. A herd that has moved on is nobody's mistake and is not visited twice.
- A hunt walks up to a distant animal first and then checks everything again with a clear view.
- Somebody hurt who is too hungry to heal cooks carried meat where it stands (`FieldMeal`, `event=field_meal`). Without the means for that it eats raw red meat, and then rotten flesh, but only after a minute with the wound (`MealPolicy.endured`).
- With two or more coal in the pack one of them pays for a small batch while wood is short. A hot, empty furnace may be used again or packed. Fuel it did not need comes back.
- The miner packs eight more boards until it has a shield, smelts the ingot for the shield in the same fire as those for the pickaxe, and looks for a fourth iron for up to 1,800 ticks before it goes deeper (`event=shield_iron`).

**Before and after.** `smokeNights -PnightsCrew=10 -PnightsTicks=48000`, ten players without any items, one run for each seed. "Before" is `a262688`, "now" is the final code.

| | Default seed | Seed 791 | Seed 100 | Together |
| --- | --- | --- | --- | --- |
| Miners' samples in caves without a shield, after tick 12,000 | 24%, now 16% | 47%, now 38% | 55%, now 7% | 42%, now 20% |
| Miners' samples hurt and too hungry to heal | 0%, now 0% | 22%, now 9% | 25%, now 2% | 16%, now 3% |
| Bots that made a diamond pickaxe | 6, now 6 | 5, now 8 | 1, now 3 | 12, now 17 of 30 |
| Field furnace packed / left behind | 5 / 11, now 15 / 1 | 7 / 13, now 18 / 1 | 7 / 14, now 15 / 0 | |
| Meals eaten | 8, now 5 | 4, now 10 | 12, now 7 | 24, now 22 |
| First house, tick | 15,035, now 14,327 | 12,398, now 15,529 | 18,897, now 26,887 | |
| Deaths | 0, now 2 | 3, now 3 | 5, now 1 | 8, now 6 |
| of these, miners | 0, now 1 | 0, now 3 | 2, now 1 | 2, now 5 |

Miners are better equipped. **That fewer of them die is not shown.** Three runs are too few to count deaths, so here are all full runs of this length: about one miner died in each of the 28 before this work (28 in all, on several versions), and about one in each of the 8 with it (8 in all). Deaths of the whole crew went from 1.9 to 1.4 for each run.

The first house came later on two seeds. The style of the house is drawn anew for each world and moves this time by thousands of ticks. With the same style (`-PnightsStyle=medieval`, seed 100, 30,000 ticks, one run each) it was finished at tick 22,716 before and at 17,219 now. In those two runs the crew ate two meals before and nine now, and one bot died in each.

**Still open**

- Miners drown. Two of the last eight miners who died did, and at least two before this work. Sand or gravel falls into a flooded shaft, the miner swims up under solid rock and does not cut its way out in time. This has nothing to do with food or shields and is the next thing to look at.
- The other deaths of miners are mostly skeletons, three of them before tick 13,000, when nobody has a shield yet.
- Only four of 18 miners had food on the first descent of the final runs, three of them on the default seed. On seed 100 there is hardly a herd near the start. On seed 791 there are mostly one or two animals of a kind, and those are left alone on purpose.
- Miners spend more of the first 13,800 ticks on wood: 27% before and 34% now on the default seed, 11% and 21% on seed 791, 21% and 22% on seed 100. The first iron pickaxe came later on the default seed (tick 13,570 after 7,610) and earlier on the other two.
- Five tests fail now and then or always, on `a262688` in the same way, and were not repaired. `smokeCommons` is the known case from the entry below. `smokeFoodRequest` always fails: the helper now walks to the patient, and the test expects the patient to come. `smokeLoadedReturn -PridgeReturn=true -PshaftReturn=fieldMiner` starts a hunt although a plot is free (once in three runs before, three times in four now). `smokeProgression` can stall at a lectern. `smokeMining -PmineFlood=trapped` failed once in 12 runs before and four times in 13 now. There the miner always gets out. If it does not pick up the first stone it broke, it climbs onto its own cobblestone dam, and the test only accepts the rock on the other side. This held in all 25 runs.

**Checks**

All 1,139 Java unit tests pass, and the full build. In disposable worlds 147 server scenarios ran in one round on the final code: 139 passed at the first try. The five cases above failed, and so did three others:

- `smokeFoodTrip -PfoodTrip=furnace` failed because the server did not confirm a workbench, so nothing was cooked. That happens on `a262688` too, in 4 of 17 food trips.
- `smokeFoodTrip` in the field case: the bot ate and came home. Either the test overlooked the campfire or the bot left its charcoal behind, and the log does not tell which. The test now looks two blocks around the cook and not only beside it, and says which of the two is missing. All 20 food trips after that passed.
- `smokeCraters` left one block of 46 open beside a door, because no place to stand on was found. It passed 3 of 3 times afterwards, as it does on `a262688`, and in the six rounds before.

The scene for hunting by hand (`-PmineBay=fists`) ran on its own and passed. `smokeBase` took 1,709 ticks and `smokeWilderness` on seed 1 took 2,194. `smokeCoordination` passed alone on the machine with and without `-PawaitDesign=true`. The controller and the desktop app were not changed and not tested.

## December 23 · First tools and diamond gear

Not installed on a running server. Everything ran in disposable worlds, with no gifts of items and no change to the terrain.

**What was wrong**

- A bot without a job in a new world waited for others to bring wood. It had no axe, no pickaxe and no weapon meanwhile.
- After the diamond pickaxe every further diamond went into armor. Nobody made a diamond sword or axe in the three baseline runs.
- Two or three bots find almost all diamonds. A finder kept every diamond for its own set, and only counted as able to give after a full set of armor and 16 to 24 diamonds more. The others never got a pickaxe. That, and not the digging, is why diamond tools were rare: at depth a miner already digs close to its physical speed.
- Several miners stood in one place for thousands of ticks, so they never reached the diamonds.
- Five scenarios for tools and the way home had been failing for a while, on `0c49620` as well: `smokeSparePick`, `smokeCaveAscent` and `smokeLoadedReturn` with `hadesBank`, `artemisBank` and `siteHaul`. The full mining list had not been run since `9fd085d`. The two bank cases pass there 8 of 8 times and fail on both lines that were merged afterwards (`870e22b` and `d11a805`). `siteHaul` had two causes: a slow login made the test skip laying its own ground, and the first version of `haul_ledge` below broke it once more. Both are fixed.
- A builder who stands in grass does not see the ground beside it and reports "no accessible support". On seed 791 three builders waited more than 20,000 ticks for one footing. Happened in 2 of the last 5 runs there.

**What changed**

- A bot with empty hands and no job cuts three logs from a tree it sees or that was reported, and makes an axe and then a pickaxe. This is a small addition to the supply roster, not a system of fixed jobs.
- `GemPlan` sets the order for diamonds: pickaxe, sword, axe, armor, shovel. The sword is left out where fighting is switched off.
- Pickaxes for everybody come before armor for one (`CrewGems`). While somebody in the crew has no diamond pickaxe, a miner with its own pickaxe, sword and axe takes up to nine further diamonds to the shared chest instead of making armor, turns back for that (`event=gems_home`) and is not called to a building shift on the way. Whoever has no pickaxe fetches three. Without a house or a crew chest on the surface there is nothing to share through, and armor comes next as before.
- A miner counts the wood in the pack as handles, and makes the next stone pick before a worn one sends it home.
- `MineFlood` also stops water that comes over the first seal at head height. Before, a miner in a cut stair stayed in the current (`-PmineFlood=stair`).
- A builder cuts the grass it stands in when that hides the footing, also double grass over the eyes.
- A bot leaves a standoff after a limit instead of standing in it: a creeper that never comes closer (`CreeperDefense`), an archer across a gap (`ArcherTruce`, half a minute without a mark on either side), and a haul home that is repeated without getting there (`HaulRounds`).
- Water plugs of the crew may be cut again, also by somebody standing in running water. A bot without a pickaxe makes one from the wood it carries.
- A miner that keeps meeting sculk, or backs up five times without getting deeper, goes a long way back and digs somewhere else. Before, it went six to eighteen steps back into the same cave.
- A loaded miner on a ledge that leads nowhere steps back down once and lifts itself out along the bank (`LoadedReturn`, `event=haul_ledge`). Better walking had begun to take it up there, and the old rescue only knew miners who had slipped down again.
- A mine entrance under open sky needs no stair up to daylight. `MineTrail` remembers that, and `MiningReserve` no longer sends the owner of a worn iron pick home with the stone, sticks and boards for the next pick in the pack.
- Somebody underground does not wait for company in the first 200 ticks. A bot that has set up its bench on a stair goes back to that stair (`CaveAscent`), and waits while sand or gravel is still falling onto the next tread.
- Craters far below all homes are left alone. A trip for wood that starts in a tunnel comes back to the open air and not into the tunnel.

**Before and after.** `smokeNights -PnightsCrew=10 -PnightsTicks=48000`, ten players without any items. "Before" is `0c49620`, one run for each seed. "Now" is two runs for each seed.

| | Default seed | Seed 791 | Seed 100 | Together |
| --- | --- | --- | --- | --- |
| Samples without a job up to tick 3,600, of 60 | 28, now 2 and 2 | 27, now 0 and 4 | 15, now 3 and 2 | |
| Fifth bot with a weapon, tick | 7,015, now 3,325 and 3,725 | 4,235, now 1,330 and 1,715 | 4,095, now 1,880 and 1,860 | |
| First iron pickaxe, tick | 10,250, now 7,725 and 11,075 | 14,330, now 6,715 and 10,860 | 12,655, now 9,345 and 7,705 | |
| Bots that made a diamond pickaxe | 3, now 6 and 6 | 4, now 5 and 4 | 1, now 3 and 4 | 8, now 14 and 14 of 30 |
| Bots that made a diamond sword | 0, now 4 and 5 | 0, now 3 and 4 | 0, now 3 and 3 | 0, now 10 and 12 |
| Bots that made a diamond axe | 0, now 2 and 3 | 0, now 2 and 2 | 0, now 1 and 1 | 0, now 5 and 6 |
| Deaths | 1, now 0 and 1 | 1, now 0 and 1 | 2, now 2 and 2 | 4, now 2 and 4 |

Two runs of the same seed differ, so read the direction and not the size. With the tools but without the sharing rule the same three seeds gave 9 and 7 pickaxes in two rounds. The step to 14 comes from sharing. Athena, Artemis and Apollo made one without mining a diamond themselves.

Diamond armor comes later in exchange: one or two bots had a piece at the end of the second round, none in the first.

In the second round no house was built on seed 791, because of the grass described above. After that fix a third run there had its first house at tick 16,062 and began a second one, without a single blocked footing. It had five diamond pickaxes, one sword, one axe and two deaths. The other five runs finished their first house between tick 12,554 and 23,440.

**Still open**

- Deaths have not clearly gone down. Most are miners without armor or a shield who meet a skeleton in a cave, often with little health because they have nothing to eat and do not heal.
- A crew without a finished house has no shared chest, so nothing is shared until then.
- Miners stand beside the furnace while iron smelts, around 875 ticks each time. The way home from the diamonds takes about 4,800.
- In one earlier run of seed 100 a bot stood on a ledge at the head of a gravel gully for 23,000 ticks and never made a tool. The same ground rebuilt in the test world lets all eight bots out, so the cause is unknown. `event=hole_shut` now writes down what the bot saw on each side when it gave up.
- Builders at a house still wait long for the last few logs. That is the supply question from before and was not touched.
- `smokeCommons` fails, on `0c49620` in the same way. The crew does store its boards in the shared chest. The test looks for the chest in two fixed places, and the house now puts it in a third.

**Checks**

All 1,137 Java unit tests pass, and the full build. In disposable worlds, on the final code or on the code just before the grass fix, 88 server scenarios ran in one round: 85 passed. `smokeCommons` is the known case above. `orionFlood` and `creeper` failed while their ground was still loading beside two other servers. Both tests now wait for the ground and passed 9 of 9 and 3 of 3 times. After the grass fix 32 scenarios ran again, for building, digging, water and the shelters. `creeper` failed once more, before its test was changed, and `smokeForestry` stalled, as it does about once in nine runs, and then passed 4 of 4. `smokeBase` took 1,692 ticks and `smokeWilderness` on seed 1 took between 1,471 and 1,868 in seven of eight runs, 3,241 in the other. `smokeCoordination` passed alone on the machine with and without `-PawaitDesign=true`. An ordinary house order finished at tick 15,054 on the default seed and at 11,440 on 791. Deaths in fights: 0 of 880 in `smokeRangedDuels`, 3 of 888 in `smokeMeleeDuels`, where earlier runs had 1 to 3. The controller and the desktop app were not changed and not tested again.

## December 23 · Merge with 232282c

The tree, fight, hole, site and gear work now sits on top of the Astra houses, the shared supply roster, the long timber trips and the village, pyramid and treasure loot (`b64f722`, `232282c`). Nothing is installed or restarted. A running server keeps its old code until it is updated.

Four places needed a decision. Everything else took both sides unchanged.

- A bot stuck in a hole on a side trip (a pyramid, a buried chest, a scouting stop) now drops the side trip first and then climbs out. The way down into a pyramid and a treasure dig are not mistaken for a trap.
- Nobody steps on a stone pressure plate to get out of a hole.
- `BlockCut` accepts pyramid masonry and hay only for those two jobs, before the rules for trees and sites apply.
- Three decision notes had the same numbers on both sides. Whole trees, fights and holes are now 0041 to 0043.

Checks on the merged code, all in disposable worlds: 1,116 Java tests, the controller and desktop suites, the offline Astra bridge as an order and as the first automatic house, and every scenario from the last full check below together with the new ones for timber, desert and town houses, portal loot, pyramid, treasure and discovery. `smokeBase` took 1,671 ticks, `smokeWilderness` on seed 1 took 1,741 and 1,492. Deaths in fights stayed where they were: 1 of 888 in `smokeMeleeDuels`, 0 of 880 in `smokeRangedDuels`. An ordinary house order finished on both seeds, at tick 12,235 on the default one (9,085 before the merge, one run each) and at 12,043 on 791. The native host was not built here. Its code is the same as in `232282c`.

Two scenarios fail now and then, with the same messages on `232282c` alone:

- `smokeCoordination` counts on a machine that keeps up. Alone on the machine it passed 6 of 6, with and without `-PawaitDesign=true`. Beside two other servers it failed in 4 of 9 runs, and in 2 of 7 on `232282c`.
- `smokeVillage` loses the golem before the first hit. It failed in 4 of 14 runs, and in 2 of 14 on `232282c`. That is too few runs to tell the two apart.

**The opening of a new world.** `smokeNights`, ten empty players, one run each, first 24,000 ticks:

| | Before, without the roster | `232282c` alone | Merged |
| --- | --- | --- | --- |
| Bots without a job until tick 3,000 | 0 | 5 of 10 | 5 of 10 |
| Fifth bot with a weapon, default seed | 2,880 | 11,690 | 7,015 |
| The same, seed 791 | not measured alone | 9,540 | 4,235 |
| Deaths, default seed and 791 | 1 and not measured alone | 2 and 4 | 1 and 1 |

The roster sends two of ten on their own wood trips. The others apparently find no wood stock, food, stone or lookout to work on in a new world, and wait. That was meant to stop everybody from chasing the same shortage, and it does. It also costs the crew part of the early weapons. Single runs, so read the direction and not the size.

## December 23 · Fights and holes

Not installed on a running server. The decisions are in [ADR 0042](DECISIONS/0042-fights.md) and [ADR 0043](DECISIONS/0043-out-of-holes.md). Everything ran in disposable worlds. The arenas are flat or small, so the numbers say how a single fight or climb goes, not how long a crew of 25 lives.

**Fights.** Deaths out of fights, before and after:

| Benchmark | Before | After |
| --- | --- | --- |
| `smokeRangedDuels`, archers, pillagers and witches | 51 of 880 | 0, 0 and 1 of 880 |
| `smokeMeleeDuels`, solo and creepers | 44 of 888 | 0, 0, 3 and 1 of 888 |
| The same with spiders, brutes, slimes and other special mobs | 27 of 504 | 0 of 504 |
| Rough ground | 49 of 288 | 2 of 288 (3 to 5 in later runs) |
| Two to four workers against six and twelve mobs | 4 workers, 16 of 36 fights won | 0 workers, 28 of 36 won |
| A melee mob and a skeleton together | 56 of 256 | 14 of 256 |

The three deaths in one solo run were all bare hands against two spiders. That case has cost between none and three of 18 in every version since, so read the row as a few in a thousand, not as zero.

A fed worker without a weapon now takes on up to three weak mobs, whether they have hit it or not. It used to leave them.

`smokeTest` had failed since the merge of these fights. Two places in the new code counted a hit from before a stop, and following had gained patience behind every corner. Both are corrected in `859809c`. The defense step of the test now has a case of its own for each rule: an old hit is not answered after a resume, and a stopped worker does nothing to a husk beside it for 24 ticks.

**Out of holes.** `smokeHoles` puts workers with an ordinary job into small holes.

| Benchmark | Before | After |
| --- | --- | --- |
| Small holes on a flat world: got out and did the job | 9 of 188 | 227 to 231 of 234, median 93 ticks to get out |
| Natural hollows and cave pockets, seed 100 | 7 of 63 | 47 of 63, 46 of 60 and 44 of 60 |
| The same, seed 791 | not measured | 14 of 20 |
| Savanna wood orders, ticks spent stuck, seed 100 | 13,774 and 8,471 | 6,265 |
| The same, seed 791 | about the same | 6,225 |

**Building sites.** A builder no longer digs, fills or takes down scaffolding where that would shut somebody in, and whoever is shut in gets out by the same rules as anywhere else.

| Benchmark | Before | After |
| --- | --- | --- |
| `smokeSiteHoles`, 42 holes on and beside a plot | most never got out | all 42, in 19 to 264 ticks, about 500 for bare hands in rock |
| A guest shut in on somebody else's plot | never | 10 of 10 in 84 to 94 ticks, house exact |

In natural house orders the time spent shut in did not go down (265 ticks after against 60 before on seed 791, and 1,225 on the default seed, mostly miners below ground).

**Last check of everything together** (`1463941`, three servers at a time). The build with 1,091 unit tests passed. So did 37 of 38 smoke runs: `smokeTest` plain, distant and meal, `smokeBase` (1,682 ticks), `smokeWilderness` on seed 1 twice (1,599 and 2,293), `smokeCombat`, `smokeCombatLoad`, both duel benchmarks, all three hole benchmarks, `smokeOrdinaryOrder` on the default seed (181/181 at tick 9,085) and on 791 (12,743), `smokeSchematic` plain, near, wall and trees, `smokeSchematicResume`, `smokeHillHouse` plain, hollow and rock, `smokeCraters`, `smokeNavBench` (21 of 21), `smokeTreeRest`, `smokeTreeFelling` (40 of 40 acacias whole), `smokeTimberField` seed 100 (15 of 16 trees whole, one still being cut), `smokeDouse`, `smokeMining`, `smokeFoodTrip`, the window case and `smokeNights`. In that night run one of ten workers died and no house was finished within 24,000 ticks, as in 5 of the 18 runs below.

`smokeForestry` failed. Repeated, it passed 8 of 8 on the same code and 7 of 8 without the gear work. Both failures stop at the same place: Hermes gets two of three spruce logs and gives up with "drop not recovered". In both, and in only two of the 16 passing runs, Atlas had just come to pick up loose dirt beside that tree. The third log probably went into his pack. The test does not look there, so this is not confirmed.

**Gear and nights.** `smokeNights` lets ten empty players live 24,000 ticks in a natural world with natural spawning. Three runs each on seeds 7028296076307901882, 791 and 100, the new fighting code on both sides:

| | Without the gear changes | With them |
| --- | --- | --- |
| First weapon in the crew, median tick | 3,575 | 940 |
| First iron pickaxe, median tick | 10,475 | 8,205 |
| First shield held, median tick | 11,868 | 8,270 (could be chance) |
| Deaths in nine runs | 10 | 9 |
| First house finished | 6 of 9 | 7 of 9 |

So crews arm themselves sooner, but neither deaths nor houses changed measurably. A worker with bare hands stops after three logs to make an axe. A crew that cannot level its site gives it up and looks for another. The code before leveled one such site for the rest of a run (88 of 151 cuts on seed 100). Walls can go on over the top of a window and behind tall grass. An errand for shields, rules for the night, for feeding and for relieving wounded builders brought nothing measurable and were taken out again.

**Two faults the combined tests found in the tree work.** `761ceb0`: a worker who came down onto the bare end of a trunk seven blocks up took it for the ground and stood there. One shelter on seed 1 took 5,776 ticks for that reason. Four runs since took 1,767 to 2,326. The other is a crew tidying a felled tree. It left limbs hanging in 4 of 17 runs of `smokeSchematic -PschematicHands=trees`, and one version of the code cut a beam with boards on it in 4 of 14. Limbs out of view from the cut were never looked for again, and a beam seen from one side looked like a limb. The crew now looks again as it moves about, wants to see both ends of a level log, and tries once more for what is left when the floor is done. 20 of 20 runs passed.

Not solved:

- Somebody with an empty pack who stands on another crew's ground plan can still be held there. The Studio cottage on seed 791 stays unfinished within the time of the test (109 of 2,227), because about 2,400 natural blocks stand where the house goes.
- Shields. In 25 night runs single skeletons killed 8 of 92 fighters without a shield and none of 58 with one. Most crews still get one late.
- After dark a respawned player walks back to the site without gear, and one died four more times to the same zombies. A witch killed three wounded builders in a row. Two miners drowned while trying to surface.
- `smokeCombat` fails now and then because a log of Atlas's chopping job lies in Apollo's pack. It did before.
- Water hidden in the walls floods the hole in all six `seep` cases, and one worker drowned. The pocket under a lake fails in about half of its cases.
- About a quarter of the natural places stay closed for the whole four minutes of the benchmark.
- `orionFlood`, `fieldCellar`, `hadesBank` and `artemisBank` fail now and then or always. They did before.
- Bare hands against armored mobs, a skeleton behind a zombie, and a creeper inside a crowd of twelve remain dangerous. Endermen were hardly fought at all.

## December 22 · Whole trees

Three parallel changes, merged locally on top of `c00f44d`. Workers now cut a tree to its last log even when their order is full, remember trees they had to leave, and go back to finish them. Site clearing and climbing down follow the same rules. [ADR 0041](DECISIONS/0041-whole-trees.md) has the decision. Everything below ran in disposable worlds.

The measure is the share of touched trees that still had logs standing at the end of the run.

| Scenario | Before (`68c3f61`) | After |
| --- | --- | --- |
| Savanna, wood orders only, seeds 100 and 791 | 20–28% | 0 of 20 and 0 of 34 |
| Savanna, ordinary life with homes, seed 791 | 2 of 54 and 10 of 38 | 9 of 62, 1 of 43 and 0 of 42 |
| Savanna, ordinary life with homes, seed 100 | 30%, 48% and 18 of 39 | 2 of 22, 8 of 39 and 5 of 40 |
| Savanna, one ordinary house, seed 791 | 16% | 1 of 37, house 181/181 at tick 11,774 |
| Generated trees one at a time, 12 kinds | | 95 of 96 complete at the first visit |

The last number in the seed 100 and 791 rows is from the final code. Of the five left at seed 100, one was begun by a worker and is on the list, one is the post of a village house that rightly stands, and three lost logs without a worker nearby, probably to fire. In the second seed 100 run seven of the eight were posts of village houses under a wild crown, partly cut. The old code cut those as well. Workers now recognize them:

| `smokeTreeFelling`, 16 trees per kind beside village houses | House logs taken before | After |
| --- | --- | --- |
| Acacia, seed 1 / seed 2 | 12 / not measured | 1 / 1, from a flower bed |
| Spruce, seed 2 | 24 with the first version of the rule | 0 |
| Oak and birch | 0 (oak) | 0 |

Beside loose posts and beams (`-PtreeTrap=carpentry`) 28 of 40 acacias came down whole and 19 of 223 trap logs were taken, the same as before the rule. A bare post without a roof under a crown still looks like a tree.

Other checks on the merged code: 1,021 server unit tests, `smokeTest` (413 and 1,734 ticks), `smokeBase` (1,678), `smokeWilderness` seed 1 (1,585), `smokeOrdinaryOrder` (181/181 at tick 12,438, after dusk), `smokeSchematic` plain, near, rim, wall, trees, pillar, recovery and landing, `smokeSchematicGather`, `smokeSchematicResume`, `smokeDouse`, `smokeOneSeed`, `smokeForestry` with stairs and horizon, and `smokeMining` passed.

Not solved:

- Mangroves are mostly left standing. Some giant pines, giant jungle trees and red poplars keep a few logs.
- A new Studio site can still call a worker away from a tree. It goes on the list and depends on somebody being idle in daylight.
- The Studio cottage at seed 791 stops near 2% before and after this change (51 and 55 of 2,227), with builders shut in a pit on the site.
- A crew of 25, and trees inside spawn protection, were not tried.

## December 22 · Shared supply work, landmark searches and deeper treasure

The first 25-resident desert check exposed a gap. A sandstone survey suppressed every independent timber scout before the builders had sent anyone for wood. The scheduler now accounts for actual crew searches and carried reserves. It redirects duplicate timber proposals to nearby exchanges, credited stock, food, stone or surveys where possible. [ADR 0040](DECISIONS/0040-shared-supply-work.md) also covers landmark investigations and shoreline recovery.

The Java build and smoke compilation passed. **998 tests passed, one skipped.** All 15 policy tests in the six focused classes passed. Ten [disposable server runs](TESTING.md#timber-expeditions-and-structure-loot) passed across nine scenarios. No external AI, live saves or live changes were involved.

| Scenario | Observed results |
|---|---|
| 25 residents, treeless flat desert at normal speed | With a sandstone survey, two simultaneous independent wood jobs and up to three other surveyors. While waiting for a design grant, four wood jobs and up to three surveyors. Timber and support overlapped for 445 and 426 ticks respectively. Both runs started empty, preserved a manual order, verified a separate two-log handoff from a stocked pair, then released all jobs on stop. |
| Ruined portal and exposed supply | At a requested 80 TPS, ignored plain obsidian, investigated after seeing netherrack, walked around the frame 38 blocks away and then followed a visible report 40 blocks away. Both chests emptied in 510 work ticks total. The separate portal detour preserved private storage, one free slot and the original job. |
| Pyramid and village | At a requested 80 TPS the pyramid worker recognized both facade cues, emptied four chests and returned at full health in 769 work ticks with the plate and TNT intact. The village run produced three bread and four iron, preserving the private chest. |
| Shoreline | Seven cases in 635 work ticks at a requested 80 TPS. Three Hearts of the Sea across shallow dry, three-layer dry and shallow submerged digs. A deep miss used four inventory blocks to restore the shaft and side step. The wet miss retained water and the protected boundary stayed intact. |
| Timber and shelter regressions | At a requested 100 TPS, four logs returned from 424 blocks away in 4,522 work ticks. A second trip turned back after 24 blocks when food dropped to 12. The three empty residents completed 32/32 placements with a torch in the flat shelter check and 31/31 without lighting on generated seed 1, both before nightfall. |

The desert tests measure early task assignment. The handoff uses an isolated stocked pair. Sustained supply, naturally finding a structure and delivering distant timber to a waiting house in a generated desert remain open.

## December 22 · Timber beyond the local search and structure loot

The running desert settlement showed the Rustic house in supply at 0/181, with repeated short timber searches. The updated search escalates after repeated misses, shares observed leads and budgets the return walk. Legacy projects can send a volunteer for even one missing post or release a builder when local supply fails. Healthy independent scouts can stop for supplies and resume the same route. See [ADR 0039](DECISIONS/0039-timber-and-structure-scouts.md).

Java build and smoke compilation passed with **990 tests passed, one skipped**. The seven focused tests also passed. All server measurements below came from [disposable worlds](TESTING.md#timber-expeditions-and-structure-loot).

- Iris started empty after six simulated misses, reached a tree 424 blocks away and returned with four oak logs and 20 food in 4,518 work ticks at a requested 100 TPS. With food lowered to 12 after 24 blocks on another trip, Iris turned back and kept the logs. That trip took 260 ticks.
- At a requested 80 TPS the ruined portal probe took 203 ticks across two visits. The scout waited for a clear view, ignored private storage, returned to its route and reserved the final inventory slot on the second visit. The shore probe refilled a miss and obtained the Heart of the Sea in 86 ticks.
- A first pyramid run escaped but immediately proposed another visit. Ignoring the reverse sighting of the same lintel fixed that. A vanilla pyramid on a raised platform took 794 ticks with a stone pickaxe at a requested 80 TPS. Four chests emptied, the pressure plate and all nine TNT remained intact, and the agent returned at 20 health without rebooking the site.
- The village regression initially failed after the golem wandered out of reach. A worker can now retry from a new position after safely recovering the pillar before any hit. The next run passed in 552 ticks with three loaves, four iron and full health. The frequency of wandering failures is unknown.
- Three empty workers completed the 33-block shelter in 1,632 work ticks. At normal speed on generated seed 1, Atlas spawned at (164.5, 70, 166.5) and the crew completed the enclosed, lit shelter at (168, 70, 155) in 2,100 work ticks before nightfall.

The tree and shoreline were arranged for testing. Natural discovery rates, rough-terrain travel and delivery to a running desert house remain unmeasured. No deployment or change to the running world occurred.

## December 22 · Astra authors new houses

The founding survey previously sent one rustic option and asked for a vote. [ADR 0038](DECISIONS/0038-astra-house-drawings.md) replaces that path with explicit, bounded block drawings for founding, growth, orders and previews. Automatic houses send a relative survey, gatherable materials and crew stock. Unsupported or over-budget plans defer. Studio uses the connected account with or without a running world and can attach a measured plot. Automatic houses wait for the design grant on ordinary launches. Existing orders and imports retain their geometry.

Java build and smoke compilation passed with 983 tests passing and one skipped. Controller passed 109 and desktop passed 197 including their type checks. The desktop production build passed with a bundle-size warning.

The [disposable drawing tests](TESTING.md#astra-house-drawings) used three supplied survival players in flat worlds and no real provider. Direct export and reopen finished in 798 work ticks. The order through the authenticated bridge took 744 work ticks, 789 scenario ticks. The unprompted civilization crew took 849 work ticks, 900 scenario ticks. Each bridge run required one simulated GPT-6.3 Astra request and 97 paid clicks, checked all 97 occupied and 53 air cells, and removed temporary blocks. The separate historical empty-inventory shelter passed in 1,644 work ticks and generated seed 1 finished by tick 2,100. Those runs exercise the offline survival builders.

Next measure real Astra acceptance, actual material collection, time to shelter and expansion across varied terrain. The supplied fixture cannot establish any of those rates.

## December 22 · Village food, loot and iron

Balanced Civilization residents can collect visible [village supplies](FISHING_AND_DEFENSE.md#village-supplies) between jobs. They share recent sightings and reserve a bale, chest or golem before acting. The golem hunt uses physical jumps, three carried blocks and charged axe attacks. Switching off combat cancels it. Hay conversion is an internal recipe. No new model command or general permission to fight neutral mobs was added.

The final [disposable village test](TESTING.md#december-22--village-supplies-and-server-settings) took 539 work ticks at a target of 80 TPS. Atlas made three loaves, recovered ten stacks from a village toolsmith chest, left a private chest alone, defeated a golem in twelve axe hits, dismantled the pillar and collected four iron at 20 health. An earlier run exposed a weak first hit after switching items. The worker now waits for the weapon attributes to update. The test also checks cancellation and refuses named and player-created golems.

The Java build and smoke compilation passed with 978 tests passed and one skipped. The native suite passed 56 with five ignored. Combat passed in 3,484 ticks, the lit empty-inventory shelter in 1,670, and generated seed 1 at normal speed in 2,058. The latter verified an unlit enclosure at (159, 71, 153) before nightfall. No model or live world participated.

The normal launch now allows a 4 GiB heap. Desktop and server creation defaults agree on ten view chunks. The current installation's view setting was changed from six to ten. A Gradle configuration check confirmed those settings, simulation distance five and a separate 2 GiB fixture heap. The running game has not restarted.

## December 22 · Building with local sand

The desert crew's first review offered timber designs. The site report described ground height and the surveyor's inventory but omitted nearby material counts. New automatic plans and plain house requests use observed surfaces around the crew or requested site. [Astra receives the counts and available wall material](DECISIONS/0037-astra-studio.md). With plentiful sand and few trees, it can choose a flat sandstone roof or a raised parapet. The crew can also use red sand. Two scouts can search different directions for logs while masons gather sand, craft four into one sandstone and share verified deliveries. Locked designs and existing receipts stay intact.

In a fresh world generated from seed 709948640653146752 with normal difficulty, spawn protection and empty inventories, the initial automatic run stalled at 10/96 while gathering near a flooded bank. Sand trips now stay near the height of the yard and confirmed supply work counts toward crew progress. In the repeat, 71 of 72 sampled columns showed sand. Two scouts left in opposite directions and one delivered three oak logs. With 25 residents the first placement came at work tick 6,809 and all 96 were verified at 13,342, after dusk. The ten-resident plain order on a separate world finished at 11,019, before nightfall. Both houses lacked lighting. The requested rate was 100 ticks/s. These are single runs with local fallback and no live save data.

The [desert fixture](TESTING.md#astra-designs) verified 95 sandstone and a birch door with six empty packs and two scouts at 7,235 and 6,961 work ticks. The final run verified a three-log handoff and two deliveries of 11 sandstone each. The shelter, generated seed 1, two-house town and shared timber checks passed. The Java build and smoke compilation passed with 977 tests passed and one skipped. All 108 controller tests passed with simulated provider responses. No live design, restart or replacement order was issued.

## December 22 · Astra house design and a fresh world

The owner approved pushing the replacement-builder and tall-grass fixes, another reset and restart. Remote main reached `c00f44d`. The local server, controller and dashboard then received [Astra design changes](DECISIONS/0037-astra-studio.md). The dashboard discovers existing profiles and remembers the selected account. Design-only launches cover all 25 slots without an Olympus count limit. Provider limits remain. Standalone Studio uses one validated draft per click through a temporary in-memory controller.

The Java build and smoke compilation passed with 974 tests passed and one skipped. The controller passed 107 tests, the desktop passed 195, and the native host passed 56 with five ignored. Both desktop builds succeeded. [Astra regression checks](TESTING.md#astra-designs) used simulated provider responses. The three-resident shelter passed at 1,678 ticks and the normal-speed seed 1 shelter at 1,625. The stocked town run at a requested 100 ticks/s verified 309 and 181 placements at tick 7,845. All three disposable runs used no external model.

On the approved restart the previous world went to the Windows Recycle Bin without creating a backup. The stopped dashboard offered Astra in Studio. No live draft was submitted there. The normal start dialog selected the saved profile, the running mod matched the tested jar, and all 25 residents joined in civilization mode with combat enabled. At 10:10 Eastern the first automatic house received one successful Astra response. The server accepted the rustic style on the measured plot. At 10:13 the crew was gathering supplies at 0/181. The exported map contained no log or leaf pixels in 286 observed tiles. This confirms live design routing and leaves desert timber acquisition open.

## December 22 · Replacement builders and grass blocking posts

The owner approved the merged release through `04c2d61` and a single fresh world without a backup. Main was pushed and the server, controller and desktop were updated together. All 25 numbered residents joined. No earlier order was recreated. Later read-only checks found the new Japanese house at 29/181. A post failed with no accessible support where the observed surface showed tall grass. Replacement workers then repeatedly hit a null supply kit in `BaseProject.Worker.buildShift`. These observations are from the merged release.

The follow-up retires a departing builder's kit, retains the slot's assignments and checks existing receipts before outfitting a replacement. A project carpenter blocked by double grass can now cut the visible tuft hiding a vertical post's support and aim again. Both halves must be inside the work site and pass the normal protection and claim checks.

Disposable measurements on JDK 25, with no external model, are recorded below. The two interruption runs used ten empty-handed residents on seed 7028296076307901882 at a requested 100 ticks/s. See [ordinary play](TESTING.md#december-22--houses-in-ordinary-play) for the flags.

| Scenario | Observation |
| --- | --- |
| Call one builder away at 45% | Poseidon returned at 82/181. All 181 verified by tick 9,553. |
| Require another resident at 45% | Demeter replaced Apollo, gathered timber, fought a skeleton and replenished a missing log at 166. All 181 verified by tick 19,765, after dusk without lighting. |
| Double grass and litter | The initial four-position double-grass control timed out at 82/359. With the fix the crew finished 359/359. The old litter check expected ground-level logs where Tide now uses a stone course. Both final probes check those four stone bases and their vertical logs plus four ground-level posts. Both passed at 359/359 and preserved unrelated cover. |
| Shelter checks during the handoff fix | Three residents built 33 blocks from empty inventories in 1,638 work ticks. Normal-speed seed 1 finished lit before nightfall in 2,400 work ticks. |

## December 22 · Ordinary houses, Nether travel and chat merged with crew movement

Local merge `3a96a18` joins `870e22b` and `d11a805`. The merge keeps the lower-tread visibility check and soul sand handling. Schematic workers retain ground repairs and wall escape, and forward dimension changes to the quartz trip. `SupplyPortal` serves quartz deliveries. Ordinary journeys use `NetherPortal`. The numbered roster decision moved to [ADR 0036](DECISIONS/0036-numbered-roster.md).

JDK 25 build and smoke compilation passed with 973 tests passed and one skipped. On Node 24, the controller passed 105 tests and desktop passed 194, including their TypeScript checks. Server measurements used disposable worlds.

| Check | Merged result |
| --- | --- |
| `smokeTest` | Both phases passed in 413 and 1,731 ticks. |
| `smokeBase` | Three residents started empty and built 33 blocks in 1,643 work ticks. |
| `smokeWilderness`, seed 1 | At normal speed the crew built a lit shelter before nightfall in 1,900 work ticks. |
| `smokeOrdinaryOrder`, seed 7028296076307901882 | Ten empty starters at 100 target TPS. The probe first saw a placement at tick 5,592 and verified 181/181 at tick 10,843. The Tide house finished without lighting before nightfall. |
| `smokeSchematic`, quartz kit | The worker mined four quartz, returned, crafted and placed one block in 1,331 work ticks. |
| `smokeNavBench`, strict | All 21 routes finished with zero damage. Summed travel was 3,626 ticks with 74 restarts. |

This single ordinary order does not establish large Studio completion or Nether reliability from an empty start. The prior five-builder Oakbrook House 2 test stalled at 1,104/1,580. That count came from a disposable run. Verify the running order separately. The intermittent combat failures, quartz shores and Orion flood cases remain open.

## December 22 · Movement around walls, through traffic and onto foundations

Three parallel workstreams covered route search, steering and construction travel. A tight goal one block away gets its tread checked first. A visible far edge can reveal a full step down when the current tread hides its centre. Failed jumps count on the ground, and two misses from the same spot prompt an approach from another side. A walker can continue along an observed wall to see past its corner. Head-on walkers pass on the right only with visible, clear footing and room for the body. Builders recheck the next step and the crew's chosen stances, stop to place from reach and can replan once when a step changes.

On the [strict navigation benchmark](TESTING.md#check-navigation-benchmark) at 100 target TPS, the same 18 legs before and after took **3,656 → 3,134 summed agent ticks** (14.3% fewer), 426 → 297 idle ticks and 120 → 57 restarts. No damage. These are individual travel times added together, including simultaneous walkers. The four-way crossing went from 146/146/167/146 ticks to 86 each, the corridor from 133 each to 74 each and the wall from 317 to 177. The pocket took two more ticks (379 → 381). The 110-block route stayed at 444. The earlier one-step passing trial blocked all four walkers and the one-step wall bias added 32 ticks on the long route. Both were revised before the final run.

All 21 legs including the new cases passed in 3,376 summed ticks with zero damage. The tight correction that previously failed took six ticks, the recessed stairs took 67 versus 78 and the wall added mid-walk took 169 versus 168. Other disposable checks passed for the gully, steep bank and shared underground exit (191 ticks). The three empty starters built the 33-block base in 1,658 work ticks. On normal-speed generated seed 1, Atlas, Athena and Hermes started at (153, 73, 170), (168, 70, 153) and (153, 70, 164). They finished a lit shelter at (167, 70, 157) before nightfall in 3,000 work ticks.

A 6,000-tick hall trial stalled at 209 placements with the workers outside a two-high foundation. In the isolated closed-rim reproduction, the previous approach made zero floor clicks in 2,400 ticks. An early fix removed the step too soon and a later one finished the floor but missed four existing wall blocks. Workers now try a known approach first, can pay for one shared step to a verified landing, keep it until cleanup and look at covered edge blocks from outside. The single worker finished all 113 cells (64 existing, 49 paid) in 686 and 309 ticks with one dirt use and no leftover step in each run.

In the final three-worker checks the supplied house matched 243/243 in 2,178 work ticks and the empty-handed hut finished 82 exact plus one tolerated placement in 3,466. The high landing finished 50/50 in 728 ticks, with 14 dirt uses and a delay waiting for supports. The solo pads finished 40/40 in 324 ticks with one crossing and no scaffold. The interrupted six-worker build backfilled the missing worker, preserved eight placements and debited 72 planks. The save and resume run rechecked 102 existing cells and finished 246/246. These disposable checks used the existing fixture kits and tick rates. The 35 × 35 hall with three workers and refills reached 2,970/9,090 after 6,000 work ticks, with no sealed gaps. Earlier runs before the movement changes reached 3,091 and 3,989. Overall hall throughput remains variable and a speed gain there is unproven.

JDK 25 build and smoke compilation passed with 891 unit tests passing and one skipped. All server scenarios ran in disposable copies. Next measure the upper courses and support cleanup, including any wait after the last reachable click, and repeat traffic on a larger crew.

## December 22 · Faster survival schematics

Three parallel changes addressed placement, scaffolding and supply. Builders scan relative positions in nearest-first order, confirm a paid placement on the following tick and can then spend that tick on the next click. They check for remaining work above a paid pillar before descending. The crew can craft from a pack or reachable table, reserve whole batches, give an equipped teammate first chance at a timber cut and take a second, visible nearby tree while one scout is out. A visible furnace top can save a trip for a replacement when a low plant hides its center.

Disposable JDK 25 server measurements compared the working tree before this pass to the matching revised paths. These are work ticks at accelerated target rates of 200 for small builds and 400 for the hall. They do not predict live elapsed time.

| Scenario | Before | After |
|---|---|---|
| Three workers, supplied mixed house, 243 exact | 4,010 / 3,774 / 4,075, median 4,010 | 1,668 / 2,293 / 3,278, median 2,293 (43% fewer ticks) |
| Three workers, forest hut, bread but no building materials, 82 exact and one allowed state variation | 3,720 / 3,840 / 4,872, median 3,840 | 3,543 / 3,870 / 3,427, median 3,543 (8% fewer ticks) |
| Solo 3 × 11 wall, all 33 exact and cleaned up | 2,117 ticks and 50 dirt uses | 348 ticks and 9 dirt uses, repeated |
| Solo pack, 20 exact from a log and 16 diorite | 193 ticks | 110–136 ticks, no trip |
| Three workers, 35 × 35 hall with refills, 6,000 work ticks | 1,632 of 9,090 verified | 3,091 and 3,989 verified in two runs, no sealed foundation holes |

Early speed changes missed the short repair window, trapped a worker beneath a slab, let builders cover missing foundation cells and took 4,276 ticks at the forest hut median. A later hut trial stalled at 74/83 when a worker overlapped a proposed workbench by a fraction of a block. The builder now excludes its own bounding box. The final three hut runs had no unconfirmed placements. The two-worker pocket fixture also exposed each builder aiming through the other. Both escaped with one paid click by looking straight down. A volunteer repaired the test hole after the first placement, resumed under the same assignment and paid for 81 placements in the 243-target build.

The Java build, smoke compilation and 877 unit tests passed with one skipped. Isolated checks passed for the local pads, high landing, pillar, shared escape, crafting, harvest, repair and return, parallel project recovery, save and resume, geometry and creeper repairs. The three-agent empty start completed 32/32 with lighting and the normal-speed seed 1 start completed 31/31 without lighting before nightfall. No deployment or live-world change. Full hall completion and larger crew scaling remain unmeasured.


## December 22 · Local construction, terrain and 25 bot slots

The earlier scheduler weighted height, build order and crew lanes enough to send a worker across the site with usable blocks still nearby. Builders now look for a legal paid click within reach first, recheck their approach and stop climbing when a face becomes reachable. A failed click from one stance can be retried from another. Ground workers can step out of visible wall pockets with spare material. Nearby Civilization builders can take a blast repair between jobs and return to construction. The earlier idle-only opportunity could disappear when most residents were on a crew.

On a disposable server a worker paid for all 20 nearby cobblestones before crossing to the second pad 24 blocks away, made all 40 placements in 452 work ticks, cleared grass and short grass from two planned air cells and used no scaffold. Earlier attempts stalled at 20 or left the first pad too soon. Three workers completed all 243 mixed house placements in 3,028 work ticks with a paid repair and simulated retreat during the job. Four real creepers in the separate crater test left three tracked craters with all 63 walkable columns restored and no voids. See [testing](TESTING.md) for conditions.

New Studio plots leave unplanted yard cells open, break up straight verges and can fit around known slopes and water. Attached map briefs can include a relative surface grid. The local composer reserves real blocks and clearance for requested portal frames, enchanting libraries and storage. See [schematics](SCHEMATICS.md). No external model was called. The saved Juniperwick export had 405 bottom-layer grass blocks. An offline copy replaces 376 lawn blocks and 16 short grass plants with air while retaining supports for flowers, leaves and fencing. Its other cells match by server import. The original project and world are unchanged.

Default aliases run from bot1 to bot25. Permanent slot keys and UUIDs preserve the first 15 identities. A disposable server admitted 25 distinct empty profiles. A separate managed launch verified memory for 25 slots, three joins, a private design during follow, priority changes, emergency stop and backup. Sustained 25-worker throughput is still unmeasured. New installs allow 30 total players. Existing server limits and custom aliases persist.

## December 22 · Merged with 9bcc7a8: ordered houses get built

The work below (chat, Nether, portals beside houses, houses in ordinary play) is merged with main at 9bcc7a8. Main's crews with vacancies replace this branch's own crew takeover, so `HouseDuty` and `SetAside` are gone. Everything was measured in throwaway worlds in a Linux cloud container (4 cores, JDK 25), one run per case unless stated. No model, no player's world and no live client was involved.

**An ordered house, before and after.** Ten residents with empty packs at the natural spawn, nothing supplied, "build a house near me" as the only order (`smokeOrdinaryOrder`). 20 ticks are one second of play.

| World | 9bcc7a8 unchanged | Merged |
|---|---|---|
| Seed 7028296076307901882, at the spawn | 0/181 after 48,000 ticks | 181/181 at 9,165 |
| The same seed, in the valley at 66, −24 | 0/181 after 48,000 ticks | 181/181 at 11,602, moved 107 blocks to −25, 91, 45 |
| Seed 8675309 | 0/309 after 48,000 ticks | 181/181 at 10,039 |
| Seed 1 | not run | 181/181 at 7,860 |

On 9bcc7a8 two crews chose the same ground, and two builders failed with "Another construction project occupies this footprint". In the valley every builder in turn failed on the same walk. [ADR 0035](DECISIONS/0035-houses-that-keep-going.md) has what changed.

**A house nobody orders** (`smokeOrdinaryHouse`): 315/315 at 16,077 ticks on seed 7028… (9bcc7a8 also finishes this one: 310/310 at 15,892) and 303/303 at 12,838 on seed 8675309. **After a restart** (`smokeOrdinaryReturn`) the crew took the half-built house up again by itself, 159/315 before and 315/315 after.

**Not fixed here.** Oakbrook House 2 in the live world is a Studio design of 1,580 blocks. The stall main reports at 1,104 of 1,580 was not reproduced or looked at. No run here used that design or the owner's save.

**Also passed on the merged code:** 954 server unit tests; houses on a hill, interrupted, graded and resupplied (240, 242–244); the house portal (248, portal five blocks from the wall); schematic resume (96) and two sites at once (93, `parallel`); quartz trips `cast`, `gate`, `slate` and `kit`; base (4), three-agent shelter (1, 2), seed 1 shelter (12); portal trips on four grounds (57); the built portal, also pushed off course and with deep lava (180); flat Nether trip (182); escapes with the new trunk case (183, 3,420 ticks); lava face, cover, retreat, combat; meals; swimming; floods. `smokeEnterEnd` passed 3 of 3 (it was 3 of 5) and `smokeBlazeRods` 2 of 3. The one that failed had lost its last step home because the shield was still up; the two passes came after that fix.

**Two scenarios fail on 9bcc7a8 as well.** `smokeSchematic -PquartzTrip=shores` ends with "Repeated the Nether survey", because the first trip brought back three of four blackstone. `smokeLoadedReturn -PshaftReturn=orionFlood` passed 1 of 4 on 9bcc7a8 and 3 of 6 on the merged code, on a loaded machine.

**The whole Nether trip on the merged code** (`smokeNetherSearch -PnetherWild=true`): one agent at a natural spawn with an iron pickaxe, 3 diamonds, 4 iron ingots, wood, stone, bread, iron armor, shield and sword. It has to make the portal, enter the Nether and come home within 120,000 ticks, which is 100 minutes of play.

| Worlds | There and back | What stopped the rest |
|---|---|---|
| Eight never used before: 105 to 112 | 4 of 8 (105, 106, 107, 108) | 109 killed by a creeper after 70 seconds. 110 found no usable lava and wore out its pickaxe. 111 had 5 obsidian when time ran out. 112 stuck on a clump of leaves high in a tree. |
| Nine used before: 11, 22, 33, 44, 55, 66, 77, 88, 99 | 5 of 9 (11, 44, 55, 88, 99) | 22 stood in its lit portal when a mob cancelled the job. 33 carried ten obsidian through caves and found no way up. 66 had ten and 77 one when time ran out. |

So **9 of 17, about half**. This is one run per world, and luck with lava and mobs decides much of it. The causes in 22 and 33 were fixed after this round.

A short last round after those two fixes: 33 came home in its rerun, and 22 died (see below). Four more worlds never used before gave 2 of 4: 114 and 116 made it, 113 had no way off a snowy patch ringed by ice, which agents do not walk on, and 115 had ten obsidian when time ran out. Over all twelve fresh worlds that is **6 of 12**.

The time limit belongs to the test. In a game the agent goes on until three searches for lava have come back short or its diamond pickaxe is nearly gone, and then says so in chat.

World 22 was killed at Y 41 by a skeleton it could not reach. An arrow in the air was enough to take the controls away from the search for cover, and with no shield and no room to step aside nothing else was done with them. The two answers swapped about every tick, 323 times, and the agent stood still. Now an arrow it cannot answer leaves the controls with the cover search. `smokeCombat -PswarmDefense=bridge` repeats it on a one-block bridge: 3 of 3 with the change, lowest health 10.5 to 12.4, and 1 of 3 without it, lowest 6.6 to 8.0. World 22 succeeded in an earlier round but in none of these three runs: on the final code the agent took another way, got stuck on a mountain top at Y 138 and gave up.

`smokeCombat` itself is not steady, on main either: 3 of 17 runs failed on `9bcc7a8` and 8 of 35 on this code. Most failures are a third fighter joining one mob, or a worker's chopping job failing, and both also happen on main. In 2 of the 35 the creeper following a wounded worker was gone before the worker had dealt with it, which did not happen in the 17 runs on main. That is too few to tell chance from a change; the check now says why the creeper is gone.

Three faults were found on the way. The miner sometimes dug one block too low, level with the lava, and passed lava it could not use. It refused the terracotta that badlands are made of. And a portal site across water was tried again and again instead of dropped. An archer nobody can reach is now left behind before the shield breaks (4 of 4 in `smokeCombat -PswarmDefense=standoff`).

**Last round on the final code**, each once and all passed: `smokeTest`, `smokeBase` (1,695), `smokeWilderness` seed 1 (1,693), `smokeCombat` (4,074; see above) with `standoff`, `smokeNetherSearch` flat (48,243), `netherMesa` (1,232) and `netherGuest` (432), `smokeLavaFace` (916), `smokePortal` (285), `smokeNetherPortal` (2,859), `smokeHousePortal` (3,714), `smokeEnterEnd` (1,349), `smokeBlazeRods` (4,821), the ordered house in the valley (181/181, 13,941) and `smokeStudioNear` (258/258, 5,198). Unit tests: 954 server, 104 controller, 189 desktop.

Rounds before this one are not comparable. Their test worlds had a protected layer near the spawn, at Y -55 and for a while at Y -20, that kept the miner away from the lava below it. That includes the 4 of 6 further down.

## December 22 · Chat, the Nether from ordinary play, and portals beside houses

Developed and measured on 7653045, before the merge with 9bcc7a8, in a Linux cloud container (4 cores, JDK 25, Node 24.24.0). The owner accepted Minecraft's EULA for that container, so this now ran in disposable worlds. No model, no player's world and no live client was involved.

- Chat. "give me diamond armor", other sets and short lists ("16 torches and a bed") become one order with one reply per item. When no model answers, agents reply from their own state instead of the fixed "I can't answer that right now" line. This part has unit tests only.
- The Nether. `nether`, `nether_portal`, `blaze_rods` and `enter_end` now fetch what they lack: the kit, water and gravel on foot, and obsidian from the lava in deep caves. Portals the crew has seen are remembered per world. A follower uses the player's portal. An idle agent in the Nether walks home after a minute.
- Portals beside houses. "build a house with a nether portal" and "add a nether portal to the house" work in chat. The crew can also choose one with its own next house. The house is finished first.
- The crew's own late game. One fit agent at a time builds the first portal, then fetches rods and pearls and crafts eyes. The stronghold and the End still wait for a player.
- Everybody eats at 14 health instead of 8 while busy, walls off a tunnel with two stones when something comes that is too much to fight, and gets out of fire, floods, sand and lava edges in more cases.

**The whole trip, in natural worlds** (`smokeNetherSearch -PnetherWild=true`): one agent at a natural spawn, normal difficulty, nights and mobs on, with an iron pickaxe, 3 diamonds, 4 iron ingots, logs, cobble, bread, iron armor, shield and sword. It has to make the portal, enter the Nether and come home. Seeds 42, 7, 314159, 1, 2026 and 8675309, one run each per round:

| Round | Made it there and back | What stopped the rest |
|---|---|---|
| 1 | 1 of 6 | Two deaths underground, two found no way up out of a hollow, one could not get back through the portal |
| 2 | 1 of 6 | Two killed on the way, two had no room to set a crafting table underground, one wore out the diamond pickaxe |
| 3 | 3 of 6 | No way out of a slot underground, no room for the table, search given up after many interruptions |
| 4 | 3 of 6 | Burned beside lava, worn pickaxe, a slot in sandstone |
| 5 | 1 of 3 | Shot in the tunnel, killed at night with an old wound |
| 6 | 3 of 4 | Went home with nine of ten obsidian |
| 7 | 4 of 6 | Two with ten obsidian wandered underground, because a second mine had started inside the first. One of them was stopped by hand. |
| 8 | 1 of 2 | Only the two that failed in round 7. One found too little lava in 119,000 ticks. |

Rounds 5 and 6 were stopped early for newer code, so they count only finished runs. Most of these failures got a fix before the next round, so these six seeds are no fresh sample. Six other seeds are the fairer measure:

| Fresh seed | Result |
|---|---|
| 11 | There and back, 72,130 ticks |
| 44 | There and back, 24,661 ticks |
| 55 | There and back, 36,120 ticks |
| 66 | There and back, 96,535 ticks |
| 22 | Failed. Ten obsidian, then stuck against a terracotta hillside. Second try, with that fixed: stuck in a hollow on a mountain at the start. |
| 33 | Failed. Found no lava and wore out the pickaxe. Second try: killed by a warden after tunneling into the deep dark. |

So **4 of 6 fresh seeds worked at the first try**, and the two that failed also failed a second time. Trips that worked took 24,000 to 97,000 ticks: one to four Minecraft days, or 20 to 80 minutes at normal speed. This is one run per seed, and luck with lava and mobs decides much of it.

**Fixtures before the merge with 9bcc7a8**, one run each unless stated: house suites 240 (3,676 ticks), 241 (5,591), 242 (4,803), 243 (3,741), the house portal (then 244, now 248; 4,294) and an ordered house in ordinary play, 246 (18,508); three-agent shelter (1, 2), base (4), seed 1 shelter (12), portal trips (57, four landings), the built portal (180, also pushed off course and with deep lava), flat Nether trip (182), escapes (183), lava face (227), `smokeCover` and `smokeRetreat` passed. `smokeBlazeRods` passed 4 of 5 (the fifth came home with 2 of 7 rods and a worn shield). `smokeEnterEnd` passed **3 of 5**: twice silverfish pushed the agent into the lava under the portal room and it burned. `smokeCombat` lost to a creeper once in this round's runs. `smokeHillGrade` failed once because a finished builder stood in front of the crafting table; that is fixed. Its three other runs passed. `smokeStudioNear` needs a machine with nothing else running, because the vanilla watchdog stops it after 60 seconds behind.

Server unit tests: 813, 0 failed. Controller 102 of 102 and desktop 161 of 161, unchanged since. Decisions are in [ADR 0034](DECISIONS/0034-nether-from-ordinary-play.md).

## December 21 · Controller: Studio designs on local models and conflicting reports

Controller only, developed from 7653045 in a Linux cloud container. No gameplay Java, world, real model or live server was involved.

- Studio requests that left the panel or tile open needed 4,400–4,730 bytes with the starter materials in three measured samples, over the 4,096 of the `eco` and default `balanced` profiles. They returned the local design without reaching the model. A sample with both materials fixed already fit. `fitPalette` now shortens the guidance and then the menus. The same samples fit in 3,815–4,065 bytes, and 215 panels with 209 tiles fit both 4,096 and 8,192.
- A local `budget` refusal no longer counts as a model failure. Before, three oversized designs put ordinary chat on the same model into the 30-second cooldown.
- A repeated experience or outcome ID with different facts keeps the first report, logs `event=report_conflict` without its content and leaves the link open. Before, it closed the link and cancelled every pending request. Unknown proposals, malformed frames and all other errors still close it.

Node 24.24.0: controller 95 of 95 (five new tests, 90 before), desktop 161 of 161. Tests used simulated Ollama servers, in-memory databases and temporary folders. How well a real local model designs from the shorter guidance is unmeasured.

## December 21 · Astra before anyone joins

Studio filtered out every offline designer even when the launch granted Astra to all 15 slots. The live session had a ready controller, zero residents online and all 100 requests left. The server also rejected the private design request without a player. Studio now offers assigned slots before anyone joins and reports connection, pause, pending request and allowance issues separately. The controller verifies the console owner, model assignment and Studio brief. See [the design decision](DECISIONS/0024-studio-concepts.md).

The disposable Studio scenario returned a 13 × 20 castle concept with zero players, rejected offline chat, left Projects untouched, then completed the existing 359-placement Tide house with the original separate draft during construction. Four simulated responses were used. The controller passed 97 tests, the desktop passed 189, and Java passed 871 with one skipped. The staged desktop and controller builds succeeded. No live model call or server restart was part of this check.

## December 21 · Oakbrook staffing, supplies and upper floors

- The crew resumed the same live order with 508 matches. Three priority workers and six volunteers joined. The last observed save had **584 of 1,580** verified targets. The server and controller came back online at 23:19 Eastern. The last observation showed no residents joined after that restart.
- Available workers can fill vacancies independently, bring project stock from underground, use carried materials and prioritize ready recipes. Builders can free inventory space for food and share a new chest. A crew can follow another worker’s reported plant location during the session. The portal survey now checks visible water and lava away from the site.
- In disposable worlds, a volunteer helped finish a 243-target house. A two-floor test completed all 50 placements and removed the supports. A loaded miner climbed from Y51 to Y71 with 448 cobbled deepslate and 15 diamonds. The field test recovered two moss blocks while preserving the source and followed a spruce report 32 blocks off course. See [testing](TESTING.md) for the scenarios.
- **Unresolved.** A separate five-worker test with the same Oakbrook export and staged supplies failed at **1,104 of 1,580** after 8,000 ticks without a verified placement. Workers reported no reachable click while one returned from a clay trip. Test access to upper floors and check material accounting before relying on the smaller successes.
- The offline skill runner reads Studio’s harvest set from production source. Its self-test and baseline comparison passed. Of 55 planning scenarios, 54 passed and the existing `nav.deep_pocket` failure remains.
- The combined Java build passed 870 tests with one skipped. The three-agent empty-inventory shelter finished all 32 placements with a torch in 1,719 phase ticks in a disposable world.

## December 21 · Oakbrook construction and blocked returns

- The old Oakbrook House 2 receipt had 26 matches and zero paid clicks. One failed return after combat could end the whole commission. An owner can now stop or resume a saved schematic at its original coordinates. Staff vacancies are filled independently. Earlier paused receipts wait for a deliberate start. See [ADR 0033](DECISIONS/0033-parallel-construction.md).
- The dashboard saved all three dimensions at 22:28 Eastern. Build `DF53CBBF7A89` restored 15 agents in Civilization mode and automatically resumed Oakbrook with five assigned workers. The scan confirmed 374 matches at the same origin. It reached 430 verified targets with 379 prefilled. At 22:30:11 Daedalus completed a 31-step alternate ascent from Y26 following two failed attempts toward the old waypoint. He later resumed mining. Failed automatic approaches were being reassigned every few seconds, including to miners underground. A failed walk now has a 600-tick cooldown specific to the site and resident. Other workers can fill the slot.
- The final scheduler build `B3098467C7EE` started locally with the original world ID and seed. It automatically reopened the (53, 71, −52) receipt at 22:33:56 Eastern with 443 matches and five priority workers. At 22:34:37 the dashboard snapshot showed 455/1,580. Comparing the saved receipt with the original file confirmed all four formerly blocked polished diorite cells at X58–59, Y71, Z−42 to −41. Apollo replaced Athena after a failed walk. The house remains unfinished. Temporary scaffolds for actual upper-story clicks are still expected.
- The final shared Gradle build passed 863 tests with one skipped. The final crew recovery run finished both floors, spending 72 planks and zero cobblestone, with 35 existing cells on resume. Both shelter tests passed before the final change to assignment retries. The full Oakbrook supply chain and sustained survival remain open measurements.
- The actual 1,580-target plan previously marked 585 placements as needing supplies. The updated material planner finds survival routes for all 1,580. A staged trial mined 45 deepslate before its first installation. Separate probes harvested seven inputs, crafted seven furnishings, completed portal trips for quartz, blackstone and crimson stems, and stored surplus cobblestone from a full pack. Discovery of every resource in one world remains unverified. Grass must really spread or be harvested with Silk Touch.
- Demeter had polished diorite but kept building lookouts to inspect floor targets. Speculative climbs now require higher work and a change in confirmed progress before the same target merits another look. Temporary pillars check the launch cell before jumping and abandon an unproductive landing. An isolated test first showed three wasted jumps above a torch. It now leaves the torch alone and makes two paid placements in two jumps over short grass. The two-site recovery run installed 72 planks with no cobblestone scaffolds and preserved five verified cells across a manual pause. A separate resumed house finished 246/246.
- Daedalus retried an unreachable return toward (2, 24, −17) from Y26. Backtracking a spent branch now invokes alternate ascent after two failed attempts. Three disposable cases reached Y29 in 185 ticks for the missing waypoint and 219 ticks each for the cobblestone and fence caps. They left both caps intact. These fixtures measure escape from the immediate obstruction.

## December 21 · Cave routes, drop recovery and simultaneous builds

The 18:00 launch predates these changes. The following measurements used disposable worlds.

- **Caves.** Demeter reached the edges of openings, failed to find a landing and turned back into rock. Fourteen of 16 verified entrances in the reviewed log matched previously cut stairs. The surface search now checks nearby ledges and genuine openings before reusing a shaft. A narrow descending stair must widen to count as a cave. A failed descent gets a per-worker cooldown. Underground, a miner can cut along a witnessed wall, rechecking each cut, and cross high chambers to an exposed seam. Natural cinnabar and sulfur are recognized. The new chamber test failed before the change. In the final run Hades returned up a seven-block bank with eight raw iron, full health and 26 tool wear in 919 work ticks. On generated seed `7028296076307901882` the initial route repeated failed approaches. After the retry change Hestia reached Y 41, collected eight raw iron and returned with five ingots in 8,454 phase ticks. That trip included digging.
- **Pickups.** Atlas's field furnace packing failed and both salvage attempts got stuck one step above the drops. Packing now follows fresh, visible workstation items and commits to a safe downhill step. Five hillside rounds recovered both stations and 40 logs. Ownership, stocked furnace and ordinary salvage checks passed. A separate shelter run stopped at six cobblestone because a pickup count changed. Quarry progress now permits extra items arriving together and credits one confirmed cut. The three-agent rerun built 32/32 with a torch before nightfall in 1,664 phase ticks.
- **Projects.** See [ADR 0033](DECISIONS/0033-parallel-construction.md). New construction orders can take busy or distant builders and backfill existing crews. The two-site test finished 72/72 placements on separate copies with six distinct workers, including a 108-block approach. A restart test reopened 99 verified cells and finished 246/246. World maps show all saved plans and the live construction list. The generator preserves the roof beneath an intersecting tower, including the Oakbrook example. Existing exports stay unchanged.
- **Quartz.** A schematic worker can obtain ingredients from credited stock, reuse or construct a portal, look for exposed quartz, collect a load, return, craft and smelt. The staged lava test took 3,190 work ticks from a supplied pick, water bucket, iron and cobblestone to one placed block. Gravel, lava and a safe Nether landing with a portal were provided. Separate checks covered smooth quartz, hidden ore and existing portals. Resource discovery on arbitrary seeds and sustained Nether supply remain open.

The final normal-speed seed 1 shelter finished 32/32 with a torch before nightfall at (169, 70, 160) in 1,900 work ticks and 1,933 phase ticks. The supplied mixed-house regression verified 243/243 exact blocks with a volunteer in 5,325 work ticks. The Java suite passed 860 tests with one skipped. Desktop tests passed 184/184 including type checking. The isolated production bundle built with a chunk size warning. No live UI inspection or deployment was performed.

## December 21 · Live refresh

At the owner's request the previous game process was stopped without a shutdown save and its world removed without a backup. A new random seed was verified against the generated world settings. The active JAR digest begins `9237C0029543` and matches the local build. With the district retry and desktop restore fixes integrated alongside the other sessions, 850 Java tests passed with one skipped, 96 controller tests passed, 177 desktop tests passed and 55 native tests passed with five ignored. At 18:00 Eastern all 15 agents were online in Civilization mode, the controller was ready and the server reported 20 TPS. This startup observation does not establish long-term performance.

## December 21 · Food recovery and returning to work

A critical resident can make space for a ration by merging stacks or banking surplus common blocks in a visible crew chest within reach. The chest must have witnessed room. Only credited food can be withdrawn. Brief safety interruptions preserve active search time, and unsuccessful local approaches have a per-resident retry delay. Threats, cover and eating still take priority. A miner who pauses a reversible approach releases the landing. On recovery the miner rechecks an outstanding deposit before walking back.

In two disposable flat worlds on seed 20261217 at a target of 100 TPS, four injured residents shared one chest, ate four donated loaves and finished their original walks in 362 and 375 probe ticks. Two banked 64 cobblestone each. In both runs two workers resumed after 81 ticks away and the other two after 301. In a separate case a full pack kept its pick and diamonds, the private loaf stayed in the chest and the worker resumed after 571 ticks away. At night a blocked door led to the other recorded entrance and a supplied meal by tick 153. These fixtures test access to available food and recovery. They do not measure food production or explain a particular shield movement.

Two storage cases verified a single 64-block deposit. When recovery used the surplus, the original unload ended once for a changed load at tick 613. During a longer pause another miner made the deposit and the obsolete unload ended once at tick 887. The isolated JDK 25 build passed 849 tests with one skipped. The standard smoke suite, crowded handoff, generated ridge return and cliff storage also passed.

The empty three-player starter passed with 33 blocks in 1,643 work ticks. An accelerated generated seed 1 run stopped during timber collection with Atlas at full health and hunger. At normal speed a new seed 1 world completed an unlit starter before nightfall at probe tick 1,400. Both results are local.

## December 21 · Automatic house styles

The [town design trial](DECISIONS/0032-town-design.md) verifies two automatic Japanese shells on a disposable flat world with six stocked residents. A first pair halted at 85/181 on the second house because a visible torch occupied a wall cell. The survey now keeps such cells walkable but reports zero building clearance. Repeats with the marker intact completed 309 plus 181 verified cells in 7,910 and 8,846 work ticks. The second shell had no lighting. The local scheduler now uses a stable preference for new towns and follows recognized completed families for automatic expansions. It preserves the existing paths for owner orders, custom plans and mixed histories. The first combined run stalled at 9/181 after a worker repeatedly shifted into the doorway. A builder blocked at the front now tries the surveyed position one step back. A rerun used that fallback and verified all 490 cells in 7,992 work ticks. The marker survived and the second shell was unlit.

## December 21 · Integrated defense and recovery

The Java build with town, combat and food recovery passed 850 tests with one skipped on JDK 25. In the [combined scenarios](TESTING.md#december-21--town-construction-and-combat), one miner released a storage landing while recovering. Another deposited 64 blocks. The expired job ended once without a duplicate transfer. The final empty-inventory shelter completed 32/32 placements with a torch at phase tick 1,682. On generated seed 1 at normal speed the crew completed 31/31 before nightfall at (160, 71, 152), unlit, with 1,300 work ticks and 1,337 phase ticks. No player world was used.

The new projectile check runs during other work and bow draws. A shield can interrupt an attack and face the incoming shot. The [defense checks](FISHING_AND_DEFENSE.md#combat-review-and-next-measurements) cover faster skeleton counters, close and distant creepers, splash dodging and urgent target selection. The integrated intercept run recorded shield input on tick 1, active blocking on tick 5 and impact on tick 8 with 20 health. In separate combat trials a worker escaped two primed creepers unharmed and all 15 armed residents survived 24 exposed hostiles. During 233 timed fight ticks the server averaged 25.37 ms and peaked at 111.08 ms. These staged encounters cannot establish overnight survival or sustained tick latency.

The [offline skill benchmark](../benchmarks/skills/README.md) passed its baseline and self-test on the current planner sources. It passed 54 of 55 scenarios. The existing deep-pocket navigation case still missed all five arrivals. This bench uses simplified rules and never launches a game.

The separate `codex/district-retries-and-restore` branch carries two reviewed fixes based on `7653045`. The district fixture verified distinct failure and success reports from one worker plus cancellation. The desktop restores a verified backup into a missing world and retains incomplete originals. Cleanup warnings are separate from interrupted replacement. Branch checks passed 715 Java tests with one skipped, both restart phases, generated seed 1, 90 controller tests, 161 desktop tests, the desktop build and 54 native tests with five ignored. These counts cover the branch before the newer shared work.

## December 21 · Returning with supplies

Run 15 reached four homes and 539 mined diamond ore after four simulated hours. Nine agents had full sets. Only one direct delivery of diamonds was verified. In follow-up isolated tests a full-pack donor banked eight diamonds and Athena used a second chest 40 blocks away after a blocked approach. Iris got a full pack through a wooden door, stowed 256 cobbled deepslate, then milled her oak. A miner who fails a chest approach briefly skips that chest without ruling it out for anyone else. A stalled mill shift can re-form up to three times at the same placement count. Field locations are available when growers join, including when their first action is survival recovery.

## December 21 · Controller integration

Integrated the controller work from `21afa27` and `dbbfe4d` on top of the local dialogue changes. Ollama still receives the current question as the last user turn. Studio requests for Ollama and API routes shorten material guidance before sampling the finish menus. The merge also preserves item names written as `tuff_bricks`, “tuff bricks” or “tuff-bricks”. A local budget refusal leaves provider health and the failure count alone. Conflicting experience or outcome reports keep the first record, log `event=report_conflict` and leave other requests running. Malformed frames and unknown outcomes still close the connection.

Claude's Linux run on base `7653045` reported three starter requests falling from 4,400–4,730 to 3,815–4,065 budget units, with 215 panels and 209 tiles fitting both profiles after sampling. A fixed panel and tile already fit. Previously three oversize requests could disable chat on that model for 30 seconds. Cloud tests reported 95 controller passes and 161 desktop passes.

On Windows with Node 24.24.0 the isolated controller copy went from 91 to 96 passing tests, including all five additions. Desktop passed 172 tests. A separate mock API check offered 95 choices per menu from 502 candidate materials, rejected an omitted finish and kept local history and memories out of the payload. No paid calls, live model runs, deployment or restart. The desktop's local generator and Astra-specific receipt checks are unchanged.

## December 21 · Local house designs and previews

Building planner opens a furnished draft in Design studio from one brief. The selected project and its review stay separate. **View .schem** reads saved designs locally and shows the texture sources, simplified models and a layer control. See [the viewer guide](SCHEMATICS.md#inspect-a-saved-house) and [ADR 0031](DECISIONS/0031-local-house-previews.md).

In disposable Windows tests, Node 24.24.0 passed 177 desktop tests and the production build. The locked offline native suite passed 51 tests with five ignored. The separate installed-client check read 2,051 block and item tiles from Java 26.4. An independent decoder agreed on all 32,604 cells across six copied Studio exports, including 10,769 occupied positions and their states. Headless Chromium rendered those six houses and two new 17 × 13 designs with WebGL, including ground-floor views. Mocked host calls recorded no writes. No gameplay or live deployment was exercised.

## December 20 · Fifteen-agent tests

Run 15 built its first house in 10m 31s and mined 64 diamond ore by 28m 18s. By one hour two homes were complete, 246 ore had been mined and five agents wore full diamond armor. Run 14 missed the first house after a creeper blast. A new workbench test requires the worker to rebuild the table with carried resources and then use it. A repeat found the survey could miss a new table. A direct sight check now runs first. The [results](SWARM.md) record mined ore separately from loose inventory and armor.

Later [isolated checks](TESTING.md) reproduced the hillside chest approach, a doorway blocked after sorting, a flooded stair after login, missed ripe wheat and the return path where another miner lowered the tunnel. Hermes can deliver recovered diamond gear without losing its wear or giving away his own equipment. Fully equipped workers can cast obsidian from a witnessed lava source in a safe shallow pond and pay for an enchanting table. The test supplies a suitable shoreline. Natural acquisition of all the ingredients and enchanting in a fresh village remain open.

Run 11 ended with nine full suits after a peak of ten. Run 12 completed two homes and mined 239 diamond ore in the first hour, with 50 loose diamonds, 23 equipped diamond pieces and two deaths. By hour two it had three homes and seven full suits. Run 13, the version started on the saved world at 13:44 Eastern, completed a fresh house in 10m 50s, mined a stack by 33m 27s and finished its first hour with 157 mined. These are [accelerated empty starts](SWARM.md) on the same seed. The tests run separately from the existing world.

The eleventh fresh start completed a house in 11m 32s, reached 64 mined diamond ore in 23m 07s and ended the first hour with 201 mined. At three hours 10 of the 15 players wore a full diamond suit. The first-hour goal uses mined ore and counts diamonds already spent. See [run details](SWARM.md) for loose diamonds, deaths and equipment. Later work uses the actual failure locations to reconstruct return stairs, flooded shafts, shield stalls, treetop recovery and workbench approaches on disposable copies of the seed. The [isolated cases](TESTING.md) identify their supplied inventory and setup.

Builders on opposite hills can now cross the valley and retain local bank avoidance at the yard. An automatic carpenter beyond hiring range can trigger local relief after all workbench approaches fail. The miners share traversed stairs, including retracing a short Y16 iron detour, can pay to replace a spent pick in a storage bay, and can climb outward from well below the settlement without removing a protected block. Food volunteers can bake from ripe or fertilized community fields, replant and deliver bread. Shield and armor supplies can change hands directly.

The [fresh-start series](SWARM.md) records both targets separately. Runs 4, 6 and 7 reached a completed house and a stack of diamond ore mined before one hour. In run 6 the first house finished at 17m 53s and the stack at 29m 36s. The one-hour count was two houses, 176 ore mined, 20 loose diamonds, six diamond picks, 15 diamond armor pieces equipped and seven deaths. A complete suit was lost in lava before that checkpoint. At hour four the crew had three houses, 224 mined ore, a single full suit and 32 deaths. Equipping all 15 by four hours remains unproven.

Studio review now transfers the exact schematic and selected area. A reloaded review can draw from the server's validated palette and coordinates. The floor, dimensions and count follow the imported file. Starting the build remains a separate action. In an isolated test the real Frostridge Hall file had 1,497 placements. The crew cleared a paid site, started the selected building with one worker paused and progressed while supplies were being gathered. A second trial reached 330 verified placements. A smaller furnished file finished with 243 exact placements, including 81 by a volunteer. The large hall has no verified completion yet.

The cave test on this seed produced eleven raw iron and five smelted ingots before Hestia returned home with the supplied tools. Crews share sightings of accessible cave mouths and successful stairs. A loaded miner can put spare rock in a paid side chest. A resident can collect credited metal or diamonds and equip upgrades. A fighter closes on a skeleton and a shield no longer indefinitely blocks a meal under a ledge. Team recovery follows witnessed losses without taking private items. The map records ordinary and trial cages observed within 32 blocks. A completely occluded cage remains unmarked.

## December 20 · Morning player reports

08:59 Eastern. New work in the checkout is separate from the earlier live build. The iron request at 08:38 tried four blocked directions in town then repeated them. The detector expected a low ceiling and missed open ravines. An isolated test with a pick, fuel and furnace has now seen Hestia use Hades's shared open entrance, collect six raw iron, smelt five and return without mining stone in 1,662 work ticks. A generated-seed attempt entered a cave, reached Y 16 and mined two raw iron before hitting its trip limit. More testing in progress.

In isolated tests an unarmed agent beat an active skeleton with 20 punches and a wounded shield user climbed to a skeleton and won at six health. A teammate 32 blocks behind a bank walked 40.86 blocks and recovered three diamonds, an iron chestplate, a damaged iron pick and 14 logs despite having a diamond pick. The original salvage checks including private drops passed. At a stocked house the worker spent 11 planks and three red wool on a new chest and bed, verified both halves and put 128 dirt and 64 birch boards in order. A free Athena joined Atlas and Hermes for 81 placements on an isolated 243/243 schematic. Desktop tests passed 165/165, including filename, plan dimensions and plot identity for Frostridge Hall. Both review buttons now use the same schematic. No live claims for these local changes.

## December 20 · Fifth overnight check from 06:57 Eastern

**08:43 Eastern.** Two isolated full house runs finished on generated slopes with the earlier homes represented by receipts. The west site (−21, 103, −43) needed 45 cuts, 15 fills and 3 supports. It verified 362/362 in 9,050 ticks. The near site (−2, 103, −14) needed 44 cuts, 3 fills and 6 supports. It verified 365/365 in 9,605 ticks. Neither required a retry. These crews had supplies. The larger 11 × 11 furnished Studio attempt with five withheld joinery types and trees to harvest stalled at 691/718. Live, Poseidon brought one diamond up from Y −53 to Y 104 by 08:37. A chest delivery remains unverified. The controller classified two player questions locally. One human was online, so the server remained on build `63505225`.

**Furnished Wrenwick Cottage, 08:29 Eastern.** In a disposable server, five agents completed the 11 × 13 × 11 Studio export (plot 11, generator seed 9) in 22,006 work ticks. All 718 targets were exact with zero tolerated differences. Four were already correct at the start. The final scan checked 721 occupied cells and 852 air cells, including both furnished floors, the garden and all temporary work. The crew made 759 clicks. Both planned soil placements were paid for. The ledger recorded 488 dirt uses, 575 pickups and 89 left from two supplied. The test supplied the 40-material bill, food, temporary supports and tools. See `.work/watch5-board11.log`. A second attempt with the same kit stalled at 698/718. A dirt-column variant stopped at 712/718 with a barrel, overhead chain and lantern unfinished and the door deliberately still open. This is one verified success with a repeatability problem. The separate three-agent 7 × 7 joinery check passed at 9,363 work ticks with 236 exact targets. The crew harvested 50 oak and 25 spruce logs, made three axes and crafted the five withheld joinery types.

**08:17 reload.** At 08:17:24 the dashboard saved all three dimensions with no humans connected and reloaded build `63505225` on the same UUID and seed. The controller reconnected at 08:17:53 and all 15 rejoined by 08:18:16. Three more autonomous Briarwest surveys ended with no placements after 11,943, 9,065 and 6,427 checks by the last surveyor. Orion finished a furnace and packed his table at 08:18:23, filling his last slot. The normal 128-block regroup check then excluded the known house about 137 blocks away horizontally. He idled at Y 139. The revised haul allows a loaded miner to walk toward an established settlement up to 192 horizontal blocks away with a separate 160-block elevation budget. It extends no sensing or interaction range. In the isolated far-shaft test he started his own haul, escaped the snow shelf, kept two supplied diamonds and crossed back inside the ordinary range in 423 and 422 ticks. A shelf with no safe west descent had previously left him on the rim.

**What happened on the live world.** At 07:42 the dashboard saved all three dimensions with no humans present and reloaded the same world with build `FF5DDA84`. All 15 rejoined. Hades went from 671 consecutive failed attempts at the same underground rail landing to an 82-step escape with his diamond at 07:58:33. He used up his last pick and spent part of the ascent mining by hand. He still had no food. He reached a second dead end, repeatedly raised his shield against a zombie and died at 08:05:40. Four recovery runs stopped before reaching his drops. There is no verified delivery of his diamond. Iris received bread from Artemis and an emergency ration from Apollo, ate both and recovered to 11 health and 17 hunger. Demeter delivered bread to Hermes. Orion reached Y 139 from Y 6 but stalled on an overhead obstruction. He accounted for 235 of 298 failed trunk searches by 08:10:53. The four live Briarwest surveys checked 9,295, 11,881, 6,436 and 6,607 candidates respectively. None found a safe plot. Two homes remained complete.

**Follow-up tests after the 07:42 launch.** A worker standing on a poppy failed with no visible footing. The corrected walk crossed six blocks in 34 ticks and left both flowers and a sapling intact. A separate disposable shaft test started a fully loaded miner on a stone landing at (121, 139, 12). He surfaced with both supplied diamonds at Y 143 in 85 ticks under a full snow block and in 216 ticks around five intact cobblestone blocks beneath a forest canopy. The live ceiling material was still unknown. The exhausted miner test now replaces a broken pick from carried materials, packs the dropped bench even when it rolls down a step, and verifies exactly one worn pick and two remaining sticks. Two runs climbed twelve steps with the diamond in 810 ticks each. A rail edge start with a working tool passed in 200 ticks.

**Defense.** The old miner repeatedly released the shield to check the same failed route and refused combat at hunger zero. In the isolated tunnel he died. The revised retreat keeps the shield raised until the player can move or make a charged hit on a lone, visible zombie or husk already in reach. In a rerun at six health, zero food and with a wooden axe, Atlas blocked three damage, killed the zombie and survived with five health in 81 ticks. Ordinary phase 84 passed in 3,453 ticks. This is a test result for a single attacker.

**Studio export and access.** A generated pane at (5, 6, 8) requested a north connection to an allium. The preview and export now both leave that face open. All 164 desktop tests and the production build passed. Builders can use an authored ladder with a verified backing and landings in both directions, step across a 9/16-block bed and use the upper floor. They delay the door while they dismantle pillars. A five-person attempt reached 718 placements but left four dirt blocks inside and one pane connection differed. It failed verification. A corrected 7 × 7 export passed again with 236 exact targets, 238 occupied cells and 154 air cells checked at 11,063 ticks. Larger attempts still vary. The Studio fixture now checks each billed soil placement against vanilla item uses and includes dirt pickups when reconciling inventory. An earlier trial harvested 82 extra dirt, so subtracting the entire final inventory from the two supplied dirt blocks would have given a negative debit.

**Earlier live build.** The 06:48 server had two completed homes. The Briarwest search failed after 11,223 candidate checks and a second search stopped when Artemis died with zero blocks placed. Hades had a diamond and four free inventory slots. His return repeatedly ended underground, where he resumed mining, went on a food trip and eventually reached zero hunger. At 07:26 his escape had failed on unstable footing at (106, −12, −56) over 200 times. The logs also showed seven failed hauls by Orion and 25 failed approaches or passes to Iris. Iris did receive later meals. Between 06:48 and 07:15 there were 44 failed tree searches. This interval is the baseline.

**House survey and return.** Shared sightings now guide two surveyors to opposite elevations. The crew measures across the proposed yard while rejecting locations that cannot fit between earlier houses before spending sight checks. An unpaid autonomous survey can regroup after a scout dies. On an isolated server the loss of Hermes scheduled a retry in 600 ticks and left the missed-plot count at zero. On the generated hillside the original workers rejected all sites. The new survey located a terrace at (−2, 103, −14), cut 44 blocks and planned three fills and six supports. Athena's timber run then stalled at 164/365 because the route applied mine ascent restrictions on open ground. Allowing a valley crossing on a long uncovered timber return led to two complete, world-checked builds at 10,374 and 9,603 work ticks. These are stocked 11 × 7 district builds, separate from the imported Studio exercise.

**Mining.** Loaded return trips measure depth separately from the 128-block horizontal range. A diamond haul or an exhausted miner carrying at least a stack of rock can end a shift before the last inventory slots fill. A worker in a mine passage or deep below home skips the long surface food search. Before the fix the isolated gem carrier started making sticks at the foot of a staircase. Afterward Hades climbed from Y 1 via Y 99 and returned with the diamond in 1,854 ticks. Orion failed a replay from the ravine at 2,400 ticks. Giving the longer detour three more blocks of descent in ordinary steps got him within eight blocks of the house with both diamonds and hunger four in 1,132 ticks. The stranded miner test reproduced the repeating unstable-footing failure on normal rail. Allowing movement across an observed dry rail let Hades climb twelve blocks at zero hunger in 188 ticks. These tests supply the ore. The live logs do not establish where Hades got his diamond.

**Food and recovery.** Workers with an urgent food request update their meeting point as they move. If they see a gap, both follow the same side of it. In phase 32, the previous approach failed three times in 1,200 ticks. The new pair delivered bread with the first throw and restored the patient's health from four to 6.5 in 762 ticks. The full-pack emergency run kept the pickaxe and 2,176 cobblestone, raising hunger from zero to four in 933 ticks. The crowded and 42-block controls passed in 393 and 202 ticks. Personal recovery now credits pickups from recently seen drops by checking the inventory and vanilla pickup statistic together. It checks an upper ledge before following a long downhill scatter. The split across Y 95 and Y 104 passed the final original-job check with 5/5 recovered after 187 blocks of travel in 1,577 work ticks. Two other toss seeds passed at 976 and 1,036 ticks.

**Trees.** The crew can spot a screened trunk, clear reachable natural leaves and follow a contour around a bluff while making measured progress. They also step off a hidden base log and resume it after an interruption. The 58-block screened case went from zero logs at timeout to four in 796 ticks. The 88-block mapped approach past a 43-block-wide bluff recovered four plus a stray in 1,553 ticks. The high fork test recovered 19 logs after a nine-block climb and preserved the protected post. A larger fork initially left one of 24 logs on the ground. The pickup sweep now visits the actual branch ends and pauses its search timer while pursuing visible drops. Seven consecutive fork runs recovered 24/24. The field tests start in a fresh forest. A depleted live forest can still be harder.

**Timber in generated forests.** Four-worker spawn runs recovered 85, 101 and 66 logs against earlier 79, 89 and 92. Hillside starts recovered 43 and 45 against 60 and 58. None of the five final snapshots had abandoned or floating trunk wood. Seven loose logs remained across the three spawn snapshots and one scout reported no trunk. The first cut on the ridge was slower. This sample demonstrates better follow-through on branches, with no general throughput gain established.

**Mine escape.** The isolated rail staircase reproduced a full 1,400 ticks of unstable footing before the change. Dry ordinary rail can now be crossed without digging it up. An off-center miner checks a level neighbor already under the player's body before giving up. Zero-hunger Hades climbed 12 treads carrying a diamond in 188 ticks on the rail test and 200 on the edge test. Both kept the rail in place.

**Studio imports.** The test kit now allocates large palettes by actual inventory stacks so the exercise can start with 40 types. Workers try side support for top slabs, choose spare scaffold from inventory and share a difficult click with another holder of the exact material. A larger roof can prompt a search for a boarding point past the eaves. With three workers harvesting timber and crafting joinery, the 7 × 7 seed-9 cottage passed in 10,852 work ticks, 243 clicks, 236/236 targets, all 238 occupied cells and 154 air cells verified, 29 materials. Other supplies including the bed and glass were stocked. The 11 × 11 export is still open. A three-person trial stopped during return and the latest five-person trial stalled at 663/718. The upper bedroom, suspended lights and central roof still need reliable access. No substitute blocks or skipped checks.

**Build checks.** The wrapper build and both main smoke phases passed. The three-agent empty-inventory base completed 32/32 at 1,831 ticks. The final release run had 776 unit passes, one skipped and no failures. The 7 × 7 joinery repeat verified the complete export at 10,392 work ticks. The broad fork reached 24 logs again and phase 62 passed at 2,192 ticks. The last phase 4 passed at 1,853 ticks. The last terrace run verified all 365 cells after 9,545 work ticks with zero retries. JDK 25, loopback, disposable fixtures only. Logs are under the ignored `.work/watch5-*` prefix. All times above are game ticks unless otherwise marked.

## December 20 · Fourth overnight check from 05:56 Eastern

**Earlier live build.** At 05:56 Hades and Poseidon were both at zero hunger with all 36 slots occupied. A food request could succeed at finding help and still leave nowhere to put the meal. Between 05:40 and 05:56 the crew also failed 23 riverbank surveys and 18 smaller plot searches. Persephone planted six wheat at 05:49 and Demeter planted another six at 05:56. Some other workers had bones but no job at those plots. Orion lost a fight at 05:47, later worked down to Y −53 and walked the route back up by 06:17. I saw no new diamonds on him. Atlas exhausted the fourth Briarwest survey at 06:10 with no placements. Athena lost 96 items to a zombie at 06:16 and repeated a blocked approach through the trees. She was still empty-handed at 06:27.

**Changes.** An urgent recipient with no room can face away from a helper and put down leaf litter or surplus common rock or dirt. The helper must be in sight and within three blocks. The fallback keeps a working stack and excludes tools and valuables. Normal meals and a fresh catch come first. If help is overdue by 200 ticks, a healthy, well-fed donor can offer a last meal. A helper carrying at least two pieces of rotten flesh can spare one for a critically hungry or injured recipient. Eating rotten flesh still risks the Hunger effect. An inland gardener can search a wider area, walk toward reported level ground and clear short grass on a checked planting site. Another worker can use their own bones to fertilize a crew field after walking to its aisle and verifying it. Unsuccessful tree searches now affect that worker's next bearing even after a successful unrelated job.

**Evidence from disposable servers.** The packed and crowded food handoff spent nine leaf litter, kept the entire mining kit, moved one ration, and raised hunger from zero to four in 393 work ticks. Long-distance bread delivery took 202 ticks. A separate witnessed hunt and relief run restored hunger to 19 and health to seven in 1,232 ticks. The six-block grass-covered plot took 771 work ticks. The shared plot took 934 with ten bone meal spent. Both left six wheat plants and baked one loaf. A protected grove 86 blocks away yielded four logs. The interrupted canopy run credited all 19 logs, reached nine blocks up and confirmed a sapling. A separate pickup check collected oak and spruce and left its decoy.

**Studio.** A fresh 7 × 9 Studio export matched the earlier fixture byte for byte. The three-worker timber and joinery exercise completed 236/236 targets with no tolerated substitutions in 9,880 work ticks. The verifier checked 238 blocks and 154 air cells across 29 materials. The fixture supplied the remaining materials. This does not show that an unsupplied live crew can source every finish. The separate empty-inventory three-worker base passed at phase tick 1,842.

**Portal work.** The earlier rod check could pass on an inventory even if a fire retreat cancelled the actual job. The job now accepts its own expected dimension transition before yielding, rechecks the exit, and must report success outside the portal. With fire on arrival, Atlas brought three rods home for an order of two after 13 kills. In a separate full trip he returned seven after 28 kills, 85 shots and 21 shield actions in 6,205 work ticks. Lowest health was 16.67 in both fixtures. A generated stronghold run found the correct site and lit all nine empty frames, then a silverfish interrupted the climb and cancelled the order. Portal workers can now save the height paid for and resume after landing. The forced pause after one placement resumed with two rises left and reached the End in 15,287 total phase ticks. One other search measured the correct site but ran out of dry branches above the aquifer. Added up to two more attempts conditional on measured depth gain.

**Later results.** In another generated run the two throws were accurate, but the descent went to bedrock without finding the stronghold. A different attempt died in lava during a silverfish encounter. Retain the measured search center after bypassing water. Armed workers with at least 12 armor, more than eight health and low assessed danger can stand against one or two close silverfish. Portal lighting checks the opening from above if the filled frames obscure it. In the last generated run Hades measured the right site with two eyes, found all 12 frames, placed nine eyes, paused with two climbs left and reached the End in 13,891 phase ticks. The lit and empty frame checks passed in 1,218 and 1,312 ticks. This is isolated evidence for entry, not a live dragon fight.

**Forest recovery.** The return task now records the original scatter location, checks for personal stacks that rolled down a bank, remembers failed approaches and can dig up to three small steps into witnessed grass over dirt away from builds. On a disposable copy of the seed, Atlas respawned near (1,100,2), walked 234 blocks, cut two steps and recovered all five items in both stacks at (42,103,42) in 2,119 work ticks. The next run cut the same steps but circled near (31,103,44) and timed out at 5,000 ticks after walking 567 blocks. The optional flat 64-block fixture also rejected a normal sprint launch. The probe now checks the launch impulse relative to measured prior velocity, with the original walking limit still in place.

**Live rollout.** The active 774 Java tests passed and one was skipped. The 64-block interrupted run consumed real bread, resumed and recovered all five items in 350 ticks, with phases 1 and 2 passing at 380 and 2,088. The forest test in the same invocation timed out again after 472 blocks. The dashboard saved all three dimensions at 06:48:00 with zero humans. The controller connected to the same save at 06:48:32. All 15 original players rejoined at 06:49:11 in civilization mode with combat on. The local interpreter was ready with no new human prompts. At 06:49:29 Hades put down nine leaf litter, received rotten flesh from Ares at 06:49:31 and ate it at 06:49:33. His hunger rose from zero to four. At 06:50:09 he deposited 64 cobbled deepslate, then went mining and smelting. Hermes fed Iris rotten flesh. Hephaestus gave Hestia cooked beef. She ate, recovered from two to twelve health, and logged three rounds of field help. Iris was still critically injured. The next Briarwest search ended with zero of 359 placements after 11,223 candidate sites and 11 viewpoints.

**Subsequent local test.** Recovery now tries adjacent visible footing along the ridge near the drop site and allows two more local approaches after a partial pickup. The new jar is still local. In one run Atlas walked 129 blocks and finished 5/5 in 962 work ticks. Another reached the site but could not see all the scattered drops and spent much of the remaining time returning home between retries. It timed out at 5,000 ticks. Forest recovery remains inconsistent.

## December 20 · Third overnight check from 04:53 Eastern

**Live at 05:43 Eastern.** The server saved with zero humans at 05:40:20 and restarted on the same day-12 world with the tested build. All 15 agents were back by 05:41:01. At 05:42:38 the server reported 20.01 TPS, active civilization and defense, the controller ready and local `qwen2.5:1.5b` ready with no new human messages. Hearth 181/181 and Tide 187/187 were retained. Briarwest resumed surveying after an interruption at zero placements. Hermes logged a successful entrance landscaping job at 05:41:33. Hades, Poseidon, Athena and Apollo each completed a detour leg. Poseidon reached the Tide area still hungry. Meal delivery, unloading, Orion's post-death recovery and sustained lumber supply remain open. No live test fixtures or save changes were used for deployment.

The final build `78281C3C` passed 766 Java tests with one skip and the three empty-inventory workers completed 32/32 in the 1,852-tick run. The additional 7,600-tick snow return test was inconsistent. The first final run got out of the shaft and ran out of time in the forest at (42,103,42). The repeat reached the home radius in 6,412 ticks carrying both supplied diamonds despite an unsuccessful intermediate walk. The test stops at arrival. No deposit was tested on that route.

* **Loaded return.** The isolated 35-slot miner reproduced a loop at the actual valley on seed 7028296076307901882. Lowering the height limit alone failed. A stalled surface return now tries one bounded walk around the hillside on visible footing. A resident going home for help can use this too. A slower worker with hunger 2 took over 600 ticks on the detour alone. The limit is now 900 ticks. A detour uses a horizontal bearing while the home destination keeps its full height check. Four isolated runs with two supplied diamonds passed the 2,400-tick deadline. From (−18,100,−3) the Hearth approaches took 1,296 ticks at hunger 2 and 801 at zero. To Tide the same starting point took 1,063 ticks at zero. From (−38,103,−22) Tide took 1,484 ticks at hunger 3. The hunger-zero cases verify getting to the home area, with no meal supplied. The earlier snow ascent and return took 4,985 ticks.
* **Furnished Studio regression.** In `.work/watch3-room2.log`, three builders with no supplied logs or finished joinery harvested 55 oak and 20 spruce logs, made their axes and joinery and built the 7×8×7 Studio cottage in 8,819 work ticks. The audit found 236/236 exact targets, two prefilled cells, 154 air cells and no tolerated substitutions. The test provided other materials and a grove. It did not start a schematic in the live village.

* **Live before this update.** On the same save Orion completed his return at 04:56:09. At 05:04 he was back by Hearth with 769 cobblestone and 50 lapis. Each of the three house containers was full including reserved slots. Multiple miners kept returning with packed inventories. Poseidon logged seven unsuccessful hauls between 05:03 and 05:17. Recorded surfaces showed a steep valley between (-18,100,-3) and the house. Artemis and Apollo repeatedly failed to find a 5×5 riverbank.
* **Second live house.** After three failed surveys the crew started another attempt at 05:15. Ares, Iris and Demeter built Tide at (-13,103,-33), 187/187 at 05:26:50 with no lighting after dusk. Iris kept her assigned oak and brought it back from the forest to finish her columns. Hearth at (1,104,-24) remained 181/181. Both are autonomous 7×7 houses. This success predates the new site shortlist and says nothing about completion of all the furnishings.
* **House work.** A cooldown after unsuccessful automatic surveys now leaves room for furnishing jobs. Two surveyors can use a short list of observed grass terraces, still subject to the full in-person checks. A porch worker can try another stance and angled clicks over flowers when a table or post blocks access. Finishing receipts for both trim and garden survive reopening and remain subject to inspection for damage. The obstructed test verified all 16 finishes while preserving a bench. The district test completed a 32-block shelter and a 306-block house. The separate stall test released its surveyors.
* **Supplies.** Haulers can pay for a shared overflow chest after a fresh slot inspection confirms nearby house storage has no space for the material. The three-miner fixture verified one chest for eight boards and 192 cobblestone deposited without spending the full private stock. A settlement grower or a gardener carrying bone meal or bones can use a small inland plot. The 3×3 fixture with seven seeds, tools, a bench and six bones but no water, slabs or lumber produced one bread and replanted six wheat by ordinary farming. This proves the recipe and field work under those conditions. It does not measure unattended dry-soil growth.

## December 20 · Second overnight check from 03:51 Eastern

At 04:50:35 the same-save server was running at 20.0 TPS with 15 online. Eleven residents had at least one recorded success since restarting. Orion was near (58,128,15), still returning through the forest. The new Tide house was surveying at 0/359. Full live delivery and a second building remain unverified. The final test rerun in `.work/watch2-ship2.log` took 6,297 ticks to deliver both test diamonds. The stalled survey test in `.work/watch2-ship.log` released the team at 1,389 ticks.

The 04:39 session observed why the earlier ridge probes had missed Orion’s problem. At 04:47:12, after the zero-placement surveys ended, the local desktop saved the world with no humans present. The server loaded `12188A3B`, matching the build. All 15 rejoined by 04:47:57 in civilization with combat on. All 15 started tasks, the local controller reconnected, and the same save retained the completed Hearth house. At 04:48:18 Orion began the climb at (110,129,40) and reached (109,134,37) at 04:48:26. After a failed first walk through the canopy he reached (73,119,37) at 04:49:26 with 20 HP. Atlas completed several porch tasks, Demeter deposited eight oak boards and Artemis returned with wood. Ares failed to walk to (10,104,−23) for the garden at 04:48:39. The observed terrain shows a crafting table occupying that exact stance.

At 04:38:50 the server saved all three dimensions with no humans present and restarted on the same world. At 04:39:29, 15 agents had rejoined on `319EA4BB`. The new observations exposed the difference between the isolated rock cap and the live ridge. Orion repeatedly saw eight banks, a stone floor and a solid snow block overhead. The new snow test caps the same isolated landing with three layers of solid snow. With no shovel and 36 occupied slots the miner must clear snow by hand and spend his own supports. The first run escaped but timed out on the forest walk at (48,104,41). A repeat arrived in 3,929 ticks. See `.work/watch2-snow.log` and `.work/watch2-snow2.log`. The empty-inventory three-worker shelter passed again in 1,860 ticks.

After an empty survey, the next autonomous crew now favors residents farther from the original front door, within the existing 24-block gathering radius. Three unsuccessful crews had ended automatic surveying for the session. After the third miss on an unclaimed plot, the crew now waits 24,000 ticks between searches. The regular early retry is still 600 ticks. This does not retry selected or paid sites on the daily schedule. The offline Java build passed with 763 passing tests and one skip. A snow run on that build arrived in 6,298 ticks. The disposable district test completed the starter shelter (32/32) and the next lit house (306/306) in 3,459 total ticks. See `.work/watch2-ship.log` and `.work/watch2-ship2.log`.

At 04:24 Eastern, with zero humans, the desktop gracefully stopped the server and loaded build `E8CECC9D` on the same save. All 15 were back by 04:25:16. Hermes got stuck on the last step to the stove, then cooked and ate his chicken. Demeter delivered verified mutton at 04:28:13 and Apollo ate three seconds later. He resumed scouting before dying to a zombie. Daedalus deposited 48 dirt and 16 oak planks at 04:30:54 after several failed visits. Two 11×7 Tide surveys now ended in about two minutes each and the next commission was 7×7. It released the unattended survey at 04:33:24 with 0/181 placed. Finding a second safe site remains open. Orion still looped on the ridge.

Further changes and isolated results on JDK 25

* A mineral carrier on a witnessed stone landing at least four blocks above town can open a dry natural cap after two failed walks and at least five surrounding bank hits. Rejected landings report visible floor, cap and bank count. The ordinary deep mine rules remain stricter. A capped ridge probe reached home with both diamonds in 4,607 ticks at a 100 TPS target in `.work/watch2-capped1.log`. The repeat stalled one block below the lip at Y 133. The final version counts exposed foot-level sides when the rim drops below the eyes. On the same fixture, open and capped runs reached home in 4,349 and 6,422 ticks with both diamonds, respectively. See `.work/watch2-openlip.log` and `.work/watch2-lip.log`. Both passed after the extra check. That intermediate build had 762 Java tests passing and one skipped.
* The cook can work from a safe stance already in reach when the intended tile is occupied. Chest visitors wait up to 40 ticks for a clear crosshair before clicking. In `.work/watch2-reg.log` the first transfer waited for a test stand to clear and the three-box check conserved 834 overflow items, retained 2 private planks and closed the door in 365 ticks at a 70 TPS target.
* Hades lost the second Eye in trees four times from one spot. The search now preserves the first reading, checks the anticipated flight and moves to a different lookout after losing sight. Two runs on generated seed 20261217 at a 320 TPS target used two Eyes each, found the portal at (29,−8,1571) with 0.20° bearing error and zero reported site error, saw three filled frames, placed nine Eyes and entered the End. The equipped test took 13,112 and 9,235 ticks to find the room. See `.work/watch2-strong1.log` and `.work/watch2-strong2.log`. This measures a known seed with supplied gear. It cannot guarantee a perfect fix from every pair of throws.
* The separate blaze fixture in `.work/watch2-end.log` passed with seven rods back in the Overworld after 26 kills in 7,184 ticks. The lowest health was 4.21. Safety reported cancellation on the last portal step even though the destination and seven rods were verified. This was an isolated encounter. The live crew has yet to demonstrate the complete journey.

Initial changes and baseline measurements

The live run before this check spans 03:16:48 to 04:24:18 in the rotating server logs. At 03:51 all 15 had completed work, but the second house was still at 0/359. Poseidon had returned to Y 101 with three diamonds before dying to a skeleton at 03:54. Banking those diamonds is unconfirmed. Orion accumulated 410 failed haul tasks before the restart. Apollo remained at 5 HP and 17 food through multiple unfilled requests. Athena brought home raw chicken with fuel and a known furnace but ended a trip after two ticks without cooking. The first Tide survey ran from 03:18:33 to 04:05:11. Two workers had exhausted their views by 03:19:24 while the third needed food.

* A loaded miner can now spend supports at the open lip of a snow or dirt bank after two failed walks. The miner can open visible natural leaves and avoid revisiting blocked landings. The stricter underground test still governs sealed rock. The isolated same-seed ridge fixture starts in a deliberately cut shaft with a full pack and two diamonds. Earlier code stalled near (109,129,40). Two runs of the revised test reached within eight blocks of the house in 6,135 and 6,150 ticks at a 100 TPS target, keeping both diamonds. See `.work/watch2-ridge13.log` and `.work/watch2-tide.log`.
* A waiting surveyor releases an unstarted project after 1,200 ticks without another active scan. Two missed plots allow the final autonomous crew to commission a compact Studio house. The attempt count resets on a verified building. Explicit plans and paid sites retain their dimensions. The interrupted survey stopped at 1,380 ticks at 75 TPS. A supplied flat-world crew completed a separate 181/181 Tide cottage without lighting. The garden, courtyard and normal siting probes also passed.
* Recovering residents step away from crowds for direct deliveries and returning hunters. A cook can reserve a finished kitchen, approach its remembered stove through the door, verify the furnace and contents, cook, and leave with the door shut. At 70 TPS Atlas used one chicken and one plank, going from 11 to 17 food in 298 ticks. At 80 TPS Atlas hunted, cooked and helped Demeter recover from 2 to 7 HP and 13 to 19 food beside a bystander in 1,232 ticks. These were disposable tests. See `.work/watch2-return-meal.log`.
* JDK 25 offline build passed with 762 Java tests passing and one skipped. The general smoke suite, three-worker empty-start shelter, regular room stock, food request, loaded mine, broken dripstone ascent, tree change, forestry, high log, garden and cave ascent passed across `.work/watch2-final.log`, `.work/watch2-meals3.log`, `.work/watch2-nature.log`, `.work/watch2-tide.log` and `.work/watch2-town.log`. The high log test collected the seventh-block log, removed the step and preserved the post. The controller and UI were unchanged.

## December 20 · Overnight follow-up starting at 02:48 Eastern

On the existing save, Hades carried five diamonds out of the mine. The server recorded his diamond pickaxe at 02:50:41 and diamond sword at 02:50:45. Hephaestus had already made a diamond pickaxe at 02:42:44. All fifteen players completed at least one task. Hephaestus filled a reported creeper crater with four dirt at 02:56:58. Atlas returned fed from a sheep hunt at 03:02:08. Iris died to skeletons twice. Tide house stopped at zero placements during supply. Ares got trapped inside Hearth house at (2, 103, −19) around 02:59 and repeatedly failed to reach the door.

The food search treated a single isolated adult as a breeding pair. A hungry, empty-handed hunter now prefers surplus game and can take one isolated wild adult if needed. A pair seen together stays protected through sight gaps during that trip. The hunter walks closer before chasing and gives recently missed targets a cooldown. In isolated phase 110 at 80 TPS, Atlas started with eight hunger, an axe, six logs and one coal. The original lone-cow trial walked 1,234 blocks and found no meal. Two repeats after the change traveled 276 and 277 blocks, cooked and ate one portion each and returned with 16 hunger and 20 health. The pair and pen variants also passed, as did phase 32.

Short airborne corrections now turn at most seven degrees per tick while keeping the intended travel vector. The ridge in phase 11 fell from 423.44° of accumulated yaw over 276 ticks to 200.42° over 241 ticks with 146 sprint ticks. The original 420° criterion stands. The isolated suite passed phases 1, 2 and 4, including the empty-inventory three-worker shelter with 33 confirmed blocks in 1,849 ticks. See `.work/watch1-final.log` and `.work/watch1-repeat.log`.

### House access, roads and mine returns

* Fixed the false entrance change when someone left the door open. Gardeners and road crews check the top of the recorded door from four angles. Phase 85 at 70 TPS checked 16 paid details, persistence and removal. A second step put the worker in a missing floor tile behind the closed door. The worker refused the wrong wood, spent one oak plank during a jump and left through the door, closing it behind them. Repeats passed at 354 and 353 ticks.
* For automatic hall extensions, survey the normal candidate facing the old door early enough to compare it. Road crews can inspect the other side or a closer pair of visible cells when a workstation blocks a lamp. The phase 66 test now offers its twelve cobblestone and two torches on road assignment because the foreman could spend them on tools while waiting for the shell. It also directs off-duty helpers out of the lane on foot. Three passes verified six connected path blocks, six shovel wear, four stones and two lights. The isolated fixture stocks the district crew and road supplies. See `.work/watch1-court10.log` through `.work/watch1-court12.log`.
* A dry stalactite three blocks above the takeoff tread was blocking Hades on the saved return route. The log recorded 95 failures at that stair before shutdown. An isolated phase 79 trial at 200 TPS reproduced the exact failure. After narrowing the check to hanging tips over the miner's own takeoff cell, Hades climbed from Y 55 to Y 63 in 173 work ticks with the diamond and stalactite intact. The ordinary broken route and low cobblestone ceiling passed in 204 and 473 work ticks. See `.work/watch1-drip-before.log`, `.work/watch1-drip.log`, `.work/watch1-open.log` and `.work/watch1-recheck.log`.
* The Gradle build passed with 760 Java tests passing and one skipped. A second empty-start phase 4 trial completed in 1,846 ticks. The same-save restart at 03:16 Eastern had zero human players. The new server loaded the tested JAR (SHA-256 starts `343B82F4`). All fifteen identities rejoined by 03:17:18 and the controller reconnected.

Live follow-up at 03:19 Eastern. Ares had logged 236 blocked routes from the same tile before the restart. He spent one oak plank at 03:18:11 to repair the missing floor beneath himself. A walk to the threshold reported failure but he made it outside, completed a porch task at 03:18:33, deposited eight dirt and left to hunt. Hades resumed mining, equipped copper boots and reached Y 37. His climb back to daylight remains to be verified. Poseidon died to an Enderman and respawned. Tide house entered survey again.

## December 20 · Survival work, Studio interiors and public chat

The live installation was reset **once** to a new save on its existing seed. The controller and rebuilt desktop came up with local Qwen 2.5 1.5B. All 15 players joined in Civilization mode with defense on. The owner requested deletion of the previous saves. After checking the new world ID, seed in the generated save and the active roster, the previous world and 26 matching checkpoint world folders were removed. Other seeds, including the seed 1 demonstration, were excluded. The first crew surveyed and graded a Hearth site, collected timber and crafted tools. All four miners held stone picks and axes at the same time. The leader circled a high bank on the timber return and two helpers reported waiting after failed trips. See the separate return tests below.

### Results on disposable servers

Windows, JDK 25, Gradle wrapper, Minecraft Java 26.4. All setup, locations, starting equipment and scoring specific to test fixtures stayed out of live gameplay. Timings are game ticks. Accelerated runs measure behavior, not a promise about time on a player's computer.

* **Trees.** Woodcutters approach uphill, clear witnessed natural leaves, reach limbs with paid supports, recover the steps, then check for drops under forks. The interrupted 14-high branched oak yielded 24/24 logs. The sparse treetop returned 19/19. Both left the protected post intact. A grove 86 blocks away, cancellation and full inventory recovery passed. In a 7,200-tick four-worker generated field trial, 21 trees finished and one was active. Workers picked up 119/120 logs. No abandoned trunks or floating cut logs were detected at cutoff. A ground log and seven saplings remained.
* **Diamonds.** Miners budget spare stone tools for ordinary rock, preserve iron for valuable cuts, prefer Fortune for drops and avoid trapping themselves under gravel. Two counted runs on the installation seed started Atlas empty. He surfaced with three and four diamonds in 22,405 and 14,621 ticks without dying. In a separate congestion test 15 loaded workers paid for one chest and deposited 960 cobblestone. Earlier cave attempts stalled or died. In a 9,600-tick autonomous trial all four miners crafted stone picks, the last by tick 6,976. Starter kits now take precedence over automatic wood donations and low-value pickups.
* **Returns.** Long surface trips can descend an open valley between high endpoints. They retain the usual sight checks, shaft avoidance and step limits. A fixture with a 19-block ascent, two paid supports and a twelve-block valley stalled at the near rim before the change. Athena crossed and reached home at tick 1,622 with all 16 logs and 49 planks, at full health. A failed return during house supply schedules a new approach.
* **Furnished Studio.** Use **Build in survival** for the actual generated schematic, then review it in Projects. Refused designs no longer silently export a frame. Pot contents, shutters, wood species, log axes, stripping, bed supports and cleanup are checked in the world. Three real Studio exports finished with 230, 238 and 315 exact non-air cells, with stock supplied. Three workers also finished Wrenwick Cottage in 12,771 ticks after harvesting 55 oak and 20 spruce logs. No finished timber, axes or benches were supplied. The crew crafted three axes and made doors, fences, stairs, slabs and trapdoors. All 238 solid or decorative cells and 154 required empty cells matched. This test supplied other ingredients including beds, lighting, glass, masonry, foliage, food and temporary dirt. The automatic settlement starter remains a separate, simpler build. Full empty-start sourcing of arbitrary Studio decorations is unproven.
* **Stronghold.** The search steps across the first bearing and intersects two observed Eye paths. It rejects poor angles, preserves an exit tread, seals visible water, tries a new shaft direction, opens doors and uses witnessed corridor floors to close in on a glimpse of a frame. On generated seed 20261217 from about 180 blocks away, the first bearing differed by 0.20° and two throws fixed the target at X 48, Z 1584 with zero measured block error. A strict trial with supplies and a diamond pick descended 92 treads, saw all 12 frames, counted three prefilled, paid nine Eyes and reached the End at 20 HP. This fixture supplied 14 Eyes at the start. The estimate alone does not give the portal room's location.
* **Other progression.** Added survival enchanting, brewing and potion use, including real fire protection and healing checks. An isolated portal and blaze arena yielded seven rods and a return trip. The separate End crystal order uses an equipped bow, actual arrows and observed sight lines. These stage tests do not demonstrate an autonomous run from spawn to killing the dragon.

### Follow-up checks

* **02:46:40 update.** Persephone installed the furnace and wall torch, bringing the live room to 9/10 and lighting it. Ares returned from an unsuccessful hunt with no game found within 66 blocks.

* **Live Hearth at 02:46 Eastern.** Apollo returned with timber, crafted the remaining details and placed the last 102 shell blocks in about a minute. The server verified 181/181 at 02:45:40, after dusk and without lighting. Verified separately at that point were 25/25 oak floor tiles, 7/7 porch trims and 7/10 furnishings including two barrels, a chest and a crafting table. Demeter successfully deposited seven oak logs. The garden had no receipts and its entrance check failed. Fourteen agents had completed at least one task since restart. Ares was still searching for food.

* **Deployment on the new save.** The server restarted at 02:37 Eastern with no human players present. The installed jar matched the tested jar. All 15 agents returned in Civilization with defense. Demeter and Apollo resumed at 79/181 without losing the first wing. Hestia completed a nine-step surface return at 02:38:29 and was later working at Y 104. Hephaestus got the Diamonds advancement at 02:40:20, carried three diamonds up from a Y −33 cave, then crafted and packed up at 02:42:44. Live inventory confirmed a diamond pickaxe at Y 90 alongside the wooden, stone and iron picks. The three gems went into the pick. No diamond chest delivery was claimed.

* **Low ceiling.** Hestia repeatedly reached the same overhead obstruction at Y 94. In a separate mine a cobblestone cap trapped a loaded miner at Y 55. The miner can now open a side step through exposed natural blocks without removing the cap. The capped test reached Y 63 in 476 ticks and the ordinary damaged stair took 199 ticks. Both kept the diamond. The final Java build reported 757 passing tests and one skipped.
* **Live construction.** The dashboard resumed the graded site with zero receipts. A safety interruption stopped the crew at 4/181. Daedalus joined at the next handoff, the crew reached 79/181, and the dashboard showed 25/25 floor cells. These are the automatic Hearth house measurements. The furnished Studio tests above ran separately.

* **Resuming construction.** A shutdown during floor preparation could leave zero frame placements even after grading. Projects now offers **Continue house** on a reviewed, interrupted compact or gallery site with zero verified placements. The server checks the saved foreman, layout and count, then waits for three available Civilization residents. In a supplied, generated hillside test the workers resumed at the identical location, kept the materials and finished 191/191 placements in 3,787 ticks including the simulated interruption. The separate 24-placement recovery finished 191/191 in 4,681 ticks. Both finished without lighting. The main Java build passed with 757 tests passed and one skipped, as did both main server smoke phases.

* **Final cottage audits.** A longer run reached 236 targets but a worker could not hit an exposed temporary support. The crew now checks reach and tries a different stance. Two more timber-gathering runs both finished construction in 10,406 game ticks with 243 placement clicks. Both matched 238 blocks, 154 air cells and 29 materials. The same non-timber ingredients were supplied as above.
* **Outside the fixtures.** On the live save a skeleton killed Hades during the return with his diamond at 02:14, before the stair fix was loaded. Delivery was never verified. A second isolated 15-player run on the owner's seed went 17,500 ticks at 131.4 TPS with no deaths, 3.2% idle time, seven stone picks, two iron picks, no diamonds and 4/181 house placements. Empty-start progression still varies substantially.
* **Movement.** The waypoint test now distinguishes a normal grounded sprint jump with a 0.42-block vertical impulse from an impossible horizontal step. The ridge run still failed its independent turning budget, 423.44 degrees against a limit of 420. Keep the turning check and reduce unnecessary steering.

* **Live mining.** After the first same-save update, Hades earned the Diamonds advancement and held one diamond. He left a separate pickup attempt marked unreachable, climbed from Y −53 to Y 55, then cycled between two failed return jobs. Artemis's loaded walk also circled the same treetop at Y 98–100. These led to separate fixes for a shelf pickup, a broken return stair and an uphill timber route that assumed it had to stay as high as the leaves.
* **Repeatable checks.** A gem in a tight shelf produced a failed pickup followed by incidental collection on a later walk. The new miner steps inward on its own verified tile. The pickup task itself recorded a receipt at 15 ticks, after 0.18 blocks of travel. A damaged-stair test returned Hades to Y 63 with the diamond in 203 ticks, previously 736. A timber carrier crossed a twelve-block valley, paid two supports and kept 16 logs and 49 planks in 1,619 ticks. Nine workers also passed the congested stair trial.
* **Housing.** The 15-player, 18,000-tick generated run from empty packs measured 3.4% idle time, one death, nine stone picks, three iron picks and a natural diamond for Hades at tick 17,922. The first house was still being built. A carpenter whose wall is reassigned can now gather requested timber for other builders. A separate starter survey on seed 8675309 had exhausted six viewpoints after checking 1,642 candidates. It now scores openings using the ground it already saw. New generated starts completed before nightfall on 8675309 in 2,000 ticks without lighting and seed 1 in 3,600 ticks with a torch. Spawn locations vary.
* **Studio cleanup.** A repeat found an outside dirt block after all targets were marked complete. Workers now hold the cell claim while collecting a broken support, recheck the cell before reporting success, remember which half of a door or bed was cleared and climb off furniture to fetch dirt. Wrenwick passed again with zero timber supplied in 10,579 and 11,232 ticks, including the outside cleanup audit. Three independent empty-inventory hut tests finished 83 placements in 4,130, 8,016 and 7,786 ticks. Each matched 82 exactly and accepted one tolerated state.

### Conversation

Eligible signed public chat goes to a small local classifier, including routed requests. Casual conversation can reach the local speaker without a mention, with recent turns and a consistent speaker. The server retains permissions, factual counts and typed job dispatch. Free-form model output cannot run commands. The isolated Qwen check classified four example messages and replied to three turns. Public chat is visible under Messages. Up to 500 records for seven days stay in a local SQLite store. A disabled, offline or overloaded model can still miss messages. Live signed conversation needs a human client.

The desktop and controller were checked on Node 24.24.0. All 91 controller tests and 163 desktop tests passed. The desktop production build passed. The native host passed 50 tests with five ignored, and the custom-protocol executable was rebuilt. See [the handoff](SESSION_HANDOFF.md) for test locations and remaining work.

## December 19 · Live-play fixes: plain requests, mining progression, owner house orders, the Nether

This round answered the first live session on the reset world (seed 7028296076307901882, 19:30–19:41). There, requests went unanswered, the founding Hearth house halted three times on a hillside, a Studio design was dropped, miners could not reach stone and Poseidon died in lava. Each fix was developed in its own worktree, then merged and re-tested together. Windows 11, i9-14900F, Temurin 25.0.5.1+2, Minecraft Java 26.4, Gradle wrapper offline with `--no-daemon`, Node 24.24.0, no model calls. Other smoke servers often ran at the same time. Fixtures are flat unless a line names the owner's seed. Nothing here has run on the owner's save yet.

Plain requests. Chat such as “get me diamonds”, “give me a stone pickaxe”, “give me wood”, “give me 32 oak planks” and “find diamond” always gets a reply now. Item words go through a closed vocabulary (`ItemNames`): plurals, articles, number words, one unique close spelling named in the reply, “wood” for any logs and “pick” for a stone pickaxe. When nobody carries enough, one free worker obtains it with survival skills and hands it over. `Procurement` re-plans after every real action: chop, craft at a grid or portable bench, quarry exposed stone, smelt with counted fuel, or mine. A player's request may interrupt work an agent chose for itself, never assigned work. House, finish and place phrases have routes, and any other unaddressed request gets a help list instead of “I couldn't match that order”. “Find” and “collect” diamonds are hand-overs that mine when nobody carries any. “Mine diamonds” is the crew's own diamonds job. Flat smokes 230–234 passed 3 of 3 each in the worktree: a stone pickaxe from an empty pack (894–909 ticks), 32 oak planks (856–890), 4 torches through a crafted, placed furnace and charcoal (1,340–1,346), carried stock (123–126) and 3 smelted iron ingots (828–846). On the merged tree, 230, 232 and 233 passed again. The step from typed chat to the chosen worker has parser unit tests only, because fake players cannot hold a request permit. Mining routes have no smoke.

Mining progression. Miners now dig a three-block staircase down through soil where they stand, instead of searching for exposed rock or walking to old reports up to 128 blocks away. Copper waits until the iron pick, one blocked face no longer sends a miner back up the stair, and a non-miner with nothing to do continues the miners' plan. `:server:smokeRealStart` (phase 225) runs 15 empty players at the natural spawn of the owner's seed for 12,000 ticks at 100 TPS, with normal difficulty and spawn protection. Baseline: 2 of 15 stone picks (first at 9,629 ticks), no iron, 75 failed mining tasks. Four runs of the final code: 4–9 of 15 stone picks (first at 2,491–4,927), 0–2 iron picks (first at 7,578–11,468), 18 failed mining tasks per run. One death in four runs (a skeleton), none from lava or falls. Wood remains the bottleneck: only 4–10 of 15 made a wooden pick. Note that digging where they stand leaves staircases in open fields outside the yard and settlement margin. The counted `diamonds` job (1–64, default 3) reached an iron pick from empty in about 10,000 ticks and Y −40 in `smokeRealDiamonds` (226), but no diamond: deep cave gaps (“no dry bridge approach”), a dungeon and sculk stopped it.

Lava. Poseidon's death had two causes. A cave step left him beside lava nobody checked for, and the surface escape only knew how to swim in water. Now a miner with visible lava within two blocks stops cutting, abandons the heading and walks back along its own tunnel until it is at least 5 blocks from the lava (8 in the Nether). The original one-tread retreat failed `:server:smokeLavaFace` (227) on the merged tree: the lava kept spreading after it was seen and reached the next attempt. With the longer retreat (`LavaClearance`) it passed 3 of 3, with full health each time. Cave steps never land beside visible lava, and a player already in lava heads for the last dry tile it stood on. That last reflex has never triggered in a run.

JVM crash. In 3 of 4 fifteen-player runs, Temurin 25.0.5.1+2 crashed the server thread with EXCEPTION_ACCESS_VIOLATION, reading 0x20 inside C2-compiled `PickupRoute.approach`. The method is plain Java, so this is treated as a JIT fault. Every server launch, `runServer` included, now keeps that one method interpreted (`-XX:CompileCommand=exclude`). `-Pc2Workaround=false` turns it off to check a newer JDK. With it on, 3 of 3 runs finished.

Owner house orders. In Civilization mode the crew starts its founding home as soon as it joins: a Hearth house with more than ten residents. While that was active, Projects silently dropped a design sent from Studio, and “build a house near me” went to the same starter path. Now Studio's Build in survival stays enabled, and Projects offers Replace ‹project› with one confirmation; placed blocks and receipts are kept. `olympus project replace` does the same from the console. “Build a house near me” builds the owner's newest `Studio-*.schem` with up to five free residents. It goes on the levelest mapped ground within 12 blocks ahead, or else a rotating Tide, Briar or Hearth cottage. “Build a starter base” keeps the three-agent shelter. A failed grade, supply, floor, column, wall or roof step restarts only that step, up to four times per receipt. A body standing on a builder's stance moves the builder one lane aside; that occupied stance was the live `UNREACHABLE`. “Finish the house” resumes stopped schematics and any halted house from its receipts. On disposable worlds from the owner's seed with supplied kits, the worktree runs were: 240 3 of 3 (191 of 191 receipts, 3,583 ticks); 241 3 of 3 (258 of 258 targets, 250 exact, five workers); 242 3 of 3 (replaced at 24 receipts, resumed to 191 of 191); 243 1 of 1. All three passed again on the merged tree. Every owner-seed site chose foundation piers, so the new grading and floor retries have not run in a smoke. The technical-farm line at 19:30:44 was the reply to a console preview command, not a broadcast.

The Nether. `nether_portal` builds and lights a 4 × 5 portal in the Overworld from a diamond pick, a water bucket, an iron ingot, and lava and gravel in view. It pours water on lava, mines the obsidian, digs gravel for flint and crafts flint and steel. `blaze_rods` (default 7, 1–64) crosses a lit portal and finds a fortress by sight. It fights blazes from a standoff with shield, bow and sword, picks up the rods and walks its trail home. Nether walking keeps one cell from seen lava. Flat fixtures, seed 20261217, 75 TPS, in the worktree: `smokeNetherPortal` (180) 4 of 4 (2,690–2,714 ticks, no damage); `smokeBlazeRods` (181) 3 of 3 (4,310–5,953 ticks, 7 rods each, damage 0–15.5, no deaths). Both passed again on the merged tree. Neither has run in a generated Nether or a real fortress.

Woodcutting. Live, workers left floating top logs, jumped in place (Hestia) and searched for wood for minutes while teammates cut far away. The root cause was sight: leaves blocked every sight ray, so the top of a trunk under a dense crown was never seen and never cut, although leaves are cutout blocks a player sees through. Now `Sight.throughLeaves` spots logs through leaf blocks, never through wood or stone, so the whole trunk is mapped from where the worker stands. Breaking still aims normally. A worker punches the natural leaf in front of a log it can see but not swing at (`LeafShake`: visible, in reach, outside yards and builds, five leaves per trunk), then cuts it. A log still hidden from a side stance sends the worker into the column it cut, where the swing is straight up. A log out of reach from there uses the existing trunk lift: the worker places a log from its own inventory under itself, climbs, cuts, and breaks those steps on the way down. The earlier “look up the shaft” stage was removed. A stack resting on leaves is knocked down with a real aimed swing, a stack nobody could reach is skipped by the whole crew with a growing backoff, and a search that has found nothing follows a teammate's fresh pickup report after 300 ticks. `HopGuard` turns four takeoffs from the same spot within 200 ticks into a navigation failure, so the caller picks another stance instead of bobbing. `:server:smokeTimberField` (phase 220) runs four empty workers on the owner's seed at priority wood for 7,200 ticks at 60 TPS. Five baseline runs (a05dd78): 4.04 logs per agent per game minute, 44% of touched trees felled completely, 12.0 floating logs, 53.6 failed tasks, 56 still jumps (two traced runs). The tree worktree alone (three runs): 5.51 logs per agent per minute, 82% complete, 5.7 floating logs. One run on the merged tree: 6.04, 20 of 25 complete, 10 floating. Seeing through leaves without the leaf punch made it worse (one run: 9 of 24 complete, 15 floating), because seen logs were swung at through leaves and skipped. Four runs of the final code: 4.08–5.42 logs per agent per minute (mean 4.74), 74 of 83 touched trees complete and the rest still being cut. Three runs left no log on any tree; the fourth left 13, from two large branching oaks on a hilltop. 15–26 still jumps per run, mostly while picking up saplings, which are more common now that more leaves are broken. No deaths. Wood per minute is lower than the tree worktree because finishing the tops takes time. `smokeForestry` (phase 62) was already flaky: 2 of 3 on 0434b73.

Getting to the End. `ender_pearls` (default 12, counted), `eyes_of_ender`, `stronghold`, `end_portal` and `enter_end` let a worker do five things: hunt endermen from a roofed 3 × 3 stance, craft eyes in the 2 × 2 grid, follow thrown eyes by sight, fill and light a portal, and step into the End. Shipped code never uses the server's structure lookup. In the worktree, fixture portal rooms were lit 3 of 3 times and the worker reached the End 3 of 3 times. Three generated-world searches on seed 20261217 each read the first bearing 0.20° off and dug within 3.9–8.4 blocks of the stronghold. The stair down has not yet reached the stronghold: an aquifer above it flooded the stair at Y 34–35 every time. On the merged tree, the results were:

- `smokeEnderPearls`, `smokeEndPortal`, `smokeNetherPortal` and `smokeEndCity`: 1 of 1 each.
- `smokeEnterEnd`: 2 of 3. Once, two far frames had no seen stance.
- `smokeStronghold`: 0 of 2. Both walks stalled 20–60 blocks short in forest. Eyes thrown there went out of view, so the flight was never classified, and the eyes ran out or time did. The worktree's 3 runs had read the second throw as near the target. Other smoke servers were running on the same machine at the time, which slows chunk loading. That may explain the difference, but it has not been checked.
- `smokeBlazeRods`: 1 of 3, after 5 of 5 before. No code on its path changed since then. Both failures came after the shield wore out: blaze fireballs near the portal wounded Atlas once and killed him once.
- Unit tests: 706, with 1 skipped. Desktop 153 of 153, native 50 passed with 5 ignored.
- `smokeTest`, `smokeCombat`, seed-1 wilderness and `smokeRequestPickaxe`: passed.

Studio interiors (ADR 0028). The owner saw a Studio cottage with no bed, a blocked door to its second building and bare rooms. The causes were in `designer.ts`:

- There was one fixed bed spot, skipped without notice when a tower took it.
- Outbuildings were never furnished.
- Each outbuilding sat 2 blocks behind the house with its door facing the back wall, in a gap that filled with sills, plinth stairs and flowers.

Concept designs now furnish every room from closed kits (`interiors.ts`): five palettes, including a modern palette with an accent colour per room; five floor patterns with contrasting edges; and kits for lounge, dining room, bedroom, kitchen, library, bar, workshop and garden. The kits include stair-and-trapdoor sofas, long tables with place settings, a bar with stools, book walls, planters, a sunken pool, double beds and hanging lanterns. Every piece keeps its room walkable. `audit.ts` checks every design for a reachable bed, clear doors and doorways, and a walk from the street to every door before preview or export. A failing design shows its reason in an alert and the survival frame instead.

The model only names a palette, a floor and up to three rooms, all from closed lists, and the desktop composes every block. Results over 672 surveyed designs:

| Measure | Before | After |
|---|---|---|
| Designs with no reachable bed | 27.1% | 0 |
| Designs with a blocked door | 7.7% | 0 |
| Doors you can't walk to from the street | 6.4% | 0 |
| Furnished cells per 100 floor cells | 8.4 | 64.9 |
| Distinct interior block types per design | 8.6 | 28.0 |
| Lit ground doors | 26% | 98.8% |

The Minecraft 26.4 block registry check passed 216 exports with no unsupported blocks. The old code had 178: lanterns under slabs, covered dirt paths and loose ladders. No agent has built a new concept design in game yet, and the reference look has only been judged from flat renders.

Movement from minecraft-pathfinding (ADR 0029). We studied the MIT `@nxg-org/mineflayer-pathfinder` and ported two ideas, not code:

- A long walk plans its next leg while walking the end of the current one (`LegRelay`). It uses the same search, exclusions and budget over terrain seen from the walking body, and walks straight into the new leg from its first tread.
- On long, open, level lanes it has seen, a well-fed sprinter sprint-jumps when `Stride`'s vanilla-physics arc plus braking room fits. That is about 7 m/s against 5.7 m/s sprinting.

In its worktree, `:server:smokeNavBench` (three runs each, same crowd outcome) went from 3,907 to 3,656 ticks, 546 to 426 stationary ticks and 135 to 120 restarts, with 18 of 18 arrivals and no damage. Individual courses: long110 539 → 444, open40 148 → 125, wall 362 → 317, pocket 426 → 379. Descent (225 → 233) and pillars (189 → 195) are slightly slower. The wood benchmark was unchanged, at 5.33 → 5.31 logs per agent-minute. We rejected hidden terrain reads, digging or placing as path moves, parkour and wall-clock search budgets.

Integration. On the merged tree: `gradlew.bat build` passed 686 unit tests (one long-standing skip); desktop `npm test` 153 of 153; controller 90 of 90; `cargo test --locked` 50 passed and 5 ignored; the Studio check passed. A full smoke pass ran on the snapshot before the leaf change. Of 50 tasks, 49 passed, including `smokeWilderness -PwildernessSeed=1 -PfastProbe=true` 3 of 3, every house, request, Nether, End, schematic, farm, flight, combat and navigation suite, and `smokeLavaFace`. The failure was the flaky `smokeForestry`. After the leaf change, the tree and core suites ran again and all 13 passed: `smokeForestry` 2 of 2, `smokeWoodPool`, `smokeTest`, `smokeBase`, seed-1 wilderness 2 of 2, `smokeSalvage`, `smokeRequestPlanks`, `smokeRequestPickaxe`, `smokeNavBench` (18 of 18), `smokeSchematicGather` and `smokeRealStart`. That one 15-player real-start run reached 8 of 15 wooden picks, 5 stone and 1 iron pick, with no deaths.

## December 19 · Combat, movement, everyday behaviour and new survival jobs

This round added thirteen features in parallel, each developed in its own isolated worktree and then merged and re-tested together on disposable worlds. None of it has run on the owner's save yet. Every result below comes from smoke fixtures on flat or geometry test worlds unless a line says otherwise. Windows 11, JDK 25.0.5.1, Minecraft Java 26.4, Gradle wrapper offline, Node 24.24.0, no model calls.

Movement. `Sweep` checks a swept corridor so walks take straight runs instead of cell-by-cell hops, `Walk` stretches legs up to nine blocks and steps aside in crowds, and waypoint search runs five cells a tick. The new `:server:smokeNavBench` course (phase 92) went from 16 of 18 arrivals to 18 of 18, stationary ticks fell from about 1,150 to 546, restarts from about 220 to 135 and pillaring from 494 to 189 ticks, with no damage. The narrow stair queue got slightly slower, 622 to 646–666 ticks.

Combat. Every hostile in sight within 24 blocks is attacked, busy or idle. A shared crew board sends one fighter to an ordinary mob and two to a dangerous one; two more join only on a call for help. Workers block with shields, wear carried armor, use bows at range, craft a stone or wooden sword from their own materials when unarmed, punch only weak mobs bare-handed and lead strong mobs to an armed teammate. Wardens, withers, elder guardians and the dragon are never engaged, and neutral mobs only after they attack. A worker too weak to meet a creeper now breaks contact past 17.5 blocks toward an armed teammate or back toward its start, and a meal under way finishes unless a hostile is close or a creeper is swelling. `:server:smokeCombat` (phase 84) now runs neutral restraint, bow, shield, pack, creeper, stop, assist, arm, fist, kite, wounded and a midnight camp. The wounded stage failed on the earlier code (a creeper was led past 48 blocks and no meal finished) and passed 5 of 5 after the fix. `:server:smokeCombatLoad` (phase 140) cleared 24 mobs with 15 workers in 234–319 ticks with no deaths, at most two fighters per mob without a call, and about 5.5–8 ms per tick during the fight.

Everyday behaviour. Each agent has stable habits derived from its id. Idle and waiting agents look at people within eight blocks, glance at each other, take small checked steps, greet the owner once a day and answer chat after a short reaction delay. In `:server:smokeHuman` (phase 120) the share of free time spent frozen fell from 0.919 to 0.04–0.07, the longest frozen stretch from 4,691 to 100–149 ticks, and distinct small-talk replies rose from 6 to 21 of 24 with no verbatim repeats. Sleep is a group decision against the real `playersSleepingPercentage`: if any needed player stays up, including anyone mining, fighting, on a food trip or on a gunpowder or phantom order, nobody goes to bed and free agents take a night job (torches, a short quarry or a patrol). With the fixture owner in bed all four agents slept and the night skipped.

Food and drops. A hungry worker with no food and no donor walks an outward search up to 120 blocks, kills at most two wild adults (never penned, named, leashed or the last two of a species), cooks at a furnace or a field campfire it crafts and packs up, eats and carries the rest home. The field trial travelled 365 blocks, 96 out, and raised food from 8 to 16. Signed chat such as `@Atlas get 8 bones` starts a counted mob-drop order for bones, arrows, string, spider eyes, rotten flesh, gunpowder, slimeballs or phantom membranes; membrane orders keep the worker awake until phantoms come. `:server:smokeDrops` (phase 130) collected 5/4 bones (overshoot reported), 3/3 string, 2/2 spider eyes and 1/1 membrane.

Creeper craters. Blasts near home are recorded and an idle worker refills them bottom-up with owned blocks from the same ground layer, digs extra dirt outside the settlement when short, opens and shuts a house door to reach a blown floor and reports in chat. Player-dug openings stay open. `:server:smokeCraters` (phase 100) filled 131–135 cells with every column walkable.

Swimming and flight. Walks swim a visible lake or river when the far bank is nearer than the way around, sprint-swim at the surface, dive and return with air, and climb out on a flush bank. A worker carrying an elytra and rockets flies Overworld trips of 150–2,400 blocks with a planner built on the vanilla flight physics, picks a visible landing spot, goes around if it is blocked late, lands early on worn wings and lands first on an owner stop. A 330-block flight took 14.9 seconds with four rockets and landed one block from the pad; every swim and flight trial took zero damage.

End city. `end_gateway`, `end_city` ("get an elytra") and `end_exit` let a worker pass a gateway with a pearl, cross the void one checked cell at a time, breach an End ship, fight the shulker, take the elytra, its frame and chest loot and walk its own blocks home. Generic fight and retreat movement is suspended during End jobs because it does not check for the void. Three fixture raids returned the elytra with no damage. Getting to the End is still manual.

Technical builds. Projects › Technical builds and a model contract generate four closed designs: a creeper farm, a spawner XP farm around a spawner an agent actually saw, an observer sugar cane farm and a cobblestone generator. Approval writes a Sponge v3 schematic. With test-only fixture placement the creeper farm made 51–64 gunpowder in 12,000 ticks, the spawner farm 27–30 kills and about 200 XP in 6,000 ticks, and the generator put 16 of 16 drops in its chest. **Preview for a crew** hands an approved farm to the Blueprint library; a spawner farm always builds around its own spawner.

Chat triage and Studio. Unanswered public chat can be categorized by a local Ollama model (ADR 0023). The design studio composes a new house from a closed concept on every Generate, across seven archetypes, and can ask GPT-6.3 Astra for the concept on the owner's opt-in plan (ADR 0024). **Build in survival** sends a Studio design to Projects for the general schematic builder's feasibility check.

General schematic builder. Any Sponge `.schem` (versions 1–3), structure `.nbt` or `.litematic` file up to 512 × 384 × 512 now previews with a survival feasibility report (buildable, needs supplies, not buildable, materials and an effort estimate), and one to fifteen free workers build it from their own inventories by clicking real faces (ADR 0025). Workers clear the site, build each column bottom-up, climb dirt pillars and may step from one onto a roof, gather logs, cobblestone, sand, dirt and wool, craft and smelt from those, fetch only their own share, hand a target to teammates after three failed searches, take down the workbenches they set up and resume from saved receipts after a restart. Nothing is substituted automatically; `olympus substitute <block> <replacement>` changes the plan and its fingerprint. On the merged code phase 93 had stopped at 240 of 243, phase 94 at 54 of 83 and phase 96 had left a grass block. After the fixes 93, 94 and 96 passed 12 of 13, 12 of 12 and 14 of 16 runs across the last code stages and 2 of 2 each on the final code. `:server:smokeSchematicLarge -PschematicTicks=24000` (phase 95) verified 3,374 of 9,090 hall targets in its budget, 168 per minute, against 3,331 before the merge; without a budget it still stalls on deep interior cells. Studio **Build in survival** and Technical builds **Preview for a crew** both hand their file to this report.

Integration. All thirteen features were merged into one tree. On that tree the clean build ran 641 server unit tests with one skip and no failures, the controller and desktop suites and the Studio compile check passed, and the native host passed 50 tests with 5 ignored (its code has not changed since that run). Before the last two fixes, the merged tree also passed navigation, swimming, flight, glide, shore, idle behaviour, End city, shelter and the repeat suite; a full smoke rerun on the final tree was in progress at this commit. Smoke timings come from shared-machine runs and are noisy.

## December 19 · Tool upgrades, player requests and Studio plots

Agents keep the strongest usable ordinary pick and axe, decline redundant crafting, skip lower-tier spare drops on general salvage runs and stow ordinary extras in accessible crew storage. Personal death recovery still takes priority. The tool planner can quarry stone, smelt for iron and spend three diamonds on a pick. See [supply requests](DECISIONS/0022-supply-requests.md) for signed chat, permission checks and limits. Studio starts with a resizable 19 × 34 survival footprint. It accepts a saved plot, dimensions and a brief with immediate progress and a result or validation error. The local house rules handle timber, masonry, layout and style. Some estate ornaments remain export-only.

The survival builder can chain up to four verified placements per tick from one stance. Walking, targeting, inventory costs, support and collision checks still apply. In isolated supplied 8 × 7 runs, 343 placements including 11 furnishings took 2,798 work ticks with volunteers and 5,882 solo. The preceding runs used 3,711 and 6,524 respectively. These are individual runs. The interrupted gallery completed 306 of 306 in 3,119 scenario ticks. Athena can retry the retreat from an already verified entrance without reopening the door. A separate run with the returning foreman inside the unfinished wing exercised the recorded door and finished 306 placements in 3,219 scenario ticks.

Windows, JDK 25, Minecraft 26.4, offline wrapper and disposable installations with no model calls. The clean build had 479 unit passes and one skip. The repeat suite passed phases 1 and 2 in 417 and 1,782 ticks. The three-agent empty shelter used 1,854 scenario ticks for 32 placements. At a 100 TPS target on seed 1 one run finished at 170, 70, 160 with lighting in 2,430 ticks. Another halted at a canopy wood report. After adding an alternate survey, a run at 161, 71, 150 finished 31 blocks without lighting in 2,330 ticks. The varied sites do not establish a repeated pass at that specific canopy. The supply fixture deposited 76, delivered 64, advanced through four pick tiers and stored four spares in 159 work ticks. The signed human event still needs an in-game player check. The three-container test repaired a two-deep entrance with two carried dirt blocks, consolidated 39 credited planks, retained two private planks and deposited 834 blocks in 353 work ticks. The meal handoff passed in 151 scenario ticks.

The one-health, zero-food ascent fixtures rose five blocks at Y26 and Y98 in 184 work ticks each, using a real pick. The pocket variant spent one support and took 166 ticks. The high-ceiling cavern took 176. A worker trapped below open sky climbed onto the rim in 177. These cases test emergency movement under normal survival rules. Recovery keeps failed landings across successive food approaches. See [test instructions](TESTING.md) for the individual probes. Desktop tests passed 131, controller 69 and native host 48 with five ignored. Vite reported its large-chunk warning.

The daylight food search remembers eight recent stops, including the meeting point. It can keep exploring for up to 1,200 ticks after visiting the house. It still checks for a donor, food drops and safe hunting opportunities. The final build passed 480 unit tests with one skip. The isolated ravine, meal and room runs passed again in 189, 152 and 366 scenario ticks.

## December 19 · Open crews, forest cleanup and survival recovery

The saved Hearth gallery stopped at 195 of 356 placements when a safety interruption cancelled the existing entrance check. The scheduled retries ran out and the desktop required the original crew. Danger now has a separate retry path. The server and dashboard can recruit a replacement while the original worker eats, fights or retrieves drops. A verified finished wing needs no worker. Custom Studio crews can start with one to fifteen named workers. Other free Civilization residents can fund a reachable placement, contribute a gallery column or bring wood. See [the decision](DECISIONS/0021-open-crews-and-repairs.md) and [playing instructions](PLAY.md).

Isolated server results on JDK 25 with no external AI follow. Counts are server ticks on disposable fixtures with accelerated probes where enabled. They do not predict a live completion time.

- Two launches per direction restored the west wing at 188 and the east wing at 215. Each second crew had two active builders and reached all 309 placements. The separate interrupted Medieval gallery finished 306 of 306 after the ridge return. A fourth carpenter paid for new gallery frame cells. A supplied 8 × 7 custom hall finished 343 paid cells including 11 fittings in 3,711 work ticks with an extra contributor, and in 6,524 ticks with Atlas alone.
- The interrupted forked tree yielded 19 logs on a one-log order, returned the worker to the ground and preserved the decorative post. Replanting avoids known home sites. A worker collected all five stacks on a stepped slope in 246 ticks. Another recovered a briefly occluded pick while three protected drops stayed untouched.
- Three marked empty field furnaces returned to inventory. A stocked furnace remained. The unmarked one stayed until a single targeted request. A real creeper blast led to a paid repair while a neighboring player opening stayed open. A separate defense probe escaped a fuse, landed three strikes on another creeper, retreated 7.61 blocks and resumed gathering.
- At zero hunger, a worker hunted, picked up and ate beef, reaching three hunger in 313 ticks. Other runs exercised a moving cow, a sheep, pigs in daylight and at night, a cooked chicken meal and an emergency raw chicken meal. Named, young and penned controls survived.

The repeatable empty-inventory shelter, generated-world shelter, Java build, controller and desktop tests, native tests and desktop bundle passed. On seed 1 with the accelerated probe, three empty inventories produced all 32 placements and a torch at 170, 70, 166 before nightfall in 2,300 work ticks. In a separate long recovery test a worker stopped for food, resumed the same job and picked up all five items after walking 66.62 blocks. [Testing](TESTING.md) lists the probes. The owner world and live processes were left intact.

## December 19 · Exact footprints and furnished Studio houses

**World → House → Use whole area** passes the saved rectangle into Studio. Width and depth are independent, including even sides. A 34 × 19 plot with its northwest corner at (0, −34) uses center (16, −25). The editor also accepts a 19 × 34 house. A linked plot has to fit the chosen orientation. Studio, Projects, the local export and the Astra request carry the same dimensions and chosen materials. See [the custom hall decision](DECISIONS/0020-custom-halls.md) and [player instructions](PLAY.md#build-to-the-size-of-a-saved-area).

Custom jobs combine flooring, shell, lighting, storage, seating, workstations, beds in larger rooms and pitched roofs. The three traditional editions keep their established sites and separate furnishing jobs, with a new installed count and supply work for missing exact parts. A completed shell alone cannot establish that its room was furnished. The placement checks no longer accept a different wood or a fallback window for a named material.

The desktop and server independently produced 3,628 paid cells for 19 × 34, including 646 floor blocks and 147 interior items. Reversing the sides produced 3,467 paid cells and 131 interior items. An isolated flat 8 × 7 build with three stocked workers placed 343 items in 3,567 work ticks at 100 TPS requested. The probe compared every paid item, explicit block state, door top and total debit. Both the ladder approach and travel over the roof were exercised. The default Studio smoke probes separately observed 10 indoor placements in the Hearthwest cottage and six each in the gallery and manor. These checks use test worlds and do not describe the owner's current build.

Three workers finished both large orientations on isolated flat grass at 320 TPS requested. The 19 × 34 Hearth build took 30,237 work ticks and the 34 × 19 Tide build took 44,797. Every planned placement matched its item and specified properties. The combined stock debit matched the order in each case. The larger tests replenished stock in the test harness and exclude gathering time. The permanent 19 × 34 test also checked the bed heads. The latest compact run finished in 3,554 work ticks. The three-worker empty-inventory shelter passed again in 1,909 total ticks.

The Java build passed with 469 tests and one skip. The controller passed 69 tests, the dashboard 126 and the native host 48 with five ignored. Both the frontend production build and the development dashboard executable built successfully. Local UI checks exercised the saved plot, dimension swap and roof cutaway.

## December 18 · A shared neighborhood and work beyond the front door

The local owner can ask for work at their current position. The server records the position and facing, offers Astra a relative map and safe choices, then validates the selected groups before scheduling them. See [district work](DECISIONS/0019-district-work.md) and [what to say](PLAY.md#extending-a-settlement). Up to five outdoor workers can build different sections alongside a single Studio house crew. This first pass connects existing homes and adds outdoor features. It does not generate a whole multilevel city. Named plans can be edited in World and Projects.

Each resident samples up to 24 eye rays per tick at a range of six chunks. Up to 12,288 first hits per observer expire after 1,200 ticks. Reports can point a worker toward a tree or an exposed ore. Workers still verify targets in person. Blocked approaches can backtrack, climb, add a carried support or seek another viewpoint. A failed return from a mine no longer holds every other worker's turn. Miners leaving protected spawn seek open ground before trying another shaft. Residents make their own tools, ask for food and can meet a neighbor partway, hunt or search for a fallen meal.

Measured in disposable Java 26.4 worlds with JDK 25 and local test fixtures only.

- The district scenario logged two simultaneous road workers. With a simulated planner response, Apollo placed and paid for three bridge boards and crossed the gap. The 1,188-tick run tested the controller and server boundary. A live Astra district selection remains to be measured.
- Three empty players finished 32/32 lit in 1,856 ticks. The generated seed 1 wilderness shelter reached 31/31 without light in 2,328 ticks. Fifteen empty residents finished 181/181 unlit before dark on seed 1 in 10,040 ticks.
- The far-tree test recovered four logs from a tree 86 blocks away. The crew reported exposed iron at 84 blocks while hidden ores stayed undiscovered. Nine miners cleared the staircase in 682 ticks. The meal and field relief tests took 231 and 1,312 ticks. Demeter recovered from 2 to 7 health with food.
- A saved roof can have two posts above a board or masonry plinth. The restart probe built all 309 positions and collected all three temporary ladders in 2,212 ticks. The meadow handoff scenario recorded two donors, three logs and four planks, with 16 planks after milling. It took 406 ticks.

On the live reset save the gallery resumed at 96 of 359 and reached 195. Atlas recovered all three ladders. An early 51-second sample found changed positions for 15/15, including miners retrying unproductive branches. After the protection fix, Hades and Orion both traveled to surface reports and mined stone. Artemis and Hestia physically delivered 14 oak logs and 72 oak boards. Twelve residents moved over the next sample. The other three were a supplier accepting deliveries, a foreman awaiting timber and a wounded resident. Food requests remained unfilled at that observation.

The local clean build recorded 457 passing unit tests and one skip. Node 24 recorded 68 controller and 120 desktop tests passing. The native suite passed 48 with five ignored.

Next measure sustained food production and material delivery through a full second-house shift, then persistence of district orders and independent house crews.

## December 18 · Studio rooms, household stock and returning to work

The Studio compiler now checks 18 designs including their rooms and planted approaches. The builder lays paid boards over the footprint by lifting the soil and replacing it with the specified floor. New commissions choose local species at design time or honor explicit materials. Supply, milling, trim and saved projects preserve named wood. Older structures retain their original coordinates. Projects uses the same 3D view as Studio and distinguishes work still owed from installed fittings. See [design decisions](DECISIONS/0016-studio-survival.md). The dashboard’s Inventories view shows 36 slots, worn gear and hands across the crew. Greetings no longer append a work report.

Isolated local Java 26.4 probes on JDK 25, with test fixtures kept out of play, measured the following.

- Fifteen residents starting empty on generated seed 1 completed 181/181 Hearth positions before nightfall in 8,538 ticks. Lighting remained outstanding. An earlier run on different ground exposed an escape problem after 181 placements. In the new blocked-exit probe Athena landed alongside the obstruction with full health. A separate three-agent test completed the 32-position basic shelter and the seed 1 wilderness case still finished.
- Supplied flat sites completed 181, 359 and 669 placements respectively, plus 25, 33 and 67 floorboards. The glazed Gallery used 20 panes and 40 stone bricks. The Manor included 76 deepslate stairs and 48 slabs. A synthetic site planner run completed 359/359. These counts exclude independent fitting work.
- A full miner returned home using one carried support and 39 sprint ticks. A second miner took two diamonds and five redstone before extending the tunnel. The 58-block timber search preserved the protected tree. The seven-block crown test recovered one log and removed the dirt step. The treetop exit took 95 ticks with full health.
- A crossbow encounter recorded 45 ticks of shielding. A separate patrol probe recorded a hit and return to work. Three registered boxes consolidated 31 contributed boards and accepted eight more, preserving two private boards. The full-pack test transferred 834 items, freeing 13 slots. See [household supplies](DECISIONS/0017-shared-storage.md).

Those probes do not establish completion time or access to distant species in the live valley. The next benchmark is a saved, partially paid job in uneven terrain, including finding the remaining species and unloading the miners after an interruption.

## December 18 · Studio survival, 15 residents and the fresh valley

[Studio editions](DECISIONS/0016-studio-survival.md) now supply both the desktop preview and the survival builder. Projects uses the Studio renderer with an optional isometric inspection view. A launch with a design grant can ask Astra to select an edition against relative terrain, consider a measured site or return a draft without touching ongoing construction. Local generation and export have no count limit. The full estates and chalet remain file exports.

The first live 15-player run started at 21:21:52 Eastern with empty inventories in the reset world. The launcher kept authentication, the owner list, operator access and the original seed. A real GPT-6.3 Astra review selected the east-facing Hearthwest cottage and ten support planks from the surveyed valley at 21:22:34. Atlas finished the opening before the last timber deliveries. Poseidon and Ares worked on separate walls. The structure reached 191/191 at -13, 94, 17 at 21:32:49. The shell finished after dusk without lighting. Artemis’s next shift recorded 19 interior placements, including a chest at -12, 94, 19, barrels at -11, 94, 18 and -12, 96, 18, and three oak slab shelves. The chest had a verified empty observation. The ledger kept both unopened barrels separate. This run preceded the early cottage wall and additional draft and slate changes.

### Isolated evidence on Windows, Java 26.4, JDK 25 and Node 24

- The 83-block timber route took 1,215 ticks against 1,641 in the earlier run. The 309-position rustic build took 2,800 against 4,200. A glazed 520-position manor with both roofers active took 4,400 against 6,900. See `.work/pace-before.log`, `.work/pace-range.log`, `.work/pace-parallel.log` and `.work/pace-briarwest{2,3}.log`. These are matched single trials on a stocked or prepared flat fixture. They measure simulation ticks.
- At a target of 100 TPS the Studio tests confirmed the 181-position Hearth, 293-position Tide and 520-position Briarwest. The headroom checks counted 25, 36 and 71 clear three-high spaces respectively. The slate Manor required 135 raw cobbled deepslate to place 60 stairs and 70 slabs. The fixture reconciled the leftovers and checked every stair direction. See `.work/studio-slate.log`.
- The offline controller integration returned the preview, measured site vote and a separate Manor draft during construction. The Tide Gallery finished 293/293 in 2,800 build ticks, 2,843 for phase 64. See `.work/studio-draft-link.log`. No external model ran in the tests.
- Delaying the east and west carpenter separately produced 11 and 10 receipts in the supply phase at tick 700. Both runs completed 181/181, in 5,221 and 5,718 ticks including the deliberately delayed inventory. See `.work/studio-first-west2.log` and `.work/studio-first-east2.log`.
- Earlier generated 15-agent trials with empty inventories finished 181/181 on seeds 1 and 8675309 in 9,542 and 15,547 ticks respectively, with 14 log carriers and three or four stone picks. Both shells were unlit. The second settlement required several changes of site. The test deadline and founding success do not establish automatic completion of every future house. See `.work/pace-seed1.log` and `.work/pace-colony.log`.

## December 18 · Shared storage

The world now retains crew container locations, inspection times, ordinary item counts, protected item counts and verified donations. [ADR 0017](DECISIONS/0017-shared-storage.md) describes the ownership checks. Projects shows the remaining bill alongside verified stock. World labels chests and barrels. Builders can collect donated timber or roof stone from nearby stores and then budget the actual contents of their packs.

Phase 29 on the flat fixture with three empty inventories and a target of 75 TPS passed in 4,125 ticks. Hermes placed the starter's outdoor chest and deposited four oak planks. The ledger showed exactly four verified boards at that position. The crew also stored planks in the newly fitted pantry. After moving the placement check into the shared placement action, the water delivery and sorting control passed in 1,142 ticks. See `.work/stock-lock.log`.

Shutdown now refreshes the final storage sample. After the phase 64 probe, the desktop schema and Projects calculation accepted the offline export and counted two shared birch planks in the pantry. The edited chest still listed three boards and eight cobblestone with no shared credit. The second barrel remained unopened. See `.work/stock-export.log`.

On Windows with JDK 25 and the isolated Minecraft 26.4 flat fixture at a target of 100 TPS, phase 64 finished the 181-placement rustic house, fitted the interior and tested shared storage in 4,265 ticks. Atlas and Hermes contributed eight cobblestone and eight birch planks while the guest's diamonds stayed untouched. The 105-tick stock check included Athena walking inside, collecting five boards, securing the door, refusing to spend a replaced stack and moving four boards into and two out of a pantry barrel. The fixture round-tripped the saved ledger and chest metadata. The separate guest replacement fixture finished in 4,309 ticks. Phase 13 checked explicit handoff in 153 ticks and phase 44 checked delivery in 1,145 ticks. The focused Java suites passed 38 tests. The desktop passed 104 tests including the storage schema, aggregation and exact material comparison. See `.work/stock-complete.log` and `.work/stock-ui-final.log`.

## December 18 · Verified dashboard restart at 20:37 Eastern

The final Windows JDK 25 build passed 406 tests with one skipped across 72 suites. Both generated seed 1 runs with three empty inventories finished before nightfall. At a target 100 TPS the lit shelter at 169, 70, 160 took 2,031 ticks and the unlit shelter at 159, 71, 153 took 1,629. On the normal flat fixture the lit shelter finished 32 of 32 in 1,855 ticks. The different starts do not reproduce the same path from the canopy. The final patrol and hollow tests finished in 401 and 869 ticks. The loose pick was out of sight for five ticks on this trial. See `.work/canopy-last.log`, `.work/canopy-last-two.log` and `.work/canopy-final-patrol.log`.

At 20:38 the live server answered a Java status request with ten players. The dashboard showed all 303 Nordic placements restored. All ten were in Civilization with melee defense and the live mod matched the tested JAR by SHA-256. The crew still has to find a safe site for a larger lodge. Apollo reached 17, 77, 15 but repeatedly reported no visible way out. The isolated stair results do not establish a complete return on this terrain.

## December 18 · Keeping a pickup in mind across a hollow

The crew repeatedly started and dropped approaches to loose timber. The old collector gave up immediately on losing sight. In a disposable world a two-block dip reproduced the failure. Hermes abandoned a loose diamond pick long enough to turn his three recovered diamonds into a replacement before grabbing the original. He then missed the coal. See `.work/hollow-loot-before.log`.

The collector now walks toward its last sighting for at most 60 ticks. Only a visible stack can update that location. Ownership, safety, carried inventory and pickup receipts still apply. In `.work/hollow-loot-after.log` the pick went out of sight for six ticks. Hermes recovered it first, kept the three diamonds and got all eight coal. Four crew stacks and three private controls passed, as did Atlas's own return. Phase 82 finished in 875 ticks, against 766 on level ground in `.work/loot-final-control.log`.

The generated shelter run in the same first log failed at 0/32 after a different obstruction. Hermes opened the canopy around 148, 78, 173 but was still 22 blocks from the crew report. The old distance test prevented him from looking for local wood after that change. A successful canopy opening now qualifies for a fresh local search on safe ground under the existing trip limit. A failed opening alone gives no such retry. The distance regression is in BaseSuppliesTest.

## December 18 · Two interrupted flights and the open bank

The 20:19 release got the live carrier past the lower blockage. At 20:20:14 Apollo reached Y 21, up from Y 6 with dirt reduced from 33 to 32. He reached Y 62, switched to a shallower return at 20:21:07 and went as far as Y 76. He still had 10 logs and 51 planks. Ares installed three more boards in the new house. A fourth lodge survey again rejected the available ground. None of those unsuccessful surveys spent an Astra request.

The isolated upper stair with a start at Y 76 showed why a single support test was insufficient. The older bank routine spent two supports at one missing step. The dedicated stair route now covers upper landings too. A roofed climber checks for usable stairs before repairing a witnessed two-block lip with one carried block. It can make up to four attempts on a return. An open bank needs the ordinary ledge routine. An intermediate change walked back down one block at such a bank and was rejected.

On Windows with JDK 25 and the disposable 80 TPS fixture, the upper start succeeded with one paid replacement in 778 ticks. The full flight with two missing treads cost two dirt in 1,872 ticks. The pick was untouched. Health stayed 10.5, and the pack retained the 10 logs and 57 planks. The open-bank regression rose 19 blocks with two dirt and retained 16 logs and 49 planks in 720 ticks. See `.work/upper-stair-after.log`, `.work/stair-final-pair.log` and `.work/stair-final-forest.log`.

## December 18 · Live Nordic house and storage

At 20:07:01 Eastern the crew finished the west-facing house. The saved tally was 303 of 303, including 82 wall and entrance placements, 217 roof and eave placements and four access details. It was unlit. The 20:07:14 shutdown saved all dimensions and the offline checkpoint verified 93 world and three controller files plus SQLite quick_check.

After the dashboard restart, all three houses and 564 explored chunks were visible. Atlas installed two floorboards, a barrel and a shelf in the second house. At 20:11:44–58 he fitted nine birch floorboards, a crafting table, a chest, two barrels and two shelf slabs inside the new Nordic house. At 20:14:37 Athena deposited eight oak planks at −26, 91, 49. Use the door at −31, 91, 48. No bed, furnace or lamp in that room was verified in this pass. Two subsequent lodge surveys stopped before breaking ground because no safe site was found.

Apollo climbed from Y 1 but repeatedly lost the route near Y 6–7. In the isolated mine, removing one tread reproduced a similar stall at Y 6 for 2,600 ticks. The new return path keeps a loaded timber carrier on the exit job deep underground. After the visible path search, a climber can check a two-block lip, the landing and overhead space, use one carried block and check the step again. No new excavation is authorized. The modified test reached Y 99 and returned near home at Y 94 with one paid dirt block in 1,867 ticks. The intact control took 1,845 ticks with no support. Both retained 10 logs and 57 planks, with no pick wear or health loss. The isolated geometry is one failure case and does not establish what blocked the player in the live mine.

## December 18 · Verified unlit restart

The isolated Nordic restart used the checked-in wrapper on Windows, JDK 25, four workers, fast ticks, birch trunks and glazing. There were no torches. The first JVM saved after the entrance and three rear placements in 326 ticks. The next process rejoined those four placements, verified the door and delivered 13 logs to Hermes. It completed all 303 applicable placements in 5,013 ticks. The three missing lamps were removed from the work total and the crew explicitly reported the unlit house. The trial checked 28 interior columns with three blocks of headroom, the slab ridge with a raised wooden finial at each end, paid glazing, and unused donor timber. See `.work/unlit-nordic3.log` and [testing](TESTING.md).

Two earlier runs reached 303 but failed fixture checks. A builder could spend the first stack before getting another, so the unlit test now counts verified deliveries to Hermes instead of relying on a peak inventory. The former front-slab assertion ignored the end finials. The revised check covers all seven ridge positions.

## December 18 · A measured site on the live server

The earlier valley crew finished its second timber home at 260/260 with a verified door at −15, 91, 43. Hephaestus put 64 cobblestone in its chest at −20, 91, 42. The 19:42:45 Eastern stop saved every dimension. The offline checkpoint verified 90 world files and three controller files against their sources. SQLite quick_check passed.

At 19:54:57 the controller completed a real design-only GPT‑6.3 Astra review for the next house. The crew surveyed 160 candidates and found five feasible sites. Astra chose plot 0 of the two offered options, a west-facing Nordic house at −31, 91, 43. The provider recorded one successful request in about 1.98 seconds, leaving 93. Athena removed one high spot at −33, 91, 43 and verified the door at −31, 91, 48. By 19:55:36 the logs confirmed four oak logs from Athena to Hermes and four oak logs and nine birch planks from Atlas to Ares, plus two plank deliveries to Hermes. This is evidence of site selection, work and handoff. The whole house had yet to be supplied.

At Y 1 a real timber carrier was choosing fruitless river searches. The previous 128-block distance included the rise to the settlement. A separate test reproduced the failure with 10 logs and 57 boards. On Windows with JDK 25, after computing horizontal range independently, Apollo followed the existing stairs from Y 1 to Y 99 and reached home at Y 94 after 1,843 probe ticks. Health held at 10.5, food went from 10 to 9, no pick wear or supports. In another fixture, a walking Athena had to meet the other two workers. A second availability check had excluded even an empty timber scout. The revised crew called her back and started the gallery survey within 209 ticks. A worker targeting a trunk, gathering drops or carrying a partial load keeps the gathering job. See [testing](TESTING.md) and the handoff for the commands.

## December 18 · A second ground choice, finished rooms and returning fire

The [site review](DECISIONS/0015-surveyed-house-design.md) takes place after a surveyor has priced a real site. The crew keeps its successful survey while the authenticated controller waits for a typed reply. Only the ten-designer launch can send the anonymous ground grids. The same request cap covers owner previews and site reviews. Paused work, failed searches, imported files and restored builds do not start a new review. The old decoder capped every object at six keys, which also rejected a seven-key roof response. The server now accepts the exact roof or plot variant and still rejects arbitrary fields.

In the isolated first terrace trial the site had one feasible method. A 309-placement rustic house finished after 55 soil cuts and one fill in 5,420 phase ticks. The second trial required two visible depressions. Moving the observer one block nearer the sill made the second option observable. The selected two-fill plan then stalled at 31 placements because a grader occupied the work area. Waiting helpers now check whether they are inside the frame before treating a short walk as complete. On the same test, the synthetic response selected option 1. The crew made both dirt fills and 55 cuts, kept the ridge and spare grass, and verified 309 of 309 in 5,518 ticks. See `.work/site-bridge4.log`. The controller and live Java mechanics were real. The response stream was an offline test fixture.

Glazed trials used three supplied builders. The final 7 × 7 rustic cottage used 181 placements and 11 panes in 2,921 ticks. The stone and slate 11 × 7 variants each used 306 placements and 16 panes in 4,417 and 4,321 ticks. A separate empty-inventory 7 × 7 run used a grille and a paid footing. It recovered from interruption after the entrance and reached 182 placements in 5,918 ticks. Existing receipts keep their own geometry. In earlier framing tests a carpenter fell with 132 of 262 blocks paid. The return crew installed and collected three ladder rungs and completed the remaining blocks. A west wing with the newer pitch saved at 188 of 309 and a second JVM finished the rest. These are separate isolated trials.

The room planner replaces exposed natural ground one tile at a time, reserves the bed before spending spare wool and keeps the walk-in clear. A furnished cottage had 19 paid boards and six checked tiles. An 11 × 7 room had 18 boards and six checks. Both had utility stations and shelves. The latest partial room and guest chest trial finished in 4,853 ticks with the two guest diamonds untouched and a miner unloading 64 stone. An existing bench without a placement receipt stays in place.

The death owner now has first claim on witnessed drops. Other Civilization workers can recover visible crew gear or useful unclaimed stacks and verify the inventory gain. A bounded item-ID veto protects recorded human death drops across saves. Recovery reports about AI deaths are session local. A protected or thrown item can still be picked up by ordinary vanilla collision. The isolated trial recovered a worn pick, crew diamonds, armor and timber. The separate food-interrupted return covered 65.6 blocks.

An enabled defender can respond to an active crossbow wielder on foot and return to the interrupted task. In the patrol trial an actual shot inflicted 4.3 damage. After knockback, Atlas closed and hit the shooter, then resumed the same job. The disabled, inactive and named controls were untouched. A calm spider is ignored. The ridge walk used sprint input for 155 of 300 ticks. A separate wood route avoided the downhill tunnel, gained six levels and reached the grove in 865 ticks.

The deep return test took Apollo from Y 16 to the Y 99 crest and back near the house in 1,630 ticks with 10 logs, 57 boards and no pick wear. Another isolated run had Hermes share a sheep sighting 52 blocks away. Atlas made an axe, hunted, cooked and delivered the meal. Demeter recovered from 2 to 7 health. Results depend on the observed route and supplies.

## December 18 · The 96-block frame survived two more launches

At 18:35:16 Eastern Athena finished the last two inner wall blocks. At 18:36:34–42 Hermes delivered nine oak logs in three verified handoffs and kept one. At 18:38:39 the same three workers restored 96 of 262 placements and 368 explored chunks. The restored Atlas Talk response correctly named the house location, two supplied builders and Athena's current 15-log shortage. The tree answer at X 26, Z 53 matched the logged grove. Hades and Hephaestus each carried two loose diamonds when Atlas reported four and nobody wearing diamond armor.

At 18:47:04 Hermes took over after Athena could not get back from a hollow with 26 logs. At 18:49:06 after the next save, alternate crew selection put Atlas on her wing. At 18:49:21 Hermes verified the same east-facing entrance at −15, 91, 43. The full cost of the wing follows its new carpenter. Lumber in another worker's pack can only reduce it once delivered. The local desktop's View 3D showed the six-block-high plan with installed Java Edition textures. The roof on the actual server is still outstanding.

An isolated test reproduced a lower courier stopping 2.07 blocks from a builder one block uphill. Nothing transferred. The new approach crossed the step on a 3 × 3 grass bank and both couriers delivered enough for 16 planks in 413 phase ticks. Short grass remained. Flat terrain took 391 ticks. A separate meal took 179 phase ticks and left the donor one bread. The shared-home test took 3,953 ticks with both protected containers untouched. A miner passed a stack of 64 stone, freed a slot and kept both diamonds. These are isolated test results. Check the live roster for failures to find a free receiver.

## December 18 · The second house passed the blocked post

The 18:23:10 Eastern offline checkpoint matched all 87 world files and three controller files. The controller database passed SQLite quick_check. After the dashboard launched the updated mod, Hermes stood in for Artemis. He verified the east door at −15, 91, 43 at 18:25:07. Athena paid for both posts over the short grass. Hades brought her two birch logs and Hermes brought eight oak planks. The running total climbed from 33 through 39 to 66 at 18:26:11 when Apollo finished another section.

Hephaestus got out via the mine stairs and finished his return trip at 18:28:07. Seven seconds later Hades handed 64 cobblestone to Atlas. Atlas installed a furnace in the first house at −12, 94, 18 at 18:28:34. Artemis planted an oak sapling at 3, 92, 30. The first house already had a second chest. Its presence after restart does not confer permission to open it.

Apollo brought back wood from near 46, 90, 100. The work count went through 69 and 78. From 18:32:07 to 18:32:12 Athena took evasive and defensive actions, then reached 87 on the same job at 18:32:15 and 94 at 18:32:20. Hermes gathered ten logs by 18:33:09. Some drops on that hillside were deferred. Several delivery approaches failed. Hades and Hephaestus could still wait with full packs, and Demeter was at two health without a safe meal. A shortage or a blocked route must remain visible in the task report.

In the isolated four-player stairs trial, Poseidon had both pack space and a working pick. He took the stairs first with the others visible behind him. All four returned within nine blocks of home in 1,092 active ticks, 1,114 phase ticks. The gravel beside the bend, four diamonds, pick wear and health all checked out. In a separate recovery trial the original job resumed after a meal and collected five items in 349 ticks across 64.84 blocks. In the wood pool trial Ares brought three logs and Hermes brought four boards from 42 blocks away, worth 16 planks in 386 ticks. See [testing](TESTING.md) for the disposable fixtures.

## A shared map and a second construction shift

At 18:02 Eastern the valley's second house was stalled at five of 262 blocks. Athena's death had cancelled the shift. After a saved restart, the original three workers got back together automatically at 18:04:23. Artemis found the paid door at −15, 91, 43. Apollo added 19 cells and Athena added six. While the crew was still gathering materials, Hermes handed Apollo 12 birch planks and a log, Hades handed him one oak plank, and Artemis gave Athena eight oak planks. Each transfer had matching inventory evidence. Ares had added a second chest in the first home at −11, 94, 21 before the restart.

Atlas answered **Can you finish building the house?** in private desktop Talk with the location, 24 of 262 placements and Apollo's actual 17-log shortage at that instant. He gave an eastward map bearing for trees and reported Poseidon wearing a diamond helmet. The equipment record agreed then. Poseidon was later killed by a skeleton. An answer about equipment is a snapshot. A map lead can also go stale.

At 18:10:49 the crew stopped at 33. The crosshair hit short grass at −17, 91, 45 and the game consumed zero birch logs. The follow-up change clears a witnessed tuft in the reserved yard, rechecks the floor and selects the block again. A paid wall can proceed one affordable vertical section at a time. Timber stays available to the building crew. A miner with a full inventory who cannot use the store can pass ordinary stone to a housemate. Workers can take uphill steps that initially lead away from the house. Scouting favors dense canopies and retires recently checked sites.

### Disposable Windows server results

These are JDK 25 tests on separate saves. See [testing](TESTING.md) for task names, flags and fixture supplies. Tick counts measure simulation time. Some fixtures accelerate the test clock.

| Scenario | Observed result |
| --- | --- |
| East-facing rustic frame | Two processes, 1,632 and 418 ticks. Saved 33 at −21, −60, 38 with extra test timber. Rejoined, placed both birch posts at X −17, Z 45 and reached 42. |
| Staged medieval wings | Restarted at 49, built to 96 while restocking, transferred 26 birch logs and reached 262 with three lights and 27 three-high spaces. Second process took 5,118 ticks. |
| Short timber supply | A substitute carpenter helped reach 69 without spare porch torches. The foreman cut 10 logs. The second process ran 1,526 ticks. |
| Worker death during resupply | Hermes collected 40 dropped logs and the crew re-formed after 164 ticks. Earlier inner-frame version completed 262 in 12,524 ticks on the second process. |
| Trees over a ridge | Atlas ignored six leftover leaves, followed a teammate's report and collected four logs 88 blocks away in 1,561 ticks. In a separate test with an obstructed trunk, Atlas collected 11 logs and Hermes collected one in 1,697 ticks. |
| Mine stairs | Two loaded miners and an empty-handed worker climbed past an overhead bend, peaked at Y 99 and reached the Y 94 neighborhood in 982 active ticks. All retained full health and the miners kept four diamonds. No cuts. |
| Relief work | Delivered one of two bread 42 blocks in 302 ticks. Separate field meal after a 17-block walk gave 19 hunger and seven health at tick 532. An interrupted death recovery retrieved five items across 65.9 blocks after eating. |
| Higher ridges | The 11 × 7 Nordic and Gothic designs used 280 and 283 placements in 4,122 and 4,119 ticks with test timber and three torches. See [building details](EXPERT_BUILDING.md). |

## Automatic return in the valley

At 17:33:58 the live controller restored the second house and selected Apollo and Athena in place of overloaded Hades and injured Demeter. Artemis verified the existing door at −15, 91, 43 and delivered a birch log to Apollo. Hephaestus got past the mine stair at Y −13, completing nine 12-step returns and a five-step return. Getting the miners all the way back to the door remains unreliable.

At 17:37 a design-only Astra launch brought the same crew and the same 362 map tiles back. The roster and the desktop response to **Why did you stop building?** agreed on five verified placements, one supplied builder, 41 logs short for Apollo and 47 for Athena. Athena had collected six oak logs. The reply to **Where are the trees?** used the chart and pointed north from Atlas to X 9, Z 74. Signed Minecraft delivery is a separate check.

The final server build passed 371 unit tests with one skipped. The empty-inventory three-person test finished a lit 32-block shelter in 1,839 ticks. Natural seed 1 produced 31 verified placements without a lamp in 2,636 ticks. See [handoff](SESSION_HANDOFF.md) for the Windows backup limitations and recovery priorities.

## The second house and the full backpack

At 17:10 Eastern Demeter put a chest inside the finished valley home at −12, 94, 19. The live server verified deposits of wood, stone and dirt, including Hades unloading a whole stack of cobblestone. Artemis put a torch on the wall over the barrel. Atlas identified the east door and reported all 157 placements when asked about the house. Hades carried two diamonds home before taking another trip. Hephaestus still had a specific stair marked blocked despite two clear center rays.

On the same save Artemis, Hades and Demeter began an 11 × 7 rustic house at −21, 91, 38. After the entrance went up Athena delivered 12 planks to Demeter. Hades made a wooden axe with the last empty slot and then tried to make a second. At 17:17 the project halted with five verified placements. The crew is short of timber and food. Phantoms and a zombie killed Artemis during the subsequent night. Recovery of her first pack was not observed.

The timber planner now checks free slots after each optional axe and keeps space for milled planks. The foreman can deliver surplus after paying for the entrance on a first build. The status distinguishes a finished section from a finished house. A new Civilization shift can resume a verified five-position gallery and replace an injured or overloaded worker. It needs actual torches for the two outer lamps. Optional posts no longer charge for an existing center light twice. A compact home can fit an independent bedside chest when the pantry chest predates this session. A builder can see over a chest and use the side of the original wall for the stove. No changed or unknown chest is opened.

### Measurements on dedicated Java 26.4 servers on Windows with JDK 25

- The 11 × 7 rustic gallery took 4,322 ticks with two four-log trips and 4,420 ticks with explicit continuation. A separate relief test finished 262 placements including three torches in 5,122 ticks.
- Two successive processes on a disposable save with an overloaded carpenter finished 262 placements after substitution in 4,116 ticks. In the rustic variant with both loose torches lost before saving, the first session stopped at the entrance in 233 ticks. The returning crew finished 260 placements including its existing lamp in 4,514 ticks. These were supplied tests.
- The guest storage test took 3,810 ticks. The original two diamonds stayed in the first chest while Atlas and Hermes deposited eight cobblestone and eight boards in the new one. The normal compact chest test took 3,821 ticks. Both rejected a substituted chest. The 11 × 7 fixture with eleven furnishings and shared storage took 4,914 ticks.
- The full-pack stair test on phase 63 climbed with a dry, non-colliding wall attachment and rejected four unsafe cases. The expedition finished with seven diamonds and two stair repairs in 2,323 ticks. The separate full-pack return under a mountain took 1,517 ticks and 22 paid cuts. A visible side exit required none.
- The four-log forestry test at 88 blocks now covers a loose log entering the hand during the first swing. The real harvest resumes after a tool recheck. Phase 62 finished in 1,254 ticks. A seed-1 run failed at a canopy above 150, 70, 168. A second natural spawn produced a lit 32-position shelter in 2,735 ticks. After allowing the starter foreman one more reported approach from high ground, another spawn finished all 31 unlit positions at 156, 71, 149 in 2,636 ticks. These are separate starts at a target of 100 TPS. The exact failing arrangement has not been reproduced.

## A finished house in the valley

At 16:51 Eastern the server verified the 157th placement in the replacement world's rustic house. The door faces east at −7, 94, 20. The 5 × 5 living area has three clear courses below its ceiling, with the ridge five blocks above the floor. The old entrance survived. Before the first interruption Artemis delivered four logs to Atlas and he built his wing. A retreat after that work exposed two problems. A finished builder was required to walk back, and a distant one-log donor could reserve the next delivery repeatedly. Finished carpenters can now leave. The timber pool favors a workable surplus and gives another resident a turn after a failed route.

On the second return a volunteer took over a full wing from a carpenter still looking for his first log. The server recorded Hermes replacing Apollo at 75 of 157. Eighty-two actual placements followed. The isolated replay verified the bill of 18 oak logs, one birch log and 48 boards. The server did not issue any materials in the player world. The shell finished without a light. At 16:57 Demeter installed a barrel, four seats and three tables. Ares had timed out walking to the entrance three times before she got the job.

The desktop opened the saved work review when asked to finish the house. Atlas used the shared surface chart to give the tree bearing northwest near X −23, Z −4. The live log later recorded him using the same spot on a timber search. Other workers returned from actual timber sites. A remembered grove does not guarantee that uncut trees remain. Signed human chat still needs a player-side check.

## Shared maps, supply runs and raising an unfinished home

On December 18 the live project stopped at 19 of 147 placements when the original work timer elapsed during wood supply. A chat response about the walls came from a dialogue model and did not schedule construction. The desktop now recognizes “Can you finish building the house?” as a request to review the saved project. A signed, permitted request in game calls the same server continuation after checking the site distance, saved progress and crew availability. The server answers questions about the house and the direction of trees using recorded information. An answer by a model cannot launch a task.

Residents in Civilization can bring spare timber to a builder who has reported a shortage. Normal project work now gets time for verified pickups, kits and placements. A stalled shift and the total duration are both bounded. The map supplies a grove bearing from surface tiles and a recent trip reserves that destination. It gives no access to buried resources. In two isolated trials, Atlas used a tile observed by Hermes at X 88 and collected four logs. A separate survival test verified three logs and four boards from two donors, milled to sixteen boards by the recipient. The delivery fixture assigns volunteers directly.

Generated 7 × 7 and 11 × 7 homes now have a third clear course in the living area. A crew can move its old low five-panel roof out of the way at a verified 7 × 7 rustic entrance. The door and supports remain in place. An east-facing fixture with ten receipts became a complete 148-block home in 2,522 ticks. An empty-inventory crew returned to a taller entrance and finished 149 placements including a footing. The 262-placement gallery test checked the taller hall, eleven furnishings and two storage donors. The compact rustic test finished without lights. Emergency shelters, smaller plans, the tower, the lodge and exact imports keep their original geometry. See [building](EXPERT_BUILDING.md), [testing](TESTING.md) and [field observations](DECISIONS/0014-towns-and-surface-map.md).

## Returning to work, a valley house and shared storage

The Windows dashboard and Java server were exercised on December 18 with the replacement save. The original world was not reset again. Private signed chat can now report every member's current state in one response. “@Everyone what are your current tasks” reads the live roster. “@Atlas get 5 gunpowder” uses a counted request with the same permit, cancellation and identity checks as other supply jobs. An agent can report a missing ingredient for a bed, answer a house or position question and meet the player at a fixed safe point. Typed work does not depend on a chat model.

The crew shares recent sightings of entrances, rock, ore and stations within one save. Sight tests stop at the first exposed surface out to 64 blocks. The surface chart stores full 16 by 16 tiles. Neither observation method authorizes a hidden-block query or extends reach. Eligible tasks can yield to immediate danger and walk back under the same task ID. Demeter, Apollo and Artemis can save a planting batch for an irrigated garden. An isolated seed or an arbitrary patch of dry grass no longer starts a field.

Builders may prepare up to 30 percent of the actual planned positions inside ordinary soil, subject to the separate cut, support and protection checks. During a long grade, a helper with missing planks can seek wood. The center can go up while the wings still need supplies. The desktop can continue a compact rustic house when all foundations and the entrance are recorded and neither wing has begun. It requires the original crew and exact receipt count. It checks the existing door and returns to the material count rather than replaying the survey. A finished spacious home can receive a chest, bed, pantry and working stations. Donors keep a reserve and never donate seeds or equipment. Only an agent-installed chest tracked in this session is eligible. Unloading or replacing it invalidates the receipt.

### Measurements on isolated Java 26.4 servers, JDK 25

- A repeated 43 by 31 grass ridge route dropped from 425 to 300 ticks. Sprint ticks rose from 37 to 155, the longest sprint from 13 to 65, stationary frames fell from 73 to 36 and accumulated yaw fell from 1,056 to 156 degrees. Phase 11 also covered the trench detour and return. An unobstructed side exit saved every tool use in the 256-tick cave variant. A five-block ledge cost four dirt in phase 75. Tall crowns and unobserved landing spots remain difficult.
- Phase 62 delivered four logs from a visible tree 58 blocks away without touching the closer protected one. The downhill and interrupted-pickup variants passed at 1,417 and 397 ticks. Phase 73 passed at 709 ticks using two shared cave reports, rejecting the blocked entrance and collecting a diamond. Phase 74 checked follow-up work for Hermes and Artemis. Phase 75 checked a bed shortage, a real craft and recovery of the table. Phase 76 took 295 ticks including 2 + 3 gunpowder, an excluded owned stack, a canceled shot with a cow in the lane, three real arrows against a stationary creeper and an accurate 7/8 shortfall.
- Phase 64 passed at 4,439 ticks through 55 cuts under grass. The extra dip east of the door passed at 4,522 ticks with one paid fill, 37 of 262 placements intersecting soil and all 262 built. A separate variant at the doorway itself exposed a remaining helper obstruction. The defense variant restored one interrupted job and finished at 3,819 ticks. A compact exact import kept its glass with 22/76 intersections. The integer boundary tests allow 12/40 and reject 13/40.
- Phase 64 with shared storage confirmed 262 shell placements, eleven paid furnishings and separate deposits of eight cobblestone and eight birch planks, with the replacement chest untouched. Phase 18 interrupted the compact house after 11/139 positions and completed it in 4,518 ticks including the interruption. These are controlled scenarios. A human's signed delivery and live settlement completion need separate evidence.

## First tools and escape routes

On the current build, independent woodcutters gather observations while walking between viewpoints. A nearby trunk still needs a fresh line of sight and a valid claim. A timber search that comes up empty inside steep banks can trigger a climb. A founding crew avoids recruiting workers from the hollow. Balanced builders with defense on can prepare basic tools before the first home and a stocked builder can start upgrading to stone.

The three JDK 25 builds produced identical SHA-256 hashes. The JAR has 386 entries with no isolated fixture files. The unit suite recorded 318 passes and one skip. The three-worker empty-inventory shelter passed at 1,844 ticks with its torch. The movement run passed at 978 ticks with 41 sprint ticks on the diagonal, a three-block descent and a detour of 8.08 blocks. The prepared cave vein and hunting tests passed again at 159 and 284 ticks.

The isolated open-sky pit test at Y 84 recorded a five-block ascent at tick 708 with nine dirt picked up, full health and the original floor intact. Phase 62 finished at tick 722. A separate run collected four downhill oak logs at tick 1,017 and had both wooden tools and the recovered bench at tick 1,205. Twelve planks were accounted for. Phase 62 finished at tick 1,217. The generated seed-1 shelter passed in 1,533 ticks, unlit, with 64 tiles and 16,384 columns. The supplied 11 × 7 gallery and furnishing shift passed in 3,587 ticks, including 368 for the interior. These tests measure one controlled case each. In particular, the fresh mountainous player save has no guaranteed construction time.

## Movement, household goals and a surface atlas

The fresh player world exposed two issues after the initial release below. Workers converged on the same high ground, and the next building survey waited for three idle timers to coincide. The follow-up uses distinct search sectors and a short first pass across the horizon, including downhill views. A close tree still receives the full inspection before a swing. A selected replacement crew can leave an independent empty-handed survey. It cannot abandon a claimed trunk, a pickup, a partial load or a player order for this reason. With a lone oak 30 blocks east and nine blocks down, Atlas collected all four logs at tick 999 with full health. The isolated test ended at tick 1,010. The unit suite now has 318 passes and one skip.

The initial release JAR matched two separate clean verification outputs by SHA-256. Its 386 entries contain no smoke fixtures. The unit suite passed 317 tests with one skip. The three-worker empty-inventory shelter passed in 1,838 ticks. The separate generated seed-1 shelter passed in 2,931 ticks with 71 complete surface tiles. An earlier seed-1 run had stalled under a canopy on the approach to another worker's wood report. A nearby unobstructed search can now replace that failed approach, with an inventory recount. The deepslate gallery plus quarry passed in 3,388 ticks. It placed 62 matching roof tiles, then Atlas stayed at the ledge to pay four pick wear and reach 64 cobblestone. The separate gallery and interior run passed in 3,607 ticks including 384 for the finishing shift. These are dedicated-server tests with controlled conditions, separate from the fresh player world.

See [implementation decisions](DECISIONS/0014-towns-and-surface-map.md), [controls](PLAY.md) and [verification commands](TESTING.md). The Windows build uses JDK 25, Java Edition 26.4 and Node 24.24.0. The latest controller run passed 61 tests. The desktop passed 91 tests and its native custom-protocol build. The earlier Windows native suite had 43 passes, two backup replacement failures and five ignored tests. The archived player save was verified independently of those restore functions.

- **Movement** · The phase 11 diagonal crossed 12 blocks on each axis, sprinted 41 ticks and stayed within 0.15 blocks of the route. The largest turn was 28° per tick. The survey assertion checks zero camera movement. Phases 1 and 2 passed at 381 and 2,019 ticks with a two-stack recovery walk of 66.09 blocks. A fresh death can authorize a longer return in Civilization when the drop was witnessed and the route remains safe.
- **Mining and tools** · An exposed northern diamond drew Hades six blocks away from the initial heading. He picked up one gem with no stone mined. The default prepared mining hillside passed with an empty inventory in 3,401 ticks. The split-stair expedition passed with two paid repairs at 2,183 ticks. The hunting fixture's follow-up order consumed three iron ingots and two sticks to make an iron pick and recover its workbench in 50 ticks.
- **Food and wool** · The dedicated sheep fixture recorded a downward axe attack, two mutton, wool, tool wear and no damage to the named animal. The ordinary husbandry test also passed at 646 ticks. The garden made one loaf and left three crops using one seed and four bones in 582 ticks. Critical hunger recovery with a raw meal passed in 581 ticks. Oak replanting, blocked sites and protected soil passed with forestry at 3,523 ticks. Adverse woodland seed scatter remains variable.
- **Homes** · A full gallery paid for 262 placements and an additional furnishing shift used 18 boards, eight cobbled deepslate and 12 string to install a working furnace, barrel, white bed, four seats and three slab tables. The aisle was clear and the door shut. A separate 3 × 4 starter got a furnace and pantry. The courtyard passed at 3,861 ticks after preventing simultaneous work on the same entrance. All are isolated results with controlled supplies. A settlement can plan its next house before it has all materials.
- **Map** · The seed-1 test saved 63 full chunks, 16,128 surface columns and the correct world ID. A 1,280-tile simulation stayed below 1 MiB with that telemetry. Each chunk is sampled from ready surfaces in tracking range. The later grove index derives canopy coordinates from the discovered surfaces. It never supplies targets for block interactions.

Olympus 0.2 is a private, playable development build. The workflow extends through packaging, with open acceptance checks below. [Play locally](PLAY.md) · [Generate a manor](SCHEMATICS.md) · [Construction evidence](ARCHITECTURE_TRIALS.md) · [Package verification](../distribution/README.md).

[Windows quick start](WINDOWS.md) · [Figma logo studies](brand/README.md). An isolated export of tracked sources passed the Java build and the controller and frontend test suites on macOS. Re-extracting the Windows installer verified all 251 runtime digests and the packaged server inputs against the checkout.

## December 18 · A working crew and larger houses

Ares answered the exact question `does anyone have diamond armor yet` through desktop Talk against the ten online players. He reported no diamond armor and correctly named Hephaestus and Hades as iron pick owners. The signed Minecraft path uses the same bounded [crew report](DECISIONS/0012-crew-and-design.md). Only one speaker replies. Direct Minecraft testing with a signed human remains open. Decision opportunities rotate, and enabling Civilization lets a building crew finish an existing order. [Combat practice](FISHING_AND_DEFENSE.md#sparring) requires an explicit pairing and ends on first contact.

The Windows desktop reads vanilla 16 × 16 block and item pixels from a local Java Edition 26.4 client. The native integration check decoded 2,051 tiles. The running desktop showed the installed birch logs, planks, doors and materials. Larger homes use a projecting entry, covered galleries, inset windows and stonework when supplied. See [design references](DECISIONS/0012-crew-and-design.md#visual-references), [gallery and courtyard](EXPERT_BUILDING.md) and [mining and equipment](PROGRESSION.md).

On the player save the first larger Astra plan returned in 1,743 ms. Its three builders rejected the steep bank after 121 seconds, with zero of 262 placements. A separate field run equipped iron boots and copper leggings, made stone tools and recorded portable table recovery. No fixtures or starter supplies were added. A failed survey led to clearing-directed searches. Scout recovery includes physical bank jumps. Route failures now have additional escape, planting and crossing options. The old tables have no reliable builder receipts and are left in place.

Windows isolated tests used Java 25, Java Edition 26.4, online loopback servers with separate data, no external AI and fast probes where supported. The stocked stone gallery finished 262 placements in 3,221 ticks, including 24 masonry blocks, three torches and 50 log posts. The stocked coastal test preserved six trees, and the courtyard test verified eight path tiles by walking on each one. The island jump left 47 sources intact. The expedition spent a real block on a missing return step and upgraded to diamond boots and a diamond pick. Natural discovery succeeded on seeds 1 and 8675309. Two 36,000-tick natural return trials did not complete before the last trail adjustment. The final live trial below supersedes the early survey result. Long unattended return trips remain an open reliability check.

### Built in the player's world

The third crew walked in from separate locations, scored 556 orientations and offsets and found one workable site. The builders trimmed six high spots and collected their own timber. A blocked return at 11 placements led to a fix for non-colliding flowers and an explicit [Continue house](PLAY.md#continue-an-interrupted-gallery) action. A zombie interrupted the second shift at 64. Athena, Atlas and Demeter continued from the surviving receipts. At 13:57:48 Eastern the server recorded **262 distinct placements at 262 distinct positions**. The 11 × 7 medieval house faces north from −281, 76, −211. The door is at −276, 76, −211. The crew used 50 birch logs, 127 planks, 19 fences, 34 slabs, 28 stairs, a door and three torches. All structural timber is birch because the crew lacked a second species and spare stone for the full courses. After reopening, the journal still reported 262/262 and four completed buildings.

The same world showed Hephaestus returning past a repeated two-level gap with a diamond, Hermes climbing from Y 27 to Y 71 and Poseidon wearing all four copper pieces. Hermes later made an axe and pick, packing his bench both times. In the final dashboard session Athena's reply to the gear question reported exactly one loose diamond and no diamond armor. There were deaths in earlier attempts, including Ares to a skeleton and Hades to suffocation.

Hermes twice followed a surface timber report down a mining staircase and climbed back from Y 41 to Y 71. Agents now try each report once per worker during its lifetime and reject large changes in elevation. A surface trip has a three-block allowance below the lower endpoint. This limits the detour. It does not guarantee a route or a harvest. Hephaestus reached Y 11 from Y −14 with the diamond before he ran out of picks. He remained underground at the save. After the last update he cleared a new uphill step by hand, climbed from Y −14 to Y −13 and began the next. His pack retained the diamond. The live return to daylight remains unverified.

### Regression evidence

Windows, JDK 25, Minecraft Java 26.4, isolated authenticated servers and no external AI. In the final clean build, 294 Java tests passed and one was skipped. Three empty inventories produced a shelter in 1,859 ticks in the controlled world and 1,330 ticks on generated seed 1. The combined flower-bank return and interrupted gallery test reached 262/262 in 3,520 ticks. A separate interrupted stone variant finished in 3,320 ticks. The early tools test spent exactly three logs on an axe, a pick and one recovered table. The trapped forester test passed in 2,818 ticks. Two steep bank jumps took 169 ticks. The mine expedition with a missing intermediate step and two paid repairs took 1,761 ticks. A separate stocked escape from Y −14 climbed 78 levels and retained its diamond in 2,386 ticks. The no-pick variant required 3,322 ticks with 72 old steps, a deepslate obstruction and six more rises to daylight. The test observed no extra stone in the inventory and verified the intact staircase. The emergency food test passed in 634 ticks. See [the scenarios](TESTING.md) for conditions.

The controller suite passed 60 tests. The desktop suite passed 87 tests and its production build. Nine native management tests passed after adding gallery continuation. The earlier full native run had 43 passes, two Windows backup replacement failures and five ignored tests. Preserve separate verified offline copies.

## December 18 · A ChatGPT design built in survival

In the Windows development installation, all ten design slots used GPT-6.3 Astra through the owner's authorized ChatGPT plan. Earlier responses lacked a content type. The reader now accepts a missing type only with validated event framing and a complete, bounded response. The third attempt produced a rustic 5 × 5 birch house for Hermes. The controller recorded 2,164 ms. See [account settings](PROVIDERS.md) for the shared cap and what stays local.

Hermes, Atlas and Ares worked on the player's existing Java 26.4 world. The survey considered 2,439 candidates, found five feasible and chose four supports, with no terrain cuts or fills. A retreat interrupted the build after 65 of 69 placements. After a restart, Hermes crafted a ladder, climbed three rungs and added three stairs and a slab through [Finish roof](PLAY.md#finish-an-interrupted-roof). The final walk targeted the occupied ladder square and failed after landing. The follow-up build uses the original approach for the return. That walk still needs a second live trial. After another save and restart the project had 69 distinct confirmations and the settlement held three buildings. The offline copy matched 85 world files and five controller files by digest. SQLite quick check passed.

On Windows with JDK 25 the Java build passed 258 tests with one skipped. The isolated three-player empty-inventory shelter passed in 1,890 ticks and the seed 1 wilderness run passed in 1,625 ticks with the fast probe. Controller tests passed 60/60 and desktop tests 83/83. The desktop frontend and native development host built successfully. Native tests passed 41 with four ignored and the two known Windows backup replacement failures. The live server responded on authenticated loopback with ten players at roughly 20 TPS. Remote sign-in and a second-device connection remain unverified.

## December 18 · Site choices and imported frames

Crews [compare the terrain](EXPERT_BUILDING.md) before grading a yard. They score small shifts, one-block changes and shallow timber supports, with additional lane and frontage constraints for expansions. The project page shows a diagram, counts and an alternative when one was available. [Decision 0011](DECISIONS/0011-building-sites-and-file-plans.md) documents the limits. The Windows file picker saved a local copy of a 463-byte Sponge schematic while offline. After startup, the managed server approved the 76-placement preview. No construction was ordered on the player's world.

The [file importer](IMPORTS.md) accepts a small framed subset of Sponge, Java structure and Litematica files. It preserves the materials and permits ordinary crafting from carried ingredients. The preview reports finished parts by builder. Suggestions favor nearby idle agents carrying those parts. The drawing and 3D model distinguish panes and masonry. Large Studio exports are outside these limits.

### Dedicated server evidence

Windows, Temurin 25, Java Edition 26.4 and the checked-in wrapper. Tests used disposable servers with external inference disabled. Flat fixtures used seed 20261217 and controlled supplies or terrain where stated. Tick counts refer to the scenario, including startup steps, and are not wall-clock durations.

| Exercise | Observed outcome |
| --- | --- |
| Grading and relocation | Phase 26, three empty workers, one real cut and one observed fill, 2,014 ticks. Phase 48, supplied builders, three feasible options in seven checks, one-block shift, intact three-block ridge, 32 placements, 258 ticks on repeat. |
| Frame and settlement | Phase 18 started empty and built 77 placements including one footing in 3,120 ticks. Phase 46 verified the two-house district and subsequent gardening in 2,365 ticks. |
| File import | Phase 58 stopped on a glass shortage, then crafted stairs and panes and placed all 76 parts on a supplied flat site, 1,180 ticks on repeat. The legacy import also passed. |
| Engineering | Phase 50 proved the load, pulse, retrieval, reset and iron output in 463 ticks. Phase 53 stopped at four parts with three hoppers retained on an externally powered lamp, 249 ticks. |
| Food and cover | Phase 49 sowed a single seed and replanted from the crop in 769 ticks. Phase 37 preserved a spare, 785 ticks. Phase 30 produced bread, 1,033 ticks. These fixtures advanced crop age. Phase 61 checked retreat, cover, shield inputs and a staged phantom dive in 165 ticks. |
| Recovery | Phase 54 replaced a trunk with stone mid-swing. Atlas left the stone alone and collected a log from another tree, 152 ticks. Inaccessible quarry ledges are also skipped with a bounded retry allowance. |
| Generated seed 1 | Different starts produced lit and unlit shelters. Early trials stopped on hidden quarry access and a lost trunk. After the fixes a fresh three-worker run built the unlit shelter at 158, 71, 150 before nightfall, 1,927 ticks at the accelerated probe setting. The earlier lit trial at 167, 70, 154 took 1,833 ticks. These are separate spawns, not a measured success rate. |

The Java build reported 257 passes and one skipped symlink case on Windows. Controller tests passed 58/58 and desktop tests 83/83. Both desktop builds succeeded. Native tests including the four file import cases had 41 passes, 4 ignored and 2 failures in the existing Windows backup replacement path. Serial execution reproduced both failures. The development world and controller were saved and copied offline, with database quick check and file hash verification. No restore was attempted on live data.

## December 18 · Player requests, settlement layout and expeditions

The desktop and Minecraft can now issue [19 survival jobs](PLAY.md) with goals, subtasks and outcome checks. A local permit allows a whitelisted player to ask for work without operator privileges. [Decision 0010](DECISIONS/0010-survival-requests.md) covers authentication, stop controls and limits. No paid inference was used. In the running Windows development installation ten players joined under dashboard control. The server confirmed Civilization and melee defense for all ten at approximately 20 TPS. Typing `Sort items` under Messages opened a review for Athena. After confirmation the server and dashboard both reported three inventory moves. Apollo and Artemis crafted wooden axes and hoes. Poseidon descended from Y 75 to Y 20. Demeter was in recovery with 0.5 health, hunger 17 and no food. No human was connected to verify signed chat.

### Isolated server measurements

Windows, JDK 25, Java Edition 26.4, dedicated Fabric server, no external AI. The final nine-job suite used disposable flat fixtures on seed 20261217 with separate Nether fixtures for mining and travel. These are individual runs with the [specified prerequisites](TESTING.md). Each tick count includes setup. Work in the development save used ordinary survival rules throughout.

| Scenario | Ticks | Observed result |
| --- | ---: | --- |
| Delivery | 1,259 | Atlas smelted iron, made and filled a bucket and delivered it to a single chest at −7, −60, −5. Five chest moves and three inventory moves succeeded. |
| [Fishing, taming and defense](FISHING_AND_DEFENSE.md) | 673 | One fish, three species tamed, a named animal skipped, a 13.284 damage falling hit and an automatic attack on an approaching hostile. |
| District | 2,016 | A 32-placement lit oak starter and a 76-placement unlit house with six blocks between them. The second crew walked back before building. This timing predates the additional gardening check. |
| [Engineering](ENGINEERING.md) | 441 / 614 / 1,756 | The smelter collected iron and switched the output lamp on and off. The mob and gold collectors killed a test husk and zombified piglin respectively and stored drops. The fixtures supplied enemies. Natural output rates are unknown. |
| [Commerce and crafting](PROGRESSION.md) | 1,099 | Crafted a beacon with a supplied star, paid for Mending, built two lit trading bays, collected a piglin return and recovered and reassigned a lectern before a second purchase. The test controlled profession and offer conditions. |
| Portal / Nether mine | 270 / 1,558 | Walked through lit portals in both directions. In a separate Y 15 trial, mined four debris from a prepared seam, returned, smelted scrap and crafted one ingot. |

The three-worker empty-pack flat shelter passed with 32 placements at tick 1,846. Generated seed 1 retained its 31-placement shelter at 159, 71, 153 without a torch at tick 1,230. The live miners exposed a separate problem. After one paid bridge placement they were turning away at the next gap. A disposable four-block ravine reproduced the stall. With one repair permitted per verified stance and a level approach onto the far bank, Hades spent four blocks and crossed by tick 143 at 75 target TPS. The existing one-block step, span and intact bridge checks passed in 74, 76 and 96 ticks.

### Field fixes and retests

The updated district test passed at tick 2,485 with a 75 TPS target. After the two builds, Apollo had a hoe and timber on flat terrain without short grass. Three seed searches failed. He successfully scouted another position, received two seeds from the fixture and planted one. The dedicated garden test passed at tick 973. The mining trial with three fixture trees and known ore bands passed at tick 3,386 with an 80 TPS target. Hades started empty, progressed through an iron pick, collected a diamond and returned to the starting elevation. Delivery passed again at tick 1,256 and the flat empty-pack trio repeated the 32-placement starter at tick 1,861.

On the live save, a phantom killed Demeter and she respawned normally. After another offline copy, the desktop started the updated server with a runtime jar matching the build hash. All ten profiles joined and received Civilization and melee defense. Apollo and Artemis scouted new ground after missed seed drops. Hades had been looping around Y 30. The live task log then showed two successful legs of 18 and 24 mined blocks and a descent to Y 22. A successful trial in a fixture is not evidence of a diamond, a new farm or a beacon in the development save.

The Java build recorded 226 passing tests and one skip. Node 24.24 passed 58 controller and 76 desktop tests. The frontend build and the native custom-protocol build passed. Native Windows tests recorded 37 passes, four ignored and two existing backup failures covering replacement and retention. The saved world was never used as a test fixture or restored from a copy.

The final generated seed 1 run passed at tick 1,530 with 31 placements at 161, 71, 149 before nightfall. This second test selected another site and again lacked a torch. The live Hades reached Y 20 and encountered water. Hephaestus was still rerouting near Y 7. A skeleton shot Atlas and he respawned. Supply shortages, ranged attacks and airborne enemies remain practical limits on survival.

## December 18 · Survival work, shelter and saved conversations

The running Windows development installation had ten players in Civilization. The original project had stalled on site selection. The owner dashboard sent Wood, then Stone, then restored Balanced priority. Four workers finished log orders. Apollo made a wooden pickaxe and collected eight cobblestone. A first new crew found a site but lacked a log. After a second dashboard order, Athena, Atlas and Poseidon built a starter with 30 birch planks and a birch door. The server recorded all 31 placements and verified the door before nightfall. No interior torch. This live result used the earlier server and manual crew selection. The updated native dashboard and planner were then launched against the same save after the human disconnected. The earlier desktop was already gone. The isolated dedicated server console accepted a shutdown signal. Its final snapshot was stopped, the save and memory files were updated, the offline SQLite check returned OK and the stopped server and controller directories were copied and hash-verified before recovery.

On relaunch, the dashboard showed ten players in Civilization on the restored world. Hermes gathered 12 logs, made a chest, placed it by the door and deposited four birch boards. This triggered a larger house survey. Three workers found a location, but the first supply run stopped at zero placements when Demeter could not walk back. She had made a wooden hoe and gathered two seeds earlier. Poseidon collected timber, crafted wooden and stone picks, mined iron, smelted three ingots, crafted an iron pick and reached deepslate below Y −18. He answered a local dashboard prompt while smelting. Both sides of the exchange were visible after a full WebView reload. Four hurt agents had no food and remained in recovery during this observation.

Poseidon reached Y −53 but the iron pick wore out while cutting deepslate. He placed another table and crafted a stone pick. The updated planner reserves the last 96 uses by preparing a stone pick when possible. The isolated test using an iron pick with 64 uses left passed at tick 166 without spending any of them. No live diamond pickup was observed on this leg. A later managed restart confirmed offline history, both directions of the conversation and the starter receipt. The restarted crew deposited a second batch of four boards, sowed wheat and resumed prospecting. A threat interrupted the next survey. Nighttime attacks also caused deaths and normal respawns. The crew now discards the interrupted surveyor’s viewpoint and can keep working during a brief retreat. At 75 target TPS in an isolated flat world, a visible husk caused Hermes to step away. The crew resumed and verified all 32 placements at tick 1,871.

Six well-stocked workers in the development world were too dispersed to form a crew for a queued house. A new decision sends a volunteer toward a known building using ordinary movement. In a separate 75 target TPS test a supplied crew finished a starter. The isolated fixture placed Athena 40 blocks away. She walked back and all three began surveying a 76-placement house by tick 570. This check ends at project start. In the development world, Artemis and Ares then walked back from the groves and joined Hermes on a single queued expansion. Hermes found a site at −330, 72, −127. Ares brought back eight more logs and the server verified the door at −328, 72, −127. The entire 76-placement medieval house finished after dusk without lighting. It used 20 birch logs, 36 planks, ten stairs, five slabs, four fences and one door. The crew returned to stocking timber afterward. This was a dashboard house order, with the crew, site and construction handled by the server. Hades and Hephaestus also both crafted iron picks, but had trouble finding safe footing in their tunnels. A skeleton killed Poseidon. He respawned, gathered wood and started a second mine.

The [source changes](DECISIONS/0009-civilization.md) add standing inventory-based goals with visible steps, terrain grading, personal expeditions, gardening, meal delivery and civic storage. Signed check-ins can query the agent's own status without sending a task. Desktop history survives a relaunch, stays scoped to the world and stable slot and can be read offline. It starts with the new version. A 128-message test uses an isolated IndexedDB implementation.

Measured on Windows with Java 25, Minecraft Java 26.4 and disposable loopback servers. The fixtures do not use external AI. Tick counts measure simulation progress. Accelerated results do not measure real-time speed with a client attached.

| Trial | Observed outcome |
| --- | --- |
| Ten empty inventories, seed 1, normal difficulty, 100 target TPS | One trial built a 32-placement starter with a torch, recorded three four-board donations, built an unlit 86-placement medieval house and observed Hades obtain a diamond by tick 8,034. Another reached a diamond by tick 11,037 during house supply. Both trials ended at pickup, before return routing was added. |
| Ten empty inventories, seed 1, 65 target TPS | A later run passed at tick 6,037 with ten timber carriers, three stone pickaxes, a lit starter and a larger house underway. The spare-pick build repeated this at tick 6,033, with raw iron observed as well. A subsequent run with survey retreat recovery passed at tick 6,033 with ten timber carriers, two stone picks, a completed starter and the house in supply. The regrouping run finished at tick 6,032 with ten carriers, three stone picks and an unlit starter. The final repeat with crouched crossings passed at 6,034 with the same counts and the larger house in supply at shutdown. |
| Longer return trials | Several intermediate runs reached the 36,000-tick deadline without bringing a diamond to the surface. One completed a 76-placement house. Another halted at 37/76. Faults included water at the feet, cave combat, scarce timber and an unreachable building aisle. Some of these cases now have targeted recovery. Generated-world return remains unverified. An additional 100 target TPS run with the shelter exit changes recorded ten log carriers, three stone picks, four raw iron on one player and a lit starter. It did not meet the diamond objective in 36,000 ticks. |
| Isolated mining hillside | With prepared ore seams and trees, Hades started empty, made wooden, stone and iron picks, smelted three ingots, picked up two diamonds below the entrance and walked back to the original elevation. The 80 target TPS run passed at tick 3,365 and repeated at 3,405 after the route changes. The tread protection build also passed at 3,365 and recorded two diamonds on the way out. In a separate isolated test with one cobblestone and an iron pick, the miner spent the block, stepped onto the new support and left the original stone intact at tick 74. With no lower support, a second isolated case used the side of the existing stone block. The miner crouched, placed one cobblestone and reached the new level tread by tick 76. The full resource hillside repeated in 3,366 ticks with two diamonds on return. |
| Construction | Flat three-player empty start passed with all 32 placements. The three-player seed 1 run passed with 31 placements. The repeat with survey retreat recovery finished with a torch and all 32 placements at tick 1,725. With regrouping enabled, the flat and generated tests passed at ticks 1,877 and 2,428 respectively. Hermes took over Athena’s wall on seed 1. An uneven site with a mound, a low spot and litter passed with 32 at tick 2,011. The rotated house trial passed with 77 at tick 3,121. |
| Other isolated tests | Four boards delivered to a new chest, wheat planted and replanted with bread crafted after fixture ripening, a critically injured player collecting food and a separate two-player ration handoff with recovery. The spare-table test passed at tick 106, water-edge retreat at tick 65 and a verified shelter exit through a reclosed door at tick 1,961. After an unlit build, the second shift smelted charcoal and placed two exterior torches at tick 1,573. A swimmer crossed a 15-block-wide pond from the middle and exited at tick 123. A two-seed gardener planted, harvested after fixture ripening and replanted at tick 1,063. The gully trial passed at tick 831 after the fixture protection plane was moved above the staircase. A first run with the plane through the top of the route stopped on the lower steps. |

The Java build and 210 tests, 58 controller tests, 75 frontend tests, the embedded native build and both restart smoke phases passed. Rust reported 37 passes, four ignored integrations and two existing Windows restore failures during directory replacement. Keep the world lock intact. The upgraded app is running with local Ollama and the existing survival save. The final managed launch restored both completed structures and the dashboard conversation. All ten profiles were connected in Balanced Civilization at about 20 TPS with no human client. Some miners still pause and replan at cave edges and water. No diamond pickup was confirmed in this save.

## December 18 · Windows desktop and signed conversation

The source dashboard brought ten persistent agents online on Windows 11 and set all ten to Civilization. The development server recorded a cancelled initial survey, successful gathering, plank crafting, shared timber reports and a peer exchange. A later crew found no visible safe site with a clear work area and halted at 0 of 32 placements. That initial survey produced no building. See the later verified starter above. The private app used Ollama on loopback. No account tokens, paid inference or world modifications outside server gameplay were used.

Signed allowlisted player conversation now has a local speech-only route. The bridge test verified a visitor greeting and rejection on all three privileged routes. An isolated in-memory Ares session returned direct greeting and task replies and a free-form reply from local qwen3:0.6b. An authenticated human had joined before this change. The live server later logged a successful greeting reply and an addressed Ollama reply. Client-side rendering of the new status questions still needs a check. The native **Saved accounts** command returned an empty list. Browser sign-in and revocation were exercised with test identities only. [Account and chat authority](DECISIONS/0008-player-chat-and-plan-access.md).

The [mountain chalet](SCHEMATICS.md#mountain-chalet) adapts its supports and entrances to the grade while keeping the building intact. The native preview rendered. Minecraft Java 26.4 verified all 166 schematics in the local batch, including three palette samples and one terrain study. The batch covered 2,781,249 blocks and 262 states at data version 5136. The terrain study used 150 of 361 observed columns and estimated the rest. This is external schematic export only.

With Temurin 25.0.5.1 and Node 24.24.0, the Gradle build passed 209 Java tests, including player chat parsing. The controller passed 58 tests and desktop passed 69. The embedded Windows development host built successfully. Isolated survival runs on the standard flat fixture with empty inventories passed the starter shelter at 2,075 ticks and architecture at 4,018 ticks. Rust passed 37 tests with four ignored and two existing Windows restore failures. The timestamp test now opens its disposable file for writing. No installer was rebuilt.

## Evidence by milestone

| Area | Observed result |
| --- | --- |
| M0–M1 | Pinned Java 25, Minecraft Java 26.4, Fabric and Carpet. Ten persistent survival profiles, permission refusals, cancellation, TAB packets, death, respawn and saved identities across restart. |
| M2–M3 | Follow, detours, climb and descent, sight and hazard guards, timed mining, pickups, crafting, smelting, equipment, sleep, farming, feeding, limited defense and death recovery exercised on dedicated servers. |
| M4–M5 | Per-slot local assignments, concurrent reply-only conversations, structured design proposals, world-scoped memory, traits, priorities, home and bounded goals. Ten concurrent model replies took 811 ms median and 1,287 ms maximum in the latest warm test on this Mac. No paid inference. [Provider limits](PROVIDERS.md) and [timings](PERFORMANCE.md). |
| M6–M7 | Visible shared storage, reservations, harvest reports, directed handoffs and narrow peer follow-up. Three empty players completed a lit starter shelter in a fixture and in normal generation. A restart preserved receipts. Separate trials replaced a missing plank manually and under maintenance authorization. |
| M8 | Eight ordinary house profiles, ladder-access lookout, three-gabled lodge and nine site modules. Imported shelters remain bounded by [geometry and material checks](IMPORTS.md). Studio exports more complex manors with optional terrain studies. |
| M9 | Session-limited autonomous expansion, style selection, 32 completed structures, location-sharing, peer exchanges, supply trips and limited repairs. Household economies, general resource logistics and political simulation remain out of scope for this build. |
| M10 | Local Tauri management app, world observations, chat inbox, model telemetry, WebGL project and Studio views, snapshot browser, settings and controls. Chrome and WebKit exercised the Studio from first launch through export. |
| M11 | Adaptive budgets, server and host metrics, backup rotation, verified restore, upgrade snapshot and recovery guards. The longer 24,000-tick trial averaged 19.989 TPS with considerable idle time. A later 6,000-tick run averaged 7.55 active tasks and 20.000 TPS. |
| M12 | Private Apple Silicon app and cross-built Windows x64 installer. Each artifact passed 251 runtime file checks. The isolated cold Mac integration test passed in 335.86 seconds and verified a 41-file backup. The Mac executable has a local ad hoc signature. Neither artifact carries a distribution signature. |

## Construction results

* **Starter.** A normal seed 1 crew found a site at 147, 71, 157. Hermes gathered extra wood to cover Athena’s wall. Atlas made a bench, wooden pickaxe, furnace and charcoal. The crew installed 24 oak planks, six birch planks, a door and torch before nightfall, verified at tick 2,200. A repeat completed 31 unlit placements. A normal seed 8675309 trial also completed an unlit shelter. The Windows repeat with arranged timber and stone and three empty players finished all 32 placements including the torch before nightfall in 2,082 phase ticks.
* **Medieval house.** An empty crew on unmodified seed 1 completed 76 verified placements at 147, 70, 163 before nightfall in 4,800 probe ticks. A separate controller-driven seed 1 build with two Qwen models is available locally. Its entrance is at 161, 71, 149. Both were unlit.
* **Forest lodge.** On the isolated flat fixture with a planted grove and eight stone blocks, three empty players made tools, crafted and installed five torches, and built the 500-placement lodge after dusk. Both helpers used the foreman’s workbench for two wooden axes each. The test verified the door, actual materials, post axes, stair orientation and slab halves at probe tick 17,800 with a 100 TPS target. A separate prepared-stock trial turned the building to avoid a trench and finished 503 placements including three paid footings. The private lodge copy restored all 500 placement receipts. All three players joined and answered using the two local models.
* **Wilderness limits.** The large lodge has no successful empty-start wilderness result yet. In one normal-speed seed 1 trial of an earlier 498-placement plan a helper retreated at 132 placements. Later accelerated trials included site refusals, a zombie killing a helper and a spider killing the foreman after wall reassignment. The final approach can pause gathering for short retreats. Death ends the task. A worker's carried stock does not transfer when another worker takes over the wall.
* **Manor design.** Three original examples range from 17,082 to 17,263 occupied cells. The Java verifier checked 168 files and 2,881,241 occupied cells, including 162 parameter combinations, the three exported examples and three terrain fits from real observations. The matrix checks source coordinates against exported cells. All files passed block-state parsing, connectivity, support, gravity and paired-half checks. Native and browser exports matched the corresponding uncompressed inputs. No live placement or simulation of subsequent updates is implied. See [ADR 0007](DECISIONS/0007-design-studio.md).

## Verification and gaps

The Java suite passed 207 tests, controller 54, desktop TypeScript 64 and Rust 41 with four optional integration cases excluded by default. Both npm audits reported zero known vulnerabilities at check time. The native Studio model test ran separately, as did strict Clippy checks for both package targets. Reproduce using [testing](TESTING.md) and [handoff](SESSION_HANDOFF.md).

On Windows 11 x64 the source server passed the isolated restart suite. A transient access denial during atomic inbox replacement left one reply pending. With bounded retries on the writer thread, the warm ten-player probe passed with a 589 ms median and 887 ms maximum. In a separate normally generated survival world, all ten identities and positions matched after saving and restarting. The server status query returned Java 26.4 with 10 of 20 slots occupied. All ten answered a group question via local Ollama in 478–1,077 ms.

The Windows native development dashboard built with Rust 1.97.1 and the embedded frontend. Overview showed ten agents, observed terrain and live tick rate while the console owned the server. All 64 frontend tests passed. The Windows Rust suite had 35 passes, four ignored integrations and three failures, reproduced serially. Two tests failed during backup replacement and one could not change a test file's modification time. Verify restore on disposable data before relying on it.

A signed-in human client is still needed for actual login, TAB appearance, animations, skin and equipment rendering. Native Windows installation, running alongside a game on Windows, long unattended operation, external account authorization, third-party schematic editor testing and signing remain unverified. The large Studio designs currently stop at schematic export. Survival builders cannot yet execute those large plans or arbitrary imports. No models, worlds, acceptance records or secrets are shipped.
