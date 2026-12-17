#!/usr/bin/env bash
# Real-server proof of the trade order under kill -9: buys and sells are cut off at several moments, the server restarts on the same
# data, and the player's coins plus goods and the merchant's counters are checked. Needs the economy build that has EconomyApi
# (buy/sell with a callback; unreleased when this was written) and an Arbor agent with PlayerSave.
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<official server.jar> ARBOR_REPO=<arbor checkout, built: ./gradlew jars> \
#     ECONOMY_REPO=<economy checkout, built: ./gradlew jar> ARBOR_SERVER_DIR=<empty folder with the accepted eula.txt> \
#     /root/scratch/heavy-run.sh scripts/run-merchants-kill-test.sh
#
# Prices: bread buy 5, sell 2, stock limit 1000, no restock. Every round: baseline (purse P, bread B, stock S, bought K) is read
# after `save-all flush`; one trade is started by command; the server is killed with kill -9 at a chosen moment; after the restart
# the state is read again and must satisfy, for a buy of q:
#   (P, B) is the old pair or (P - 5q, B + q)     coins plus goods never grow or vanish
#   S + (B - B0) <= S0                            the stock is never above what the goods the player holds imply
#   S >= S0 - q                                   no more than the trade's quantity is lost
# and for a sell of q:
#   (P, B) is the old pair or (P + 2q, B - q)
#   S == S0                                       selling never raises the stock
#   K >= B0 - B and K <= K0 + q                   a payment is always counted against the sell cap
# Moments: right after the command (delays 0, .05, .15, .4 s: where the kill lands depends on the machine, the check holds at every
# moment) and, exact, right after the economy's "api: buy|sell" commit line and right after the merchant's own log line.
# A final, informational round runs with flush-player-save=false and only prints what a kill leaves (the README names this limit).
# Run only when a real-server slot is free (the parent schedules it). Loopback, offline mode, our own PIDs only. Default port 25744.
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
PORT="${ARBOR_PORT:-25744}"
export DO_NOT_TRACK=1
source "$ARBOR_REPO/scripts/test-server-lib.sh"

arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
arbor_prepare_dir "$DIR" "$PORT" 1
rm -f "$DIR"/mods/*.jar
cp "$ECONOMY_REPO/build/libs/economy.jar" "$HERE/build/libs/merchants.jar" "$DIR/mods/"
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
export ARBOR_REPO
BOT=(python3 -I "$HERE/scripts/shop_bot.py" "$PORT" ShopBot)
as_bot() { echo "execute as ShopBot run $*" >&3; }
cd "$DIR"
trap arbor_cleanup EXIT
mkdir -p config
BOT_PID=""
ROUND=0

kill_hard() { # kill -9 our own server PID: no save, no shutdown hook
  kill -9 "$PID"; wait "$PID" 2>/dev/null || true; exec 3>&-; rm -f console.in; PID=""
  if [ -n "$BOT_PID" ]; then kill "$BOT_PID" 2>/dev/null || true; BOT_PID=""; fi
}
purse_file() { ls arbor-data/economy/players/*.properties | head -1; }
purse_now() { sed -n 's/^coins=//p' "$(purse_file)"; }
# the bread record: m.0.i.bread=1;item;buy;sell;limit;minutes;stock;lastRestock;bought
bread_field() { sed -n 's/^m\.0\.i\.bread=//p' arbor-data/merchants/server.properties | awk -F';' -v n="$1" '{print $n}'; }
stock_now() { bread_field 7; }
bought_now() { bread_field 9; }
bread_now() { # waits for a NEW answer line of our own `clear ... 0`, never reads an old one
  local before; before=$(grep -c 'Found [0-9]* matching item\|No items were found' "$LOG" || true)
  echo "clear ShopBot minecraft:bread 0" >&3
  for _ in $(seq 1 $(( 20 * ${ARBOR_WAIT_SCALE:-3} ))); do
    [ "$(grep -c 'Found [0-9]* matching item\|No items were found' "$LOG" || true)" -gt "$before" ] && break
    sleep 1
  done
  grep 'Found [0-9]* matching item\|No items were found' "$LOG" | tail -1 | sed -n 's/.*Found \([0-9]*\) matching item.*/\1/p; /No items were found/s/.*/0/p'
}
join_bot() { # stay seconds
  "${BOT[@]}" "$(bot_stay "$1")" --events > "bot_$ROUND.log" 2>&1 &
  BOT_PID=$!
  wait_for 'ShopBot joined the game' 40
  sleep 3
}
boot() { # starts the server on the same data and joins the bot
  ROUND=$((ROUND + 1))
  start_server "r$ROUND.log"
  wait_for 'Done (' 240
  wait_for 'loaded: /merchants (1 merchant(s)' 60
  join_bot 150
}
snapshot() { # reads P B S K of the running server after a flush
  echo "save-all flush" >&3; wait_for 'Saved the game' 40
  P0=$(purse_now); B0=$(bread_now); S0=$(stock_now); K0=$(bought_now)
  [ -n "$P0" ] && [ -n "$B0" ] && [ -n "$S0" ] && [ -n "$K0" ] || { echo "could not read the baseline (P=$P0 B=$B0 S=$S0 K=$K0)" >&2; exit 1; }
}
fail() { echo "FAIL round $ROUND ($WHAT): $*  [before P=$P0 B=$B0 S=$S0 K=$K0; after P=$P B=$B S=$S K=$K]" >&2; exit 1; }
read_after() { P=$(purse_now); B=$(bread_now); S=$(stock_now); K=$(bought_now); }

