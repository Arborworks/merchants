# Merchants (Arbor mod)

Villager shopkeepers (operator-placed, never player-owned) that buy and sell plain items for the coins of the [economy](../economy) mod. A port of the DPC plugin
[Merchants](https://github.com/Dans-Plugins/Merchants) to [Arbor](https://github.com/Arborworks), the Minecraft 26.3 mod loader. Players need
no mod: the shop is a form of the game's own dialog screen, and every action also works as a command.

The plugin never built trading (its MVP only placed and listed merchants), so the trading design here is new.

## Install

Arbor 0.8.0 or newer, the economy mod (which provides `EconomyApi`; `depends=economy`), and `merchants.jar` in `mods/`.
There is no importer of data from the plugin in this version.
**Open item before release:** `depends=economy>=` in `resources/arbor-mod.properties` must name the first economy release that has
`EconomyApi` (`balance`, `buy`, `sell`, `transfer`). That release does not exist yet, so the number is set when it is cut.

## What it does

* An operator places a merchant where they stand (`/merchants create Baker`). It is a villager with no AI, invulnerable, persistent and
  named. Right-click it (either hand; the vanilla trading screen never opens) to open the shop.
* Each merchant has up to 16 items. Per item: a **buy** price (what a player pays; 0 = not for sale), a **sell** price (what a player
  gets; 0 = not wanted), a **stock limit** (0 = unlimited) and a **restock interval** in minutes (0 = never).
* Stock is a plain counter: buying lowers it, a restock sets it back to the limit. **Selling never raises it** (a server kill could then
  create goods). Instead each line counts what the merchant bought from players since the last restock, and stops buying at `sell-cap`
  (default 256 items per restock period; with restock interval 0 the cap is for good until `/merchants restock`).
* Merchants have no purse of their own: coins paid for goods leave the economy, coins paid for items are created. The sell cap bounds how
  many coins a line can create per period; keep sell prices low or 0.

## Commands (one root, `/merchants`)

| Command | Who | What |
|---|---|---|
| `shop <name>` | everyone, next to the merchant | open the shop form |
| `stock <name>` | everyone | list goods and prices in chat |
| `buy <name> <item> <qty>`, `sell <name> <item> <qty>` | everyone, next to the merchant | trade by command |
| `create <name>` | `merchants.create` (op 2) | place a merchant where you stand |
| `list` | `merchants.list` | merchants, where they are, whether the villager is loaded |
| `rename <name> <new>`, `move <name>` | `merchants.rename`, `merchants.move` | rename; move to where you stand |
| `delete <name>` | `merchants.delete` | remove the merchant and its villager |
| `clear confirm` | `merchants.delete` | delete EVERY merchant (see Removal) |
| `set <name> <item> <buy> <sell> <limit> <minutes>` | `merchants.edit` | add or change a stock line |
| `unset <name> <item>`, `restock <name>`, `edit <name>` | `merchants.edit` | remove a line; refill now; the edit form |

Names are one word of letters, digits, `_` and `-` (up to 24), unique ignoring case; underscores show as spaces above the villager. Items are
typed without namespace (`bread`, `oak_log`).

## Config (`config/merchants.properties`)

`interact-range=6` (blocks between player and villager), `max-quantity=64` (per trade, 2 to 2304), `sell-cap=256` (items a line buys per restock period).

## Trade safety

Everything is checked again when a form answer or command arrives: the merchant still exists and has its villager, the player is within
range, the price is the one that was shown (a changed price refuses the trade), the stock or room, the balance and the items really held.
Quantity 1 to `max-quantity`; prices and totals are overflow-safe.

* **Sell price above buy price is refused**, per item and across merchants (merchant A selling bread for 5 while B pays 6 would print coins).
* **Only plain vanilla items.** Arbor's item view shows id, count and `arbor_id` only: not damage, enchantments, contents or custom names.
  So a merchant cannot tell a worn or enchanted tool from a new one. It therefore **never buys** (a sell price is refused for) tools, weapons,
  armor, enchanted/written books, potions, maps, banners, heads, shulker boxes, bundles and similar items; it may still **sell** them new.
  Items with an `arbor_id` are never counted or taken. A plain item with a custom name is accepted and loses its name in the sale.
* The shop lines show what you can trade; an unknown item id is only found when it is given (the coins are then returned).

### Order of a trade, and what a server kill can do

Every trade runs through the economy's `buy` or `sell` call: the coins and the player's inventory are saved **together** by the economy's
crash-safe ledger (merchants never touches a purse), with all item moves inside the callback the economy runs. Merchants keeps one more
store, the merchant's counters, and saves it **before** calling the economy, putting it back if the call refuses or throws.

* **Buy:** the stock counter goes down and is saved; then `economy.buy` takes the coins and the callback gives the goods, only when the
  whole quantity fits into the inventory (never dropped on the ground, because dropped items are saved with the world, not the player, and a
  crash could copy them). Only empty slots count as room, with the game's own stack sizes: a buy
  may be refused although a partial stack could have taken it, but nothing is dropped.
* **Sell:** the "bought since restock" counter goes up and is saved; then `economy.sell` runs the callback (takes the items; a short take
  is given back only into the space it freed) and adds the coins. Stock is never raised.

| Kill | After the restart |
|---|---|
| buy, before the counter is saved | nothing changed |
| buy, after the counter, before the economy commits | coins and goods as before; the stock is lower by the quantity (a little stock lost) |
| buy, after the economy commits | coins spent and goods held, both saved; stock lower |
| sell, before the counter is saved | nothing changed |
| sell, after the counter, before the economy commits | coins and items as before; the sell cap is used up by the quantity (a little cap lost) |
| sell, after the economy commits | coins paid and items gone, both saved |

So coins plus goods never grow, and the stock never rises. (`CrashTest` runs a kill at every step against a model of the ledger.)
**Known limit:** this holds only if the economy saves the player together with the coins (`flush-player-save=true`, the default of the
crash-safe economy, unless that save fails). With `flush-player-save=false`, a player can buy, hand the goods to someone else, and get the
coins back if the server dies before the next player save; likewise a sale can be undone for the items only, leaving the coins and the items.
Failures that are not kills are handled and tested: a refused payment, a failed give (unknown item id: the coins stay), a short take, a
take that throws half way (what was taken is given back), a callback that throws (even an `Error`: it counts as a refusal), a failed
counter save, a purse that cannot be read. If the economy answers `WRITE_FAILED` or throws (it cannot say whether the coins moved), the
counter is left as saved instead of put back: the shop loses a little stock or sell cap until the next restock, and never gains any.
There is no "owed" balance and no bare withdraw or deposit: coins and goods move only inside `economy.buy` / `economy.sell`.

## Villagers, restarts and removal

A villager carries no data of this mod in the world except what Arbor must set on a live entity: custom name, no AI, invulnerable,
persistent. The merchant's number is kept in Arbor's side file for that entity, not on it.

* **Reconcile:** when a marked villager loads it is the recorded one (kept and tidied: name, flags, position), or a duplicate or a
  left-over (removed). A merchant whose villager is not loaded is left alone: a new villager is made only when the 3x3 chunks around the
  merchant are all loaded and the villager has been missing for 3 checks in a row (30 s). A killed or missing one is therefore replaced once.
* **Delete** removes the villager and the record. If its area is not loaded the merchant stays in `/merchants list` as "being deleted"
  and is finished when its villager loads.
* **Before removing the mod:** run `/merchants clear confirm`, then `/merchants list`; it must be empty. If merchants remain "being
  deleted", visit them. Villagers still standing when the mod is removed stay in the world as invulnerable, AI-less, named villagers
  (`/kill` them, or run the mod once more and `clear`). Nothing else is written to the world.
* Unreadable merchant data is kept as it is, that merchant is switched off, and nothing is rewritten. Data of a newer version is read-only.

## Not in this version

Player-owned shops, dynamic prices, wandering, skins, claim or faction integration, an importer for the plugin's data, change-making
between coin tiers (the economy has one coin). See `docs/arbor-api-gaps.md`.

## Build and test

`JAVA_HOME=<jdk 25> ARBOR_REPO=<arbor> ECONOMY_REPO=<economy, default ../economy> ARBOR_SKIP_SERVER=1 ./check.sh`
builds economy and merchants and runs `scripts/unit-test.sh` (plain-main tests, no game). `scripts/run-merchants-test.sh` is the real-server proof.

Credit: the idea, name and scope come from the DPC plugin Merchants (Dans-Plugins). MIT licence.
