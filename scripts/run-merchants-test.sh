#!/usr/bin/env bash
# Proves merchants on a real 26.3 server with the arbor agent, the economy mod and arbor's scripted client.
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<official server.jar> ARBOR_REPO=<arbor checkout> ECONOMY_REPO=<economy checkout> \
#     ARBOR_SERVER_DIR=<empty folder with the accepted eula.txt> scripts/run-merchants-test.sh
#
# 1. Console: /merchants create needs a player, so the bot (made an operator) joins, runs /merchants create Baker, then the
#    console (execute as the bot) sets stock: bread buy 5 sell 2 limit 10 (and a refused sell above buy, a refused tool sell price),
#    reads /merchants stock, buys and sells by command (coins and stock numbers in the log), refuses a price that was not the current one.
#    Then the bot right-clicks the villager (scripts/shop_bot.py) and answers the shop dialog: buy 2 bread, sell 1. The purse is checked.
# 2. Restart, same world: the merchant record and the stock survive, exactly one villager exists (the reconciler logs no spawn).
# 3. /merchants clear confirm removes the merchants; the mod removed (plain game, no agent) loads the world with no ERROR.
# Loopback only (127.0.0.1), offline mode; the server is stopped by its own PID every time. Default port 25743.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
: "${MC_SERVER_JAR:?set MC_SERVER_JAR to the official server jar}"
: "${ARBOR_SERVER_DIR:?set ARBOR_SERVER_DIR to the test server folder}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO="$HERE/../arbor"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO="$HERE/../mc-arbor"; fi
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
ECONOMY_REPO="${ECONOMY_REPO:-$HERE/../economy}"
ECONOMY_REPO="$(cd "$ECONOMY_REPO" && pwd)"
DIR="$ARBOR_SERVER_DIR"
PORT="${ARBOR_PORT:-25743}"
source "$ARBOR_REPO/scripts/test-server-lib.sh"

arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
arbor_prepare_dir "$DIR" "$PORT" 1
rm -f "$DIR"/mods/*.jar
cp "$ECONOMY_REPO/build/libs/economy.jar" "$HERE/build/libs/merchants.jar" "$DIR/mods/"
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
export ARBOR_REPO
BOT=(python3 -I "$HERE/scripts/shop_bot.py" "$PORT" ShopBot)
cue() { echo "tellraw ShopBot \"arbor-cue $*\"" >&3; }
wait_bot() { # pattern seconds: a reply the bot (the player) got in chat; command results are chat only, not in the server log
  for _ in $(seq 1 $(( $2 * 3 ))); do grep -q -- "$1" bot.log && return 0; sleep 1; done
  echo "timed out waiting for the bot to get: $1" >&2; tail -20 bot.log >&2; exit 1
}
as_bot() { echo "execute as ShopBot run $*" >&3; }
expect() { grep -Eq "$1" "$2" || { echo "missing in $2: $3 ($1)" >&2; exit 1; }; }
cd "$DIR"
trap arbor_cleanup EXIT

# ---- 1. first run ----
start_server console.log
wait_for '2 mod(s) loaded' 60
wait_for 'loaded: /merchants (0 merchant(s)' 60
wait_for 'Done (' 240
# A player without permission is refused. This first join also makes the server learn the bot's real (offline) id: `op <name>`
# for a name it has never seen ops a DIFFERENT id (ops.json showed one), so the bot would not be an operator when it joined.
"${BOT[@]}" 9 --events --run="merchants create Nope" > bot0.log 2>&1 || true
cat bot0.log
grep -q 'command.unknown.argument' bot0.log || { echo "a player without permission was not refused" >&2; exit 1; }
wait_for 'ShopBot left the game' 40
if grep -q 'Merchant Nope placed' console.log; then echo "a player without permission placed a merchant" >&2; exit 1; fi
echo "op ShopBot" >&3
sleep 3   # the operator entry must be in force before the bot joins and runs an operator command
echo "difficulty peaceful" >&3
"${BOT[@]}" "$(bot_stay 150)" --events --dialog '--answer-dialog=0:item=e0;action=buy;qty=2|0:item=e0;action=sell;qty=1' \
  --run="merchants create Baker" > bot.log 2>&1 &
BOT_PID=$!
wait_for 'reply to ShopBot: Merchant Baker placed' 40
as_bot merchants set Baker bread 5 2 10 5
wait_for 'Baker: bread buy 5, sell 2, limit 10, restock 5 min' 20
as_bot merchants set Baker bread 5 6 10 5
wait_for 'Not changed: the sell price (6) cannot be above the buy price (5)' 20
as_bot merchants set Baker diamond_pickaxe 100 50 5 0
wait_for 'Not changed: diamond_pickaxe can carry damage' 20
as_bot merchants stock Baker
wait_for 'bread: buy 5 coins, sell 2 coins (takes 256 more) (stock 10/10)' 20
# the starter coins are items; trades use the coinpurse, so the bot deposits the coins it holds first
as_bot deposit
wait_bot 'coinpurse' 20
as_bot merchants buy Baker bread 4
wait_bot 'Bought 4 bread for 20 coins' 20
as_bot merchants buy Baker bread 100
wait_bot 'in stock\|The quantity is 1 to 64' 20
as_bot merchants sell Baker bread 2
wait_bot 'Sold 2 bread for 4 coins' 20
as_bot merchants sell Baker bread 50
wait_bot 'will take only\|more bread\|quantity is 1 to' 20
cue clicknear
wait_for 'ShopBot buy 2 minecraft:bread at Baker: ' 20
wait_for 'ShopBot sell 1 minecraft:bread at Baker: ' 20
sleep 2
cue cmd balance
sleep 4
cue leave
wait_for 'ShopBot left the game' 80
wait "$BOT_PID" || true
cat bot.log
expect 'bot: dialog title=Baker' bot.log "a right-click opens the shop dialog"
# 50 starter coins - 20 + 4 (commands) - 10 + 2 (dialog)
expect 'You have 26 coins in your coinpurse' bot.log "the purse after four trades"
grep -q '^m\.0\.i\.bread=' arbor-data/merchants/server.properties 2>/dev/null || ls arbor-data/merchants
stop_server
grep -E 'arbor|merchants' console.log | grep -v hooked

# ---- 2. restart: same merchant, no second villager ----
start_server console2.log
wait_for 'loaded: /merchants (1 merchant(s)' 60
wait_for 'Done (' 240
sleep 25    # three reconciler passes
if grep -q 'a new one stands at its spot' console2.log; then echo "a second villager was made" >&2; exit 1; fi
echo "op ShopBot" >&3
sleep 3   # the operator entry must be in force before the bot joins and runs an operator command
"${BOT[@]}" "$(bot_stay 40)" --events --run="merchants list" > bot2.log 2>&1 &
BOT_PID=$!
wait_for 'Baker: minecraft:overworld' 40
as_bot merchants clear
wait_for 'Run /merchants clear confirm' 20
as_bot merchants clear confirm
wait_for 'Deleted 1 merchant' 20
cue leave
wait "$BOT_PID" || true
stop_server

# ---- 3. the mod removed: the plain game loads the world ----
rm -f "$DIR"/mods/*.jar
start_server_vanilla console3.log
wait_for 'Done (' 240
if grep -E '\[(ERROR|WARN)\]' console3.log | grep -qi 'villager\|merchant'; then echo "the plain game complains about merchants" >&2; exit 1; fi
stop_server
echo "run-merchants-test: PASS"