trade_and_kill() { # kind(buy|sell) qty moment(d0|d05|d15|d40|commit|logged)
  local kind=$1 q=$2 moment=$3
  WHAT="$kind $q at $moment"
  snapshot
  as_bot merchants "$kind" Baker bread "$q"
  case "$moment" in
    d0) ;;
    d05) sleep 0.05 ;;
    d15) sleep 0.15 ;;
    d40) sleep 0.4 ;;
    commit) wait_for "api: $kind " 20 ;;
    logged) if [ "$kind" = buy ]; then wait_for "bought $q minecraft:bread from Baker" 20; else wait_for "sold $q minecraft:bread to Baker" 20; fi ;;
  esac
  kill_hard
  boot
  read_after
  local price=5; [ "$kind" = sell ] && price=2
  if [ "$kind" = buy ]; then
    { [ "$P" = "$P0" ] && [ "$B" = "$B0" ]; } || { [ "$P" = $((P0 - 5 * q)) ] && [ "$B" = $((B0 + q)) ]; } || fail "coins and goods are neither old nor new"
    [ $((S + B - B0)) -le "$S0" ] || fail "the stock is above what the goods imply (goods would be created)"
    [ "$S" -ge $((S0 - q)) ] || fail "more stock lost than the trade's quantity"
  else
    { [ "$P" = "$P0" ] && [ "$B" = "$B0" ]; } || { [ "$P" = $((P0 + 2 * q)) ] && [ "$B" = $((B0 - q)) ]; } || fail "coins and goods are neither old nor new"
    [ "$S" = "$S0" ] || fail "selling changed the stock"
    [ "$K" -ge $((B0 - B)) ] && [ "$K" -le $((K0 + q)) ] || fail "the sell counter does not match what was paid"
  fi
  echo "ok  round $ROUND: $WHAT -> purse $P0>$P, bread $B0>$B, stock $S0>$S, bought $K0>$K ($price coins each)"
  if grep -q 'ERROR' "r$ROUND.log"; then grep 'ERROR' "r$ROUND.log" | head -5 >&2; fail "the restart logged an ERROR"; fi
}

echo "== setup: merchant Baker, bread 5/2, limit 1000, no restock, bread in hand"
start_server r0.log
wait_for 'Done (' 240
# a first join makes the server learn the bot's real (offline) id: `op <name>` for a name it has never seen ops another id
"${BOT[@]}" 9 --events > bot_00.log 2>&1 || true
wait_for 'ShopBot left the game' 40
echo "op ShopBot" >&3
sleep 3   # the operator entry must be in force before the bot joins and runs an operator command
echo "difficulty peaceful" >&3
"${BOT[@]}" "$(bot_stay 150)" --events --run="merchants create Baker" > bot_0.log 2>&1 &
BOT_PID=$!
wait_for 'reply to ShopBot: Merchant Baker placed' 40
as_bot merchants set Baker bread 5 2 1000 0
wait_for 'Baker: bread buy 5, sell 2, limit 1000, restock 0 min' 20
echo "give ShopBot minecraft:bread 20" >&3
sleep 2
# the starter coins are items; trades use the coinpurse, so the bot deposits the coins it holds
as_bot deposit
wait_for 'ShopBot deposited 50' 20
# a big purse, so that no round runs out of coins (each buy costs 20)
for i in 1 2 3 4 5 6; do
  as_bot econ createcurrency 64
  sleep 1
  as_bot deposit
  for _ in $(seq 1 $(( 20 * ${ARBOR_WAIT_SCALE:-3} ))); do [ "$(grep -c 'ShopBot deposited 64' "$LOG" || true)" -ge "$i" ] && break; sleep 1; done
  [ "$(grep -c 'ShopBot deposited 64' "$LOG" || true)" -ge "$i" ] || { echo "the purse top-up $i did not deposit 64" >&2; exit 1; }
done
WHAT=setup
snapshot
as_bot merchants buy Baker bread 4
wait_for 'bought 4 minecraft:bread from Baker for 20' 20
as_bot merchants sell Baker bread 2
wait_for 'sold 2 minecraft:bread to Baker for 4' 20
kill_hard
ROUND=0

echo "== buys, killed at each moment"
boot
for moment in d0 d05 d15 d40 commit logged; do
  trade_and_kill buy 4 "$moment"
done
echo "== sells, killed at each moment (bread is bought first when the bot holds too little)"
for moment in d0 d05 d15 d40 commit logged; do
  if [ "$(bread_now)" -lt 8 ]; then
    as_bot merchants buy Baker bread 10
    wait_for 'bought 10 minecraft:bread from Baker' 20
  fi
  trade_and_kill sell 4 "$moment"
done

echo "== informational: flush-player-save=false, a sale killed right after the economy's commit (the README's known limit)"
stop_server
printf 'flush-player-save=false\n' > config/economy.properties
boot
if [ "$(bread_now)" -lt 8 ]; then as_bot merchants buy Baker bread 10; wait_for 'bought 10 minecraft:bread from Baker' 20; fi
snapshot
as_bot merchants sell Baker bread 4
wait_for 'api: sell ' 20
kill_hard
boot
read_after
echo "limit: purse $P0>$P, bread $B0>$B (coins and goods both old or both new is NOT promised with this setting)"
stop_server
trap - EXIT
echo "merchants kill test: PASS"
