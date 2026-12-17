# Changelog

## 0.1.0 (unreleased)

- First port of the DPC plugin Merchants: villager shopkeepers, per-item buy and sell prices, stock limits and restock, trading by form (dialog) and by command, operator commands and edit form, reconcile of villagers, `clear confirm`.
- Depends on the economy mod's `EconomyApi` (economy 0.4.0 or later).
- Trades go through `EconomyApi.buy` and `sell` with the item move as a callback; counters saved before the call and put back on refusal; nothing is ever dropped; selling never raises stock (a per-line sell cap instead).
- A sale whose item take throws half way gives back what was taken; a callback that throws any `Throwable` is a refusal; after `WRITE_FAILED` or an exception from the economy the counters stay as saved (never put back above the truth).
- `scripts/run-merchants-kill-test.sh`: kill -9 around buys and sells on a real server (needs the unreleased economy build with `EconomyApi`).
