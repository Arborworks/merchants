# Arbor API gaps found while porting Merchants

Left out or worked around; none blocks the mod.

1. **`ItemView` shows no components** (damage, enchantments, name, contents). Merchants cannot tell a worn tool from a new one, so it never buys tool-like items (a deny list by id). A `ItemView.components()` or a `plain()` flag would allow trading used goods safely.
2. **No item id check.** There is no way to ask whether `minecraft:xyz` is an item; a wrong id is found only when `Player.give` throws, after the coins are taken (and then refunded). A `Server.itemExists(id)` would refuse it at `/merchants set`.
3. **The real stack size of an item is not exposed** (and `Player.give` cannot say what did not fit), so the game's sizes are shipped as a list and only empty slots count as room (see README). `Server.maxStackSize(id)` would replace the list.
4. **No entity click in the scripted test client**, so the right-click path is not proven by `run-merchants-test.sh`.
5. **Villagers in unloaded chunks cannot be reached**: deleting a merchant there is finished when the villager loads (`onEntityLoad`); there is no "remove entity by uuid while unloaded".
6. **Entity flags persist in the world** (`setAiEnabled(false)`, `setInvulnerable(true)`, custom name): removing the mod leaves such villagers; `/merchants clear confirm` is the way out.
7. **A joint save of purse and inventory** is the economy's job (`EconomyApi.buy/sell` with a callback); merchants relies on it. A way for a mod to ask "has the player's save reached disk" would let it be tested on a real server.
