# 0030 · Enchanting, brewing and carried potions

Accepted December 20, 2026

## Decision

An owner can ask for an enchanting table, enchanting or a batch of potions. These jobs use the same server work queue, local station checks and player inventory as other survival tasks. The desktop and server validate a finite set of orders. A conversation cannot supply a menu click, an arbitrary recipe or an effect.

Enchanting uses the offers in the vanilla table menu and spends the worker’s lapis and experience. Brewing fills bottles from visible water and uses an existing or newly placed stand, with fuel and ingredients supplied from inventory. The job checks actual bottles at each step and accounts for remaining fuel between batches. An order may fail for missing supplies or a blocked station.

The survival reflex can drink a carried fire-resistance potion in lava or during a dangerous burn, or a healing potion at low health in combat. The escape movement continues during the drink. An active effect suppresses redundant doses. Planned preparations can use longer bottles. A stop releases use of the item.

## Verification

The isolated `smokeEnchanting`, `smokeBrewing` and `smokePotionReflex` fixtures supply ingredients, experience and hazards. They check costs, outputs and effects through player actions. They do not measure independent gathering of every ingredient or winning the dragon fight. No fixture runs on the player’s world.
