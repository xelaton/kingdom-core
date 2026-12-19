#!/usr/bin/env bash
# One-time install of the Kingdom Core server on xelabrain.
# Safe to run again: it skips what is already done and updates the mod jars.
#
#   bash setup.sh            # installs into ~/kingdom-core-server
#   bash setup.sh /some/dir  # installs somewhere else
#
# Needs Java 21 first (see SETUP.md step 1). Does not use sudo.

set -euo pipefail

NEOFORGE_VERSION="21.1.268"
TF_VERSION="4.8.3344"
RU_VERSION="0.6-neoforge-21.1"
LITHO_VERSION="1.8.1-neoforge-21.1"
TECTONIC_VERSION="bI5cwLwn"   # Tectonic 3.0.12 (Modrinth version id)
GECKOLIB_VERSION="4.7.7"      # same as gradle.properties (animated enemies; Fantasy Armor needs 4.7.7+)
BETTER_COMBAT_VERSION="VhIOvcXP"   # Better Combat 2.4.0 (Modrinth version id, same as gradle.properties)
PLAYERANIMATOR_VERSION="HJZB6bmA"  # Player Animator 2.0.4, needed by Better Combat
CLOTH_CONFIG_VERSION="hKRoaPL6"    # Cloth Config 15.0.166, needed by Better Combat
CURIOS_VERSION="8lywiRts"          # Curios 9.6.1, the ring slot for class rings (same as gradle.properties)
FANTASY_ARMOR_VERSION="zp0jA17O"   # Fantasy Armor 1.3.1: the 3D armor looks our gear wears (same as gradle.properties)
FANTASY_WEAPONS_VERSION="KTq0GVPl" # Fantasy Weapons 1.0: the big weapon models our gear wears
REPO="xelaton/kingdom-core"
SERVER_DIR="${1:-$HOME/kingdom-core-server}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

log() { echo "[setup] $*"; }

JAVA=java
[ -x /usr/lib/jvm/java-21-openjdk-amd64/bin/java ] && JAVA=/usr/lib/jvm/java-21-openjdk-amd64/bin/java
if ! "$JAVA" -version 2>&1 | grep -q 'version "21'; then
  echo "Java 21 is not installed. Run: sudo apt install -y openjdk-21-jre-headless" >&2
  exit 1
fi

mkdir -p "$SERVER_DIR/mods"
cd "$SERVER_DIR"

# 1. NeoForge server
if [ ! -f "libraries/net/neoforged/neoforge/${NEOFORGE_VERSION}/unix_args.txt" ]; then
  log "Installing NeoForge ${NEOFORGE_VERSION} server..."
  curl -fL -o neoforge-installer.jar \
    "https://maven.neoforged.net/releases/net/neoforged/neoforge/${NEOFORGE_VERSION}/neoforge-${NEOFORGE_VERSION}-installer.jar"
  "$JAVA" -jar neoforge-installer.jar --installServer
  rm -f neoforge-installer.jar neoforge-installer.jar.log
else
  log "NeoForge ${NEOFORGE_VERSION} already installed."
fi

# 2. Twilight Forest (same jar and version the CI boot check uses)
TF_JAR="mods/twilightforest-${TF_VERSION}-universal.jar"
if [ ! -f "$TF_JAR" ]; then
  log "Downloading Twilight Forest ${TF_VERSION}..."
  rm -f mods/twilightforest-*.jar
  curl -fL -o "$TF_JAR" \
    "https://maven.tamaized.com/releases/team-twilight/twilightforest/${TF_VERSION}/twilightforest-${TF_VERSION}-universal.jar"
else
  log "Twilight Forest ${TF_VERSION} already present."
fi

# 2b. Regions Unexplored + Lithostitched (same versions as gradle.properties / CI)
MODRINTH="https://api.modrinth.com/maven/maven/modrinth"
get_modrinth() { # slug version
  local jar="mods/$1-$2.jar"
  if [ ! -f "$jar" ]; then
    log "Downloading $1 $2..."
    rm -f "mods/$1-"*.jar
    curl -fL -o "$jar" "$MODRINTH/$1/$2/$1-$2.jar"
  else
    log "$1 $2 already present."
  fi
}
get_modrinth regions-unexplored "$RU_VERSION"
get_modrinth lithostitched "$LITHO_VERSION"
get_modrinth tectonic "$TECTONIC_VERSION"
# Better Combat and its two libraries (every client needs them too)
get_modrinth better-combat "$BETTER_COMBAT_VERSION"
get_modrinth playeranimator "$PLAYERANIMATOR_VERSION"
get_modrinth cloth-config "$CLOTH_CONFIG_VERSION"
# Curios: the ring slot for Jeweler class rings (every client needs it too)
get_modrinth curios "$CURIOS_VERSION"
# Fantasy Armor + Fantasy Weapons: our gear wears their models (every client needs them too)
get_modrinth fantasy_armor "$FANTASY_ARMOR_VERSION"
get_modrinth fantasy_weapons "$FANTASY_WEAPONS_VERSION"

