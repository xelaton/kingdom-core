#!/usr/bin/env python3
"""A live progress bar for the next server update, in the Discord #updates channel.

cron runs it every minute on xelabrain (setup.sh installs the line). When the batch merge starts
testing a new group of pull requests, it posts one message to #updates and keeps editing that same
message as the update moves along:

    tests (the batch's full Build)  ->  merge  ->  build on main  ->  server restart  ->  live

with a bar, the percentage, what is happening now, and about when it will be live. When the update
is live (or held back because a check failed) the message is edited one last time and left there.
The "what changed" notes are posted separately by post-update-notes.py right after the restart.

Where the progress comes from, all without a GitHub token (the repo is public):
  - git: the batch, main and pack branches (a small blob-less mirror in SERVER_DIR/update-progress/)
  - GitHub's public API: the batch's Build run and its jobs (two calls about every 3 minutes,
    under the 60 an hour GitHub allows without a token)
  - this server: autodeploy's deployed-commit.txt / failed-commit.txt

It posts as the Kingdom Core bot (botToken in config/kingdom_core-discord.json). Off:
touch SERVER_DIR/update-progress.off.   --dry-run prints what it would post.
Settings in the environment: UPDATES_CHANNEL_ID, SERVER_DIR, GITHUB_REPO.
"""
import calendar
import fcntl
import re
import importlib.util
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_CHANNEL = "1583437410862235758"  # #updates
API = "https://api.github.com"
DISCORD = "https://discord.com/api/v10"
UA = "DiscordBot (https://github.com/xelaton/kingdom-core, 1.0)"

TEST_SHARE = 70          # % of the bar for the batch's tests; merge, build and restart share the rest
DEFAULT_TEST_MIN = 32    # minutes a batch's tests take when there is no history yet
AFTER_TEST_MIN = 6       # merge + build on main + publish + restart
RETRY_MIN = 22           # a retry of the failed play test group
API_EVERY = 170         # seconds between GitHub API checks (2 calls each: ~40 an hour, GitHub allows 60 without a token)
GIVE_UP_MIN = 20         # tests done but nothing merged for this long: the batch didn't go in
BAR = 20
BATCH_MERGE = re.compile(r"^Merge pull request #(\d+)$")  # how the batch branch merges each pull request


def load_notes_filter():
    """player_notes() from post-update-notes.py, so the bar lists the same lines the notes will."""
    path = os.path.join(HERE, "post-update-notes.py")
    try:
        spec = importlib.util.spec_from_file_location("post_update_notes", path)
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        return mod.player_notes
    except Exception:  # noqa: BLE001 - the bar still works without the filter
        return lambda titles: list(titles)


# ---------------------------------------------------------------- talking to the world


