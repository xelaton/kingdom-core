#!/usr/bin/env bash
# CI check for server/xelabrain/autodeploy.sh: a stand-in server in tmux and a local pack.
#   bash tools/deploy/test-autodeploy.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
AD="$ROOT/server/xelabrain/autodeploy.sh"
T="$(mktemp -d)"; trap 'tmux kill-session -t kingdom 2>/dev/null; rm -rf "$T"' EXIT
FAILS=0
ok()   { echo "ok   - $*"; }
fail() { echo "FAIL - $*"; FAILS=$((FAILS + 1)); }
check() { if eval "$2"; then ok "$1"; else fail "$1"; fi; }

mkdir -p "$T/server/mods" "$T/server/logs" "$T/pack/mods"
git clone -q "$ROOT" "$T/repo"
git -C "$T/repo" config user.email ci@example.com; git -C "$T/repo" config user.name ci
# three commits: a start, one that changes no town files, one that does
git -C "$T/repo" checkout -q -B main
C1=$(git -C "$T/repo" rev-parse HEAD)
echo x >> "$T/repo/README.md"; git -C "$T/repo" commit -qam "Merge pull request #5 (batch)" -m "Shiny new mounts (fixes the mounts play test)"
echo y >> "$T/repo/README.md"; git -C "$T/repo" commit -qam "Merge pull request #6 (batch)" -m "CI: faster boot check"
echo z >> "$T/repo/README.md"; git -C "$T/repo" commit -qam "Merge pull request #7 (batch)" -m "Caves play test: wait for the mobs"
echo w >> "$T/repo/README.md"; git -C "$T/repo" commit -qam "Merge pull request #8 (batch)" -m "Brighter nights, held torch light, lighting play test"; C2=$(git -C "$T/repo" rev-parse HEAD)
mkdir -p "$T/repo/src/main/resources/data/kingdom_core/structure/town"
echo x >> "$T/repo/src/main/resources/data/kingdom_core/structure/town/ci-marker"
git -C "$T/repo" add -A; git -C "$T/repo" commit -qm "town change"; C3=$(git -C "$T/repo" rev-parse HEAD)
C4=$(git -C "$T/repo" rev-parse HEAD~1)   # used for the broken jar
git -C "$T/repo" checkout -q -B main "$C1"
git -C "$T/repo" update-ref refs/remotes/origin/main "$C3"
git -C "$T/repo" remote set-url origin "$T/repo"   # fetch from itself: no network in the test

cat > "$T/server/start.sh" <<'S'
#!/usr/bin/env bash
cd "$(dirname "$0")"
cat logs/latest.log >> logs/all.log 2>/dev/null; : > logs/latest.log
echo "start $(cat mods/kingdom_core-*.jar)" >> starts.txt
grep -q BROKEN mods/kingdom_core-*.jar && { echo "crash" >> logs/latest.log; exit 1; }
echo "[Server] Done (1.0s)!" >> logs/latest.log
while read -r line; do
  echo "> $line" >> logs/latest.log
  case "$line" in
    list) echo "There are $(cat online 2>/dev/null || echo 0) of a max of 8 players online" >> logs/latest.log ;;
    "kingdom admin town placeat"*) echo "Town build finished at x" >> logs/latest.log ;;
    stop) exit 0 ;;
  esac
done
S
chmod +x "$T/server/start.sh"
echo "old jar" > "$T/server/mods/kingdom_core-0.1.0.jar"
mkpack() { # commit jar-content
  echo "$1" > "$T/pack/server-commit.txt"
  printf '%s' "$2" > "$T/pack/mods/kingdom_core-0.1.0.jar"
  printf 'hash-format = "sha256"\n\n[[files]]\nfile = "mods/kingdom_core-0.1.0.jar"\nhash = "%s"\n' \
    "$(sha256sum "$T/pack/mods/kingdom_core-0.1.0.jar" | cut -d' ' -f1)" > "$T/pack/index.toml"
}
export SERVER_DIR="$T/server" REPO_DIR="$T/repo" PACK_BASE="file://$T/pack" PACK_SHA=local SETUP_CMD=true
# update notes go to a file instead of Discord
export NOTES_CMD="python3 $ROOT/server/xelabrain/post-update-notes.py --dry-run --out $T/notes.txt"
echo "WARN_SECONDS=6" > "$T/server/autodeploy.conf"
S="$T/server"; jar() { cat "$S"/mods/kingdom_core-*.jar; }; up() { tmux has-session -t kingdom 2>/dev/null; }
logs() { cat "$S/logs/all.log" "$S/logs/latest.log" 2>/dev/null; }

tmux new-session -d -s kingdom "$S/start.sh"; sleep 1

bash "$AD"
check "no server-commit.txt in the pack: nothing happens" '[ "$(jar)" = "old jar" ] && up'

echo 1 > "$S/online"; mkpack "$C2" "jar v2"; bash "$AD"
check "update with a player online: new jar, server back up" '[ "$(jar)" = "jar v2" ] && up'
check "players got the countdown" 'logs | grep -q "restarts in 6 seconds"'
check "repo moved to the new commit" '[ "$(git -C "$T/repo" rev-parse HEAD)" = "$C2" ]'
check "no town change: town not re-placed, NPCs checked" '! logs | grep -q placeat && logs | grep -q "town npcs"'

check "update notes: player-facing titles only, test asides dropped" \
  'grep -qx -- "- Shiny new mounts" "$T/notes.txt" && grep -qx -- "- Brighter nights, held torch light" "$T/notes.txt" && ! grep -q "Caves" "$T/notes.txt" && ! grep -qi "boot check\|play test" "$T/notes.txt" && grep -q "desktop shortcut" "$T/notes.txt"'
rm -f "$T/notes.txt"

rm -f "$S/online"; N=$(wc -l < "$S/starts.txt"); bash "$AD"
check "already up to date: no restart" '[ "$(wc -l < "$S/starts.txt")" = "$N" ]'

mkpack "$C3" "jar v3"; bash "$AD"
check "town files changed: town re-placed" 'logs | grep -q "placeat -3960 -1688" && grep -q "Town re-placed" "$S/logs/autodeploy.log"'
check "nothing player-facing in an update: no notes" '[ ! -e "$T/notes.txt" ]'
check "empty server: no countdown this time" '[ "$(logs | grep -c "restarts in")" = 1 ]'

mkpack "$C4" "BROKEN jar"; bash "$AD"
check "a version that won't start is rolled back" '[ "$(jar)" = "jar v3" ] && up && [ "$(git -C "$T/repo" rev-parse HEAD)" = "$C3" ]'
N=$(wc -l < "$S/starts.txt"); bash "$AD"
check "the failed version isn't retried" '[ "$(wc -l < "$S/starts.txt")" = "$N" ]'

touch "$S/autodeploy.off"; mkpack "$C1" "jar v5"; bash "$AD"
check "paused: nothing happens" '[ "$(jar)" = "jar v3" ]'
rm "$S/autodeploy.off"

tmux send-keys -t kingdom stop Enter; sleep 1; bash "$AD"
check "server off: installed but left off" '[ "$(jar)" = "jar v5" ] && ! up'
bash "$AD" --status > "$T/status.txt"
check "--status works" 'grep -q "Deployed:  $C1" "$T/status.txt"'

echo "--- autodeploy.log"; cat "$S/logs/autodeploy.log"
python3 "$ROOT/tools/deploy/test_update_progress.py" || FAILS=$((FAILS + 1))
[ "$FAILS" = 0 ] && echo "Auto-deploy: all checks passed." || { echo "::error::Auto-deploy: $FAILS check(s) failed"; exit 1; }