# 2c. GeckoLib (animated enemy models; every client needs it too)
GECKO_JAR="mods/geckolib-neoforge-1.21.1-${GECKOLIB_VERSION}.jar"
if [ ! -f "$GECKO_JAR" ]; then
  log "Downloading GeckoLib ${GECKOLIB_VERSION}..."
  rm -f mods/geckolib-*.jar
  curl -fL -o "$GECKO_JAR" \
    "https://dl.cloudsmith.io/public/geckolib3/geckolib/maven/software/bernie/geckolib/geckolib-neoforge-1.21.1/${GECKOLIB_VERSION}/geckolib-neoforge-1.21.1-${GECKOLIB_VERSION}.jar"
else
  log "GeckoLib ${GECKOLIB_VERSION} already present."
fi

# 3. Kingdom Core jar: latest green build of main, via the GitHub CLI if it is signed in
if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then
  RUN_ID="$(gh run list -R "$REPO" -b main -w Build -s success -L 1 --json databaseId -q '.[0].databaseId')"
  if [ -n "$RUN_ID" ]; then
    log "Downloading kingdom_core jar from build run ${RUN_ID}..."
    TMP="$(mktemp -d)"
    gh run download "$RUN_ID" -R "$REPO" -n kingdom_core-jar -D "$TMP"
    rm -f mods/kingdom_core-*.jar
    find "$TMP" -name 'kingdom_core-*.jar' ! -name '*-sources.jar' -exec cp {} mods/ \;
    rm -rf "$TMP"
    # Friends' auto-updating pack follows the server: publish it for this exact commit.
    SHA="$(gh run view "$RUN_ID" -R "$REPO" --json headSha -q .headSha 2>/dev/null)"
    if [ -n "$SHA" ] && gh workflow run publish-pack.yml -R "$REPO" -f sha="$SHA" >/dev/null 2>&1; then
      log "Friends' client pack is being published for ${SHA:0:7} (they get it next time they press Play)."
    else
      log "NOTE: couldn't start 'Publish client pack'. Run it from the Actions tab with sha=${SHA:-<this commit>}."
    fi
  fi
fi
if ! ls mods/kingdom_core-*.jar >/dev/null 2>&1; then
  log "NOTE: no kingdom_core jar in $SERVER_DIR/mods yet. Copy it in (see SETUP.md step 3)."
fi

# 4. Start script, EULA, starter settings
cp "$HERE/start.sh" "$SERVER_DIR/start.sh"
chmod +x "$SERVER_DIR/start.sh"
[ -f eula.txt ] || { log "Accepting the Minecraft EULA (https://aka.ms/MinecraftEULA)."; echo "eula=true" > eula.txt; }
if [ ! -f server.properties ]; then
  cat > server.properties <<'PROPS'
motd=Kingdom Core
max-players=8
view-distance=8
simulation-distance=6
difficulty=normal
white-list=true
enforce-whitelist=true
PROPS
fi

# 5. Texture pack: the server offers Excalibur (Modrinth "excal") to everyone who joins.
#    Looks up the newest file for 1.21.1 and writes its link + checksum into server.properties.
set_prop() { # key value
  if grep -q "^$1=" server.properties; then
    sed -i "s|^$1=.*|$1=$2|" server.properties
  else
    echo "$1=$2" >> server.properties
  fi
}
PACK="$(curl -fsS 'https://api.modrinth.com/v2/project/excal/version?game_versions=%5B%221.21.1%22%5D' | python3 -c '
import json, sys
v = json.load(sys.stdin)
f = next(x for x in v[0]["files"] if x.get("primary")) if any(x.get("primary") for x in v[0]["files"]) else v[0]["files"][0]
print(v[0]["version_number"], f["url"], f["hashes"]["sha1"])
' 2>/dev/null || true)"
if [ -n "$PACK" ]; then
  read -r PACK_VER PACK_URL PACK_SHA1 <<<"$PACK"
  log "Texture pack: Excalibur $PACK_VER"
  set_prop resource-pack "$PACK_URL"
  set_prop resource-pack-sha1 "$PACK_SHA1"
  set_prop require-resource-pack false
  set_prop resource-pack-prompt '{"text":"Kingdom Core look: Excalibur texture pack (recommended)","color":"gold"}'
