# Hosting Kingdom Core on xelabrain

One-time setup for the home server (Ubuntu 26.04, Ryzen 5 7640HS, 22 GB RAM, on Wi-Fi).
Every command runs on xelabrain over SSH: `ssh funny@192.168.4.129`.

**How it works:** `start.sh` turns Xela off (unloads the LM Studio model, about 7.5 GB),
runs the server with a 6 GB heap, and turns Xela back on when the server stops,
even after a crash or Ctrl+C. GitHub runners, Tailscale and the rest stay on.

## 1. Install Java 21 and tmux

```bash
sudo apt update
sudo apt install -y openjdk-21-jre-headless tmux
/usr/lib/jvm/java-21-openjdk-amd64/bin/java -version   # should say 21
```

If Ubuntu 26.04 has no `openjdk-21` package, install Temurin 21 from https://adoptium.net
and put `JAVA=/path/to/java` in `~/kingdom-core-server/start.conf`.

## 2. Install the server

```bash
git clone https://github.com/xelaton/kingdom-core.git ~/kingdom-core
bash ~/kingdom-core/server/xelabrain/setup.sh
```

This creates `~/kingdom-core-server` with the NeoForge 21.1.268 server, Twilight Forest
4.8.3344, Regions Unexplored 0.6 with its library Lithostitched 1.8.1, Tectonic 3.0.12 (server only), `start.sh`, an accepted EULA and starter `server.properties`
(whitelist on, view distance 8 to save CPU).

## 3. Add the Kingdom Core jar

If the GitHub CLI on xelabrain is signed in (`gh auth status`), step 2 already did this.
Otherwise, on your Windows PC:

1. Open the latest green **Build** run on `main` under the repo's **Actions** tab.
2. Download the `kingdom_core-jar` artifact and unzip it.
3. Copy the jar across (PowerShell, in the unzipped folder):

```powershell
scp kingdom_core-*.jar funny@192.168.4.129:~/kingdom-core-server/mods/
```

`~/kingdom-core-server/mods/` should then hold exactly twelve jars: `kingdom_core-…`, `twilightforest-…`,
`regions-unexplored-…`, `lithostitched-…`, `tectonic-…`, `geckolib-neoforge-…`, `better-combat-…`,
`playeranimator-…`, `cloth-config-…`, `curios-…`, `fantasy_armor-…` and `fantasy_weapons-…`.

## 4. Start, stop, check

```bash
tmux new -s kingdom ~/kingdom-core-server/start.sh   # start (detach: Ctrl+B then D)
tmux attach -t kingdom                               # back to the console
tmux send-keys -t kingdom stop Enter                 # clean stop from outside
lms ps                                               # check Xela came back after a stop
```

Always stop with `stop` so the world saves. First start takes a few minutes while the world generates.

In the console, add friends and yourself as admin:

```
whitelist add <name>
op <your name>
```

## 5. Let friends connect

- **On your home Wi-Fi:** connect to `192.168.4.129`.
- **From outside (recommended): Tailscale.** It already runs on xelabrain. Share the machine
  from the Tailscale admin console (Machines, xelabrain, Share) with each friend. They install
  Tailscale, accept the invite, and connect to xelabrain's `100.x.y.z` address
  (`tailscale ip -4` on xelabrain shows it). No router port forwarding needed.
- **Firewall:** if `sudo ufw status` says active, allow the game port on Tailscale and LAN only:

```bash
sudo ufw allow in on tailscale0 to any port 25565 proto tcp
sudo ufw allow from 192.168.4.0/24 to any port 25565 proto tcp
```

Every player needs the NeoForge 21.1.268 client with kingdom_core, curios (accessory slots), twilightforest,
regions-unexplored, lithostitched (Regions Unexplored adds new blocks), geckolib (animated enemies) and
better-combat with playeranimator and cloth-config (animated swings and combos), and fantasy_armor with
fantasy_weapons (the 3D armor and big weapon models our class gear wears; approved 2026-12-18).
Tectonic is server only. The friends' pack also adds client-only AmbientSounds with its library CreativeCore
(birds, crickets, wind and water sounds; approved 2026-12-18); the server doesn't need them. It also adds client-only
LambDynamicLights (a held torch lights the ground around you; approved 2026-12-18, see `docs/lighting.md`).

## 6. Keep the laptop awake

Check it never sleeps, even with the lid closed:

```bash
sudo mkdir -p /etc/systemd/logind.conf.d
printf '[Login]\nHandleLidSwitch=ignore\nHandleLidSwitchExternalPower=ignore\nIdleAction=ignore\n' \
  | sudo tee /etc/systemd/logind.conf.d/kingdom-awake.conf
sudo systemctl mask sleep.target suspend.target hibernate.target hybrid-sleep.target
sudo systemctl restart systemd-logind
```

