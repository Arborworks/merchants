# Changelog

## 0.1.0 (unreleased)

- First port of the DPC plugin Merchants: villager shopkeepers, per-item buy and sell prices, stock limits and restock, trading by form (dialog) and by command, operator commands and edit form, reconcile of villagers, `clear confirm`.
- Depends on the economy mod's `EconomyApi`.
- Trades go through `EconomyApi.buy` and `sell` with the item move as a callback; counters saved before the call and put back on refusal; nothing is ever dropped; selling never raises stock (a per-line sell cap instead).