class Env:
    """Everything outside this script. The test replaces it with a fake."""

    def __init__(self, server_dir, repo, dry_run=False):
        self.server_dir = server_dir
        self.repo = repo
        self.dry_run = dry_run
        self.git_dir = os.path.join(server_dir, "update-progress", "mirror.git")
        self.channel = os.environ.get("UPDATES_CHANNEL_ID", "").strip() or DEFAULT_CHANNEL
        self._token = None

    def now(self):
        return time.time()

    # git ------------------------------------------------------------
    def git(self, *args):
        return subprocess.run(["git", "--git-dir", self.git_dir, *args],
                              capture_output=True, text=True, timeout=120)

    def refresh(self):
        """Fetch main, batch and pack. Returns {branch: sha} (missing branches left out)."""
        url = f"https://github.com/{self.repo}.git"
        if not os.path.isdir(self.git_dir):
            os.makedirs(os.path.dirname(self.git_dir), exist_ok=True)
            subprocess.run(["git", "init", "-q", "--bare", self.git_dir], check=True, timeout=60)
            self.git("remote", "add", "origin", url)
            self.git("config", "remote.origin.promisor", "true")
            self.git("config", "remote.origin.partialclonefilter", "blob:none")
        r = self.git("fetch", "-q", "--filter=blob:none", "--no-tags", "--force", "origin",
                     "+refs/heads/main:refs/heads/main", "+refs/heads/batch:refs/heads/batch",
                     "+refs/heads/pack:refs/heads/pack")
        if r.returncode != 0:
            return None
        refs = {}
        for b in ("main", "batch", "pack"):
            r = self.git("rev-parse", "-q", "--verify", f"refs/heads/{b}")
            if r.returncode == 0:
                refs[b] = r.stdout.strip()
        return refs

    def batch_prs(self, batch_sha, main_sha):
        """Pull request numbers merged into the batch branch, in order."""
        r = self.git("log", "--reverse", "--first-parent", "--format=%s", f"{main_sha}..{batch_sha}")
        nums = []
        for line in r.stdout.splitlines():
            m = BATCH_MERGE.match(line.strip())
            if m:
                nums.append(int(m.group(1)))
        return nums

    def batch_base(self, batch_sha):
        """The main commit the batch was built on (first parent of its first merge)."""
        r = self.git("rev-list", "--first-parent", "--max-count=200", batch_sha)
        shas = r.stdout.split()
        for sha in shas:
            s = self.git("log", "-1", "--format=%s", sha).stdout.strip()
            if not BATCH_MERGE.match(s):  # main's own merges end in "(batch)"
                return sha
        return shas[-1] if shas else batch_sha

    def merged_on_main(self, numbers, since_sha):
        """{pr number: merge commit on main} for these pull requests, merged after since_sha."""
        r = self.git("log", "--first-parent", "--format=%H %s", f"{since_sha}..refs/heads/main")
        found = {}
        for line in r.stdout.splitlines():
            sha, _, subject = line.partition(" ")
            for n in numbers:
                if subject.startswith(f"Merge pull request #{n} "):
                    found[n] = sha
        return found

    def is_ancestor(self, a, b):
        if not a or not b:
            return False
        return self.git("merge-base", "--is-ancestor", a, b).returncode == 0

    def published_commit(self):
        r = self.git("show", "refs/heads/pack:server-commit.txt")
        return r.stdout.strip() if r.returncode == 0 else ""

    # this server ------------------------------------------------------
    def read_local(self, name):
        try:
            with open(os.path.join(self.server_dir, "autodeploy", name), encoding="utf-8") as f:
                return f.read().strip()
        except OSError:
            return ""

    # GitHub API --------------------------------------------------------
    def api(self, path):
        req = urllib.request.Request(API + path, headers={"Accept": "application/vnd.github+json", "User-Agent": UA})
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                return json.load(r)
        except (urllib.error.URLError, OSError, ValueError):
            return None

    def find_run(self, sha):
        data = self.api(f"/repos/{self.repo}/actions/workflows/build.yml/runs?branch=batch&head_sha={sha}&per_page=1")
        runs = (data or {}).get("workflow_runs") or []
        return runs[0] if runs else None

    def get_run(self, run_id):
        return self.api(f"/repos/{self.repo}/actions/runs/{run_id}")

    def run_jobs(self, run_id):
        data = self.api(f"/repos/{self.repo}/actions/runs/{run_id}/jobs?filter=latest&per_page=100")
        return (data or {}).get("jobs") or []

    def typical_test_minutes(self):
        data = self.api(f"/repos/{self.repo}/actions/workflows/build.yml/runs?branch=batch&status=success&per_page=6")
        mins = []
        for run in (data or {}).get("workflow_runs") or []:
            if run.get("run_attempt", 1) != 1:
                continue  # a retried run's times cover the retry only
            start, end = iso(run.get("run_started_at")), iso(run.get("updated_at"))
            if start and end and end > start:
                mins.append((end - start) / 60)
        mins.sort()
        return mins[len(mins) // 2] if mins else DEFAULT_TEST_MIN

    def batch_merge_running(self):
        """True when a batch merge run is still deciding (retries, checks on main, merging)."""
        data = self.api(f"/repos/{self.repo}/actions/workflows/batch-merge.yml/runs?status=in_progress&per_page=1")
        if data is None:
            return True  # can't tell: assume still deciding
        return bool(data.get("workflow_runs"))

    def pr_title(self, n):
        data = self.api(f"/repos/{self.repo}/pulls/{n}")
        return (data or {}).get("title") or f"Change #{n}"

    # Discord -------------------------------------------------------------
    def token(self):
        if self._token is None:
            try:
                with open(os.path.join(self.server_dir, "config", "kingdom_core-discord.json"), encoding="utf-8") as f:
                    self._token = json.load(f).get("botToken", "").strip()
            except (OSError, ValueError):
                self._token = ""
        return self._token

    def discord(self, method, path, content):
        if self.dry_run:
            print(f"--- {method} {path}\n{content}\n")
            return {"id": "dry-run"}
        if not self.token():
            return None
        body = json.dumps({"content": content, "allowed_mentions": {"parse": []}}).encode()
        req = urllib.request.Request(DISCORD + path, data=body, method=method, headers={
            "Authorization": f"Bot {self.token()}", "Content-Type": "application/json", "User-Agent": UA})
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                return json.load(r)
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return {"gone": True}  # someone deleted the message
            log(f"Discord refused the progress message (HTTP {e.code}).")
        except (urllib.error.URLError, OSError, ValueError) as e:
            log(f"Couldn't reach Discord: {e}")
        return None

    def post(self, content):
        r = self.discord("POST", f"/channels/{self.channel}/messages", content)
        return (r or {}).get("id")

    def edit(self, message_id, content):
        r = self.discord("PATCH", f"/channels/{self.channel}/messages/{message_id}", content)
        if r and r.get("gone"):
            return "gone"
        return bool(r)


def iso(text):
    if not text:
        return None
    try:
        return calendar.timegm(time.strptime(text, "%Y-%m-%dT%H:%M:%SZ"))
    except ValueError:
        return None


def log(msg):
    print(f"[update-progress] {time.strftime('%F %T')} {msg}")


# ---------------------------------------------------------------- the message


STEPS = ["Tests", "Merge", "Build", "Server restart"]


def bar(pct):
    full = round(BAR * pct / 100)
    return "`" + "█" * full + "░" * (BAR - full) + "`"


def steps_line(current):
    """current: index of the step under way (len(STEPS) = all done)."""
    out = []
    for i, name in enumerate(STEPS):
        mark = ":white_check_mark:" if i < current else (":arrows_counterclockwise:" if i == current else ":black_large_square:")
        out.append(f"{mark} {name}")
    return " · ".join(out)


def coming_line(notes, total):
    if not notes:
        return "**In it:** behind-the-scenes fixes"
    shown = notes[:6]
    more = len(notes) - len(shown)
    text = "**In it:**\n" + "\n".join(f"- {n}" for n in shown)
    if more > 0:
        text += f"\n- …and {more} more"
    return text


def render(t, stage):
    """The message text for tracker t at this stage (a dict from progress())."""
    if stage["kind"] == "live":
        return (f":white_check_mark: **Update is live** (100%)\n{bar(100)}\n{steps_line(len(STEPS))}\n"
                f"{coming_line(t['notes'], len(t['prs']))}\n"
                "Close Minecraft and start it again from the **Kingdom Core desktop shortcut** to get it.")
    if stage["kind"] == "held":
        return (f":pause_button: **Update held back**\n{stage['now']}\n"
                f"{coming_line(t['notes'], len(t['prs']))}\n"
                "The server keeps running the current version.")
    pct = stage["pct"]
    eta = stage.get("eta")
    when = f"\n**Live** about <t:{int(eta)}:R> (<t:{int(eta)}:t>)" if eta else ""
    return (f":hammer_and_wrench: **Next update: {pct}%**\n{bar(pct)}\n**Now:** {stage['now']}\n"
            f"{steps_line(stage['step'])}\n{coming_line(t['notes'], len(t['prs']))}{when}")


# ---------------------------------------------------------------- progress


def progress(env, t, refs):
    """Where tracker t is now. Updates t (run id, times) in place."""
    now = env.now()
    deployed = env.read_local("deployed-commit.txt")
    failed = env.read_local("failed-commit.txt")
    merged = env.merged_on_main(t["prs"], t["base"])
    test_min = t.get("test_min") or DEFAULT_TEST_MIN

    if merged:
        last = next(iter(merged.values()))  # git log lists the newest merge first
        t.setdefault("merged_at", now)
        if env.is_ancestor(last, deployed):
            return {"kind": "live", "pct": 100}
        published = env.published_commit()
        if failed and env.is_ancestor(last, failed):
            return {"kind": "held", "now": "The new version didn't start on the server, so it went back to the last one. It needs a look."}
        if env.is_ancestor(last, published):
            t.setdefault("published_at", now)
            waited = (now - t["published_at"]) / 60
            if waited > 15:
                return {"kind": "active", "pct": 95, "step": 3, "eta": None,
                        "now": "waiting for the server to pick up the update (it may be paused or off)"}
            return {"kind": "active", "pct": 94, "step": 3, "eta": t["published_at"] + 4 * 60,
                    "now": "restarting the server (players online get a 1-minute warning)"}
        spent = (now - t["merged_at"]) / 60
        pct = TEST_SHARE + 4 + min(16, round(16 * spent / 3))
        return {"kind": "active", "pct": pct, "step": 2, "eta": t["merged_at"] + AFTER_TEST_MIN * 60,
                "now": "building the final version"}

    # not merged yet: the batch's tests
    if refs.get("batch") != t["batch"]:
        return {"kind": "held", "now": "A newer group of changes is being tested instead; these are in it or come later."}
    run = t.get("run")
    if now - t.get("api_at", 0) >= API_EVERY or run is None:
        t["api_at"] = now
        fresh = env.get_run(run["id"]) if run else env.find_run(t["batch"])
        if fresh:
            run = t["run"] = {k: fresh.get(k) for k in ("id", "status", "conclusion", "run_attempt", "updated_at")}
            t.setdefault("test_start", iso(fresh.get("run_started_at")) or now)
            if run["status"] != "completed":
                jobs = env.run_jobs(run["id"])
                if jobs:
                    t["jobs"] = [sum(j.get("status") == "completed" for j in jobs), len(jobs)]
    if not run:
        if now - t["seen"] > 30 * 60:
            return {"kind": "held", "now": "The tests for these changes never started."}
        return {"kind": "active", "pct": 2, "step": 0, "eta": now + (test_min + AFTER_TEST_MIN) * 60,
                "now": "starting the tests"}
    start = t.get("test_start") or now
    if run["status"] == "completed":
        done_at = iso(run.get("updated_at")) or now
        deciding = True
        if (now - done_at) / 60 > GIVE_UP_MIN and now - t.get("decide_at", 0) >= API_EVERY:
            t["decide_at"] = now
            deciding = env.batch_merge_running()
        if run["conclusion"] == "success":
            if not deciding:
                return {"kind": "held", "now": "Main changed during the tests, so these changes get tested again in the next group."}
            return {"kind": "active", "pct": TEST_SHARE + 2, "step": 1, "eta": now + (AFTER_TEST_MIN - 1) * 60,
                    "now": "tests passed, merging"}
        if not deciding:
            return {"kind": "held", "now": "A check failed, so these changes wait for a fix. The ones that passed go out in a later update."}
        return {"kind": "active", "pct": TEST_SHARE, "step": 0, "eta": None,
                "now": "a check failed; looking at whether it was a fluke (one retry)"}
    # tests running
    elapsed = (now - start) / 60
    if (run.get("run_attempt") or 1) > 1:
        test_min = RETRY_MIN  # only the failed group runs again
    frac = min(0.97, elapsed / test_min)
    done, total = t.get("jobs") or [0, 0]
    if total:
        frac = max(frac, min(0.97, 0.9 * done / total))
    pct = 3 + round((TEST_SHARE - 3) * frac)
    eta = start + (max(test_min, elapsed + 2) + AFTER_TEST_MIN) * 60
    retry = " (re-running one that failed)" if (run.get("run_attempt") or 1) > 1 else ""
    checks = f", {done} of {total} checks done" if total else ""
    return {"kind": "active", "pct": pct, "step": 0, "eta": eta, "now": f"testing everything together{checks}{retry}"}


# ---------------------------------------------------------------- one tick


def tick(env, state):
    refs = env.refresh()
    if not refs or "main" not in refs:
        log("Couldn't reach GitHub; trying again next minute.")
        return state
    now = env.now()
    trackers = state.setdefault("trackers", [])
    batch = refs.get("batch")

    if "seen_batch" not in state:
        state["seen_batch"] = batch  # first run: the batch branch left over from before isn't news
    elif batch and batch != state["seen_batch"]:
        state["seen_batch"] = batch
        base = env.batch_base(batch)
        prs = env.batch_prs(batch, base)
        if prs:
            player_notes = load_notes_filter()
            t = {"batch": batch, "base": base, "prs": prs, "seen": now,
                 "notes": player_notes([env.pr_title(n) for n in prs]),
                 "test_min": env.typical_test_minutes()}
            trackers.append(t)
            log(f"New update being tested: batch {batch[:7]} with #{' #'.join(map(str, prs))}.")

    keep = []
    for t in trackers:
        stage = progress(env, t, refs)
        text = render(t, stage)
        if text != t.get("text"):
            if not t.get("message_id"):
                t["message_id"] = env.post(text)
                ok = bool(t["message_id"])
            else:
                ok = env.edit(t["message_id"], text)
                if ok == "gone":
                    log(f"Progress message for {t['batch'][:7]} was deleted; not posting it again.")
                    continue
            if ok:
                t["text"] = text
        if stage["kind"] in ("live", "held") and t.get("text") == text:
            log(f"Update {t['batch'][:7]}: {stage['kind']}.")
            if stage["kind"] == "live" and t.get("message_id"):
                # post-update-notes.py skips what this bar already showed
                state["covered"] = (state.get("covered") or [])[-60:] + list(t["prs"])
            continue  # finished: the message stays as it is
        if now - t["seen"] > 6 * 3600:
            continue  # stuck for hours: stop editing
        keep.append(t)
    state["trackers"] = keep
    return state


def main(argv):
    server_dir = os.environ.get("SERVER_DIR", os.path.expanduser("~/kingdom-core-server"))
    repo = os.environ.get("GITHUB_REPO", "xelaton/kingdom-core")
    dry = "--dry-run" in argv
    if os.path.exists(os.path.join(server_dir, "update-progress.off")) and not dry:
        return 0
    work = os.path.join(server_dir, "update-progress")
    os.makedirs(work, exist_ok=True)
    lock = open(os.path.join(work, "lock"), "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        return 0  # the last minute's run is still going
    path = os.path.join(work, "state.json")
    try:
        with open(path, encoding="utf-8") as f:
            state = json.load(f)
    except (OSError, ValueError):
        state = {}
    env = Env(server_dir, repo, dry_run=dry)
    state = tick(env, state)
    if not dry:
        with open(path + ".tmp", "w", encoding="utf-8") as f:
            json.dump(state, f, indent=1)
        os.replace(path + ".tmp", path)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
