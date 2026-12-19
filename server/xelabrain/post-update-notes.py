#!/usr/bin/env python3
"""Posts "what changed" notes to the Discord #updates channel after a server update.

autodeploy.sh runs it once the new version is up:
    post-update-notes.py OLD_COMMIT NEW_COMMIT

The notes are the titles of the pull requests merged between the two commits (the batch merge
writes them as "Merge pull request #N (batch)" with the title as the body). Titles about the
build machinery (CI, play tests, boot check) are left out, because players can't see those.
Nothing player-facing in the range: nothing is posted. Pull requests that a progress bar
(update-progress.py) already listed in #updates are left out, so an update isn't announced twice.

It posts as the Kingdom Core bot, with the botToken already saved in
~/kingdom-core-server/config/kingdom_core-discord.json (never stored in the repo). The bot's role
needs Send Messages in the channel.

    --dry-run        print the messages instead of posting them
    --out FILE       with --dry-run, write them to FILE
    --text FILE      post this text (a hand-written update) instead of pull request titles

Settings (environment, autodeploy.sh passes them on from autodeploy.conf):
    UPDATES_CHANNEL_ID   channel to post in (default: #updates)
    SERVER_DIR, REPO_DIR
"""
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

DEFAULT_CHANNEL = "1583437410862235758"  # #updates
LIMIT = 1900  # Discord allows 2000 characters a message
MERGE = re.compile(r"^Merge pull request #(\d+)")
# Titles that are only about how the game is built and tested.
INTERNAL = re.compile(
    r"^(ci\b|targeted play tests?\b|play ?tests?\b|get main green\b|faster updates\b|boot check\b"
    r"|batch[- ]merge\b|workflow\b|build\b|deploy\b|docs?\b|test\b|tests\b)",
    re.I,
)
# The subject before the colon is a test ("Caves play test: ..."), or the title is about these notes.
INTERNAL_ANY = re.compile(r"^[^:]*\b(play ?tests?|batch tests?|boot check|layout check|readability check)\b[^:]*:|discord #updates", re.I)
# ", lighting play test" at the end of a player-facing title.
INTERNAL_TAIL = re.compile(r",(?:\s+and)?\s+[\w -]*\b(play ?tests?|boot check)\s*$", re.I)
# "(fixes the caves play test at 968 9)": true, but noise for players.
INTERNAL_ASIDE = re.compile(r"\s*\((?=[^)]*\b(play ?tests?|boot check|ci|main)\b)[^)]*\)", re.I)
FOOTER = ("To get it: close Minecraft and start it again from the **Kingdom Core desktop shortcut**. "
          "Found a bug? Tell us in <#1583433159796719677>.")


def merged_titles(repo, old, new, skip=()):
    """Pull request titles merged in old..new, oldest first, leaving out the numbers in skip."""
    out = subprocess.run(
        ["git", "-C", repo, "log", "--reverse", "--first-parent", "--format=%s%x1f%b%x1e", f"{old}..{new}"],
        capture_output=True, text=True, check=True).stdout
    titles = []
    for entry in out.split("\x1e"):
        subject, _, body = entry.strip().partition("\x1f")
        m = MERGE.match(subject)
        if not m or int(m.group(1)) in skip:
            continue
        lines = [line.strip() for line in body.splitlines() if line.strip()]
        if lines:
            titles.append(lines[0])
    return titles


def bar_covered(server_dir):
    """Pull request numbers that a progress bar (update-progress.py) already showed in #updates."""
    try:
        with open(os.path.join(server_dir, "update-progress", "state.json"), encoding="utf-8") as f:
            state = json.load(f)
    except (OSError, ValueError):
        return set()
    nums = set(state.get("covered") or [])
    for t in state.get("trackers") or []:
        if t.get("message_id"):
            nums.update(t.get("prs") or [])
    return nums


def player_notes(titles):
    notes = []
    for title in titles:
        if INTERNAL.match(title) or INTERNAL_ANY.search(title):
            continue
        note = INTERNAL_TAIL.sub("", INTERNAL_ASIDE.sub("", title)).strip()
        # no pings and no surprise formatting from a title
        note = note.replace("@", "@\u200b")
        if note and note not in notes:
            notes.append(note)
    return notes