Keep it plugged in. Wi-Fi works; a cable is better if lag shows up.

## 7. Better looks (optional, per player)

- **Texture pack:** setup.sh sets `resource-pack=` in server.properties to Excalibur, so the game offers it when you join. Click **Yes**.
- **Shaders (client only, NeoForge 1.21.1):** put these in the client `mods` folder, from Modrinth:
  - [Sodium](https://modrinth.com/mod/sodium) (NeoForge build for 1.21.1)
  - [Iris](https://modrinth.com/mod/iris) (NeoForge build for 1.21.1)
  - Then put [Complementary Shaders - Reimagined](https://modrinth.com/shader/complementary-reimagined) (the .zip) in `shaderpacks`, and pick it under Options > Video Settings > Shader Packs.
- Players on weak PCs can skip shaders; the texture pack alone is light.

## 8. Backups

`setup.sh` installs a cron job that runs `~/kingdom-core-server/backup.sh` every 6 hours
(at :17 past 0, 6, 12 and 18). It works while people play: it pauses auto-save, flushes the world,
packs it up, then turns auto-save back on.

- Backups go to `~/kingdom-core-server-backups/` (`kingdom-<date>_<time>.tar.zst`, or `.tar.gz` without zstd).
- Kept: every backup from the last 2 days, then one per day for 14 days. Older ones are deleted.
- Skips if the disk has under 20 GB free. Log: `~/kingdom-core-server-backups/backup.log`.
- Back up now: `bash ~/kingdom-core-server/backup.sh`. List: `bash ~/kingdom-core-server/backup.sh --list`.
- Change timing in `~/kingdom-core-server/backup.conf` (`KEEP_ALL_DAYS=`, `KEEP_DAILY_DAYS=`, `MIN_FREE_GB=`).
- Faster, smaller backups: `sudo apt install -y zstd`.

### Restore a backup

```bash
tmux send-keys -t kingdom stop Enter            # stop the server, wait for it to exit
cd ~/kingdom-core-server
mv world world-broken-$(date +%F)               # keep the current world, just in case
tar -xf ~/kingdom-core-server-backups/kingdom-<date>_<time>.tar.zst world   # or .tar.gz
tmux new -s kingdom ~/kingdom-core-server/start.sh
```

## 9. Discord link

The Kingdom Core mod posts to a Discord channel: chat, joins and leaves, deaths, advancements,
and "server online / offline". It can also keep one status message up to date with who is playing,
and bring Discord messages into the game. No extra mod or bot program.

**Minecraft to Discord (webhook only):**

1. In Discord: channel settings (gear), **Integrations**, **Webhooks**, **New Webhook**, **Copy Webhook URL**.
2. Start the server once so it writes `~/kingdom-core-server/config/kingdom_core-discord.json`.
3. Put the URL in `"webhookUrl"`, then restart the server.

**Status message (optional):** make a webhook in a separate `#server-status` channel and put it in
`"statusWebhookUrl"`. One message there is edited every minute with who is online.

**Discord to Minecraft (optional):**

1. https://discord.com/developers/applications, **New Application**, **Bot**, **Reset Token**, copy it.
   On the same page turn on **Message Content Intent**.
2. **OAuth2**, **URL Generator**: tick `bot`, then `View Channels` and `Read Message History`.
   Open the link and add the bot to your server.
3. In Discord, **Settings**, **Advanced**, turn on **Developer Mode**. Right-click the chat channel, **Copy Channel ID**.
4. Put them in `"botToken"` and `"channelId"`, then restart.

Typing `!online` or `/online` in the channel lists who is playing. `/join` or `!join` (anyone can use it) posts how to install the modpack and join: the installer link, the desktop-shortcut rule and the server address (`serverAddress` in the config). The slash commands need the bot token; the bot adds them to the channel's Discord server on start. If the log says they couldn't be added, re-invite the bot with the `bot` and `applications.commands` scopes. `!join` works either way. Set `slashCommands` to false to turn them off. Nobody gets pinged by in-game chat (@everyone is blocked).
Keep this file private: anyone with the webhook URL or bot token can post as it.


**Update notes in #updates:** after every auto-deploy, `autodeploy.sh` runs `post-update-notes.py`, which posts what changed
(the titles of the pull requests in that update, without the build and test ones) to the `#updates` channel as the bot.
The bot's role needs **Send Messages** in that channel. Another channel: `UPDATES_CHANNEL_ID=<id>` in
`~/kingdom-core-server/autodeploy.conf`. Off: `UPDATE_NOTES=off` there. A hand-written update:
`python3 ~/kingdom-core/server/xelabrain/post-update-notes.py --text notes.txt` (add `--dry-run` to preview).
Players read pull request titles there, so write titles the way you would tell a player.

**Progress bar in #updates:** `update-progress.py` (cron, every minute) posts one message when a new batch of changes
starts its tests and edits it as the update moves: tests, merge, build, server restart, live, with a bar, a percentage
and about when it will be live. A batch that fails is marked "held back". When a bar showed an update, the separate notes post is skipped. Off: `touch ~/kingdom-core-server/update-progress.off`.
Log: `logs/update-progress.log`. It uses GitHub's public API without a token (about 40 calls an hour while an update is on its way).

**Xela answers players' questions (optional):** with the bot token set, `setup.sh` also installs Xela, the Discord
helper (`tools/xela/README.md`). Players use `/ask`, `!ask ...` or @mention the bot. She answers from the game's own
data with the local model in LM Studio. Logs: `journalctl --user -u xela-helper -f`. Off:
`touch ~/kingdom-core-server/xela.off && systemctl --user disable --now xela-helper`.

## 10. Friends' client pack (auto-updating)

Friends install once and then always match the server. Guide to send them:
[`tools/clientpack/SETUP-FRIENDS.md`](../../tools/clientpack/SETUP-FRIENDS.md).

- **Windows (normal Minecraft Launcher):** `Install Kingdom Core.bat` on the `pack` branch runs `install.ps1`
  (tools/clientpack/windows): Java 21 if needed, NeoForge, mods into `%APPDATA%\.kingdom-core`, a launcher profile
  and a desktop shortcut that syncs the pack before opening the launcher. CI runs it end to end on Windows.
- **Mac/Linux (Prism):** they import `https://github.com/xelaton/kingdom-core/raw/pack/KingdomCore-Prism.zip`
  into **Prism Launcher**. Every Play runs packwiz-installer, which syncs their mods with the
  `pack` branch before the game starts.
- The `pack` branch is written by the **Publish client pack** workflow for the commit the
  server runs. `setup.sh` starts it after it installs the jar (needs `gh` signed in on xelabrain).
  If it couldn't, run it by hand: Actions, **Publish client pack**, **Run workflow**, `sha` = deployed commit, or
  `gh workflow run publish-pack.yml -R xelaton/kingdom-core -f sha=<commit>`.
- Twilight Forest and GeckoLib download from their official sites; only our jar is on the branch.
- Mod versions are pinned in `tools/clientpack/pack.json`; the server address is in
  `tools/clientpack/server-address.txt`. Every Build checks all links and checksums.
- **Discord:** `bash ~/kingdom-core/server/xelabrain/post-modpack.sh` posts the join steps and the Windows installer (`Install Kingdom Core.bat`) to the
  Discord channel (webhook from the Discord link config). Pin it in Discord.
- Every Build still makes a `client-pack` artifact (a `.mrpack` and a plain zip for the normal
  launcher). Those don't update themselves; share them privately since they contain the Twilight Forest jar.

## Settings

Create `~/kingdom-core-server/start.conf` to change defaults, for example:

```bash
HEAP=8G          # more RAM for the server (Xela is off while it runs)
XELA_RELOAD=0    # leave Xela off after the server stops
```

## Updating the mod (automatic)

Updates deploy themselves. Once a change is merged to `main` and passes every check, GitHub
publishes the client pack (`publish-pack.yml`), and `autodeploy.sh` (cron, every 2 minutes, set up by
`setup.sh`) puts it on the server:

- moves `~/kingdom-core` to that commit and reruns `setup.sh` (new mod pins, configs, start.sh)
- swaps in the Kingdom Core jar from the pack (checksum checked)
- nobody online: restarts right away. Players online: 1 minute chat countdown, then restarts
- if the new version doesn't start, goes back to the old one and doesn't retry that commit
  (its server log is kept as `logs/failed-<commit>.log`)
- re-places the town at -3960 -1688 when town files changed (`PLACE_TOWN=changed|always|never`
  and `TOWN_X`/`TOWN_Z` in `~/kingdom-core-server/autodeploy.conf`), then runs `kingdom admin town npcs`
- Xela stays off during the quick restart (start.sh skips the reload when `.restarting` is set)

Friends' launchers pick up the same pack the next time they press Play.

```bash
bash ~/kingdom-core-server/autodeploy.sh --status   # deployed vs published, paused?
tail -f ~/kingdom-core-server/logs/autodeploy.log   # what it did
touch ~/kingdom-core-server/autodeploy.off          # pause on this server (rm to resume)
```

To hold an update back for everyone (for example before a fresh-world reset that needs console
commands), commit an empty `server/xelabrain/autodeploy-paused` to main: nothing new gets published
until it's removed. A given commit can still be published by hand:
`gh workflow run publish-pack.yml -R xelaton/kingdom-core -f sha=<commit>`.

By hand, the old way: `git -C ~/kingdom-core pull && bash ~/kingdom-core/server/xelabrain/setup.sh`
(or repeat step 3), then restart the server. Players must update to the same jar.