else
  log "NOTE: couldn't look up the Excalibur texture pack; server.properties left as is."
fi

# 5b. World-gen settings: Tectonic with 2x bigger biome regions (see tools/worldgen/, biome map job).
#     Only chunks generated after this see it, so it's meant for a fresh world.
mkdir -p config
if ! cmp -s "$HERE/config/tectonic.json" config/tectonic.json; then
  [ -f config/tectonic.json ] && cp config/tectonic.json config/tectonic.json.bak
  cp "$HERE/config/tectonic.json" config/tectonic.json
  log "World-gen: installed config/tectonic.json (bigger biomes; applies to newly generated land)."
fi

# 6. Automatic world backups: backup.sh every 6 hours via cron (no sudo needed).
cp "$HERE/backup.sh" "$SERVER_DIR/backup.sh"
chmod +x "$SERVER_DIR/backup.sh"
mkdir -p "$HOME/kingdom-core-server-backups"
if command -v crontab >/dev/null 2>&1; then
  CRON_LINE="17 */6 * * * SERVER_DIR=$SERVER_DIR bash $SERVER_DIR/backup.sh >> $HOME/kingdom-core-server-backups/backup.log 2>&1 # kingdom-core-backup"
  { crontab -l 2>/dev/null | grep -v '# kingdom-core-backup' || true; echo "$CRON_LINE"; } | crontab -
  log "Backups: every 6 hours into ~/kingdom-core-server-backups (cron)."
else
  log "NOTE: crontab not found, so automatic backups are not scheduled. Run: sudo apt install -y cron"
fi
# 6b. Auto-deploy: every 2 minutes, put the newest tested version on the server (see autodeploy.sh).
#     Pause: touch $SERVER_DIR/autodeploy.off
cp "$HERE/autodeploy.sh" "$SERVER_DIR/autodeploy.sh"
chmod +x "$SERVER_DIR/autodeploy.sh"
if [ -n "${CI:-}" ]; then
  log "Auto-deploy: not scheduled in CI."
elif command -v crontab >/dev/null 2>&1; then
  CRON_LINE="*/2 * * * * SERVER_DIR=$SERVER_DIR REPO_DIR=$(cd "$HERE/../.." && pwd) bash $SERVER_DIR/autodeploy.sh >/dev/null 2>&1 # kingdom-core-autodeploy"
  { crontab -l 2>/dev/null | grep -v '# kingdom-core-autodeploy' || true; echo "$CRON_LINE"; } | crontab -
  log "Auto-deploy: checks for updates every 2 minutes (log: $SERVER_DIR/logs/autodeploy.log)."
fi
# 6c. Progress bar for the next update in Discord #updates (update-progress.py), every minute.
#     Off: touch $SERVER_DIR/update-progress.off
if [ -z "${CI:-}" ] && command -v crontab >/dev/null 2>&1; then
  CRON_LINE="* * * * * SERVER_DIR=$SERVER_DIR python3 $HERE/update-progress.py >> $SERVER_DIR/logs/update-progress.log 2>&1 # kingdom-core-update-progress"
  { crontab -l 2>/dev/null | grep -v '# kingdom-core-update-progress' || true; echo "$CRON_LINE"; } | crontab -
  log "Update progress bar: posts to Discord #updates while an update is on its way (cron, every minute)."
fi
command -v zstd >/dev/null 2>&1 || log "TIP: sudo apt install -y zstd makes backups faster and smaller."

# 7. Discord link: the mod writes config/kingdom_core-discord.json on first start.
#    Fill in webhookUrl there (see SETUP.md, "Discord link") and restart.

# 8. Xela, the Discord helper that answers players' questions (tools/xela, its own service).
bash "$HERE/xela-setup.sh" "$SERVER_DIR" || log "WARNING: Xela helper setup had a problem (see above)."

log "Done. Mods installed:"
ls -1 mods/
log "Start the server with:  tmux new -s kingdom $SERVER_DIR/start.sh"