def build_messages(notes, when=None):
    """One or more Discord messages (each under the length limit) for these notes."""
    when = when or time.strftime("%b %-d")
    head = f":sparkles: **Kingdom Core updated** ({when})"
    messages, current = [], head
    for note in notes:
        line = f"\n- {note}"
        if len(current) + len(line) > LIMIT:
            messages.append(current)
            current = "**More from this update**"
        current += line
    tail = "\n\n" + FOOTER
    if len(current) + len(tail) > LIMIT:
        messages.append(current)
        current = FOOTER
    else:
        current += tail
    messages.append(current)
    return messages


def split_text(text):
    """A hand-written update, cut at line ends into messages under the limit."""
    messages, current = [], ""
    for line in text.strip().splitlines():
        if current and len(current) + 1 + len(line) > LIMIT:
            messages.append(current)
            current = line
        else:
            current = f"{current}\n{line}" if current else line
    if current.strip():
        messages.append(current)
    return messages


def bot_token(server_dir):
    path = os.path.join(server_dir, "config", "kingdom_core-discord.json")
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f).get("botToken", "").strip()
    except (OSError, ValueError):
        return ""


def post(token, channel, content):
    body = json.dumps({"content": content, "allowed_mentions": {"parse": []}}).encode()
    request = urllib.request.Request(
        f"https://discord.com/api/v10/channels/{channel}/messages", data=body, method="POST",
        headers={"Authorization": f"Bot {token}", "Content-Type": "application/json",
                 "User-Agent": "DiscordBot (https://github.com/xelaton/kingdom-core, 1.0)"})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                return response.status
        except urllib.error.HTTPError as e:
            if e.code == 429 and attempt < 3:  # slow down, then try again
                try:
                    wait = float(json.load(e).get("retry_after", 2))
                except ValueError:
                    wait = 2
                time.sleep(min(wait, 30) + 0.5)
                continue
            if e.code == 403:
                raise SystemExit(f"Discord refused the post (403): the Kingdom Core bot's role needs "
                                 f"Send Messages in channel {channel}.")
            raise SystemExit(f"Discord refused the post (HTTP {e.code}).")
        except OSError as e:
            if attempt < 3:
                time.sleep(5)
                continue
            raise SystemExit(f"Couldn't reach Discord: {e}")


def main(argv):
    args = list(argv)
    dry = "--dry-run" in args
    if dry:
        args.remove("--dry-run")
    out = text_file = None
    if "--out" in args:
        i = args.index("--out"); out = args[i + 1]; del args[i:i + 2]
    if "--text" in args:
        i = args.index("--text"); text_file = args[i + 1]; del args[i:i + 2]

    server_dir = os.environ.get("SERVER_DIR", os.path.expanduser("~/kingdom-core-server"))
    repo_dir = os.environ.get("REPO_DIR", os.path.expanduser("~/kingdom-core"))
    channel = os.environ.get("UPDATES_CHANNEL_ID", "").strip() or DEFAULT_CHANNEL

    if text_file:
        with open(text_file, encoding="utf-8") as f:
            messages = split_text(f.read())
    else:
        if len(args) != 2:
            print(__doc__)
            return 2
        covered = bar_covered(server_dir)
        notes = player_notes(merged_titles(repo_dir, args[0], args[1], covered))
        if not notes and covered and merged_titles(repo_dir, args[0], args[1]):
            print("The progress bar in #updates already lists this update; no separate post.")
            return 0
        if not notes:
            print("Nothing players would notice in this update; no post.")
            return 0
        messages = build_messages(notes)

    if dry:
        text = "\n-----\n".join(messages) + "\n"
        if out:
            with open(out, "w", encoding="utf-8") as f:
                f.write(text)
        else:
            sys.stdout.write(text)
        return 0

    token = bot_token(server_dir)
    if not token:
        print("No botToken in config/kingdom_core-discord.json; update notes not posted.")
        return 0
    for message in messages:
        post(token, channel, message)
        time.sleep(1)
    print(f"Posted {len(messages)} update message(s) to channel {channel}.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
