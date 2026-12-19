"""Checks server/xelabrain/update-progress.py with a fake GitHub, git and Discord.
    python3 tools/deploy/test_update_progress.py
"""
import importlib.util
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
spec = importlib.util.spec_from_file_location("up", os.path.join(ROOT, "server/xelabrain/update-progress.py"))
up = importlib.util.module_from_spec(spec)
spec.loader.exec_module(up)

FAILS = []


def check(name, cond):
    print(("ok   - " if cond else "FAIL - ") + name)
    if not cond:
        FAILS.append(name)


class Fake:
    def __init__(self):
        self.t = 1_800_000_000.0
        self.refs = {"main": "M0", "batch": "B0"}
        self.batches = {"B0": ("M-1", [1]), "B1": ("M0", [5, 6])}
        self.merged = {}          # pr -> main sha
        self.order = ["M0"]      # main history, oldest first
        self.published = "M0"
        self.local = {"deployed-commit.txt": "M0"}
        self.run = None
        self.jobs = []
        self.deciding = True
        self.posts, self.edits = [], []
        self.gone = False
        self.api_calls = 0

    # Env interface
    def now(self): return self.t
    def refresh(self): return dict(self.refs)
    def batch_base(self, b): return self.batches[b][0]
    def batch_prs(self, b, base): return list(self.batches[b][1])
    def merged_on_main(self, nums, since):
        found = {n: self.merged[n] for n in nums if n in self.merged}
        return dict(sorted(found.items(), key=lambda kv: -self.order.index(kv[1])))
    def is_ancestor(self, a, b):
        return a in self.order and b in self.order and self.order.index(a) <= self.order.index(b)
    def published_commit(self): return self.published
    def read_local(self, name): return self.local.get(name, "")
    def find_run(self, sha): self.api_calls += 1; return self.run
    def get_run(self, rid): self.api_calls += 1; return self.run
    def run_jobs(self, rid): self.api_calls += 1; return self.jobs
    def typical_test_minutes(self): return 30
    def batch_merge_running(self): return self.deciding
    def pr_title(self, n): return {5: "Shiny new mounts", 6: "CI: faster boot check"}.get(n, f"#{n}")
    def post(self, text): self.posts.append(text); return f"msg{len(self.posts)}"
    def edit(self, mid, text):
        if self.gone: return "gone"
        self.edits.append((mid, text)); return True

    def minutes(self, m): self.t += m * 60


def iso(t):
    import time
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(t))


f = Fake()
state = up.tick(f, {})
check("first run: the old batch branch is not posted", not f.posts and not state["trackers"])

f.refs["batch"] = "B1"
state = up.tick(f, state)
check("new batch: one message posted", len(f.posts) == 1 and "Next update: 2%" in f.posts[0])
check("it lists the player-facing changes only", "Shiny new mounts" in f.posts[0] and "boot check" not in f.posts[0])

f.run = {"id": 9, "status": "in_progress", "conclusion": None, "run_attempt": 1,
         "run_started_at": iso(f.t), "updated_at": iso(f.t)}
f.jobs = [{"status": "completed"}] * 3 + [{"status": "in_progress"}] * 9
f.minutes(2); state = up.tick(f, state)
f.minutes(13); state = up.tick(f, state)
last = f.edits[-1][1]
check("testing: same message edited, bar moves", f.edits[-1][0] == "msg1" and "testing everything together" in last
      and "3 of 12 checks" in last and "Next update: 3" in last)
check("an ETA is shown", "<t:" in last)

calls = f.api_calls
for _ in range(5):
    f.minutes(1); state = up.tick(f, state)
check("GitHub API used at most every ~2 minutes", f.api_calls - calls <= 3 * 3)

f.run = dict(f.run, status="completed", conclusion="success", updated_at=iso(f.t))
f.minutes(2); state = up.tick(f, state)
check("tests passed: merging", "tests passed, merging" in f.edits[-1][1] and ":white_check_mark: Tests" in f.edits[-1][1])

f.order += ["M5", "M6"]; f.merged = {5: "M5", 6: "M6"}; f.refs["main"] = "M6"
f.minutes(1); state = up.tick(f, state)
check("merged: building the final version", "building the final version" in f.edits[-1][1])

f.published = "M6"
f.minutes(2); state = up.tick(f, state)
check("published: restarting the server", "restarting the server" in f.edits[-1][1])

f.local["deployed-commit.txt"] = "M6"
f.minutes(2); state = up.tick(f, state)
check("live: its pull requests are remembered for the notes", 5 in state.get("covered", []) and 6 in state["covered"])
check("deployed: live at 100%, then no more edits", "Update is live" in f.edits[-1][1] and not state["trackers"])
n = len(f.edits)
f.minutes(1); state = up.tick(f, state)
check("nothing more after live", len(f.edits) == n and len(f.posts) == 1)

# a batch whose tests fail for good
f.batches["B2"] = ("M6", [7]); f.refs["batch"] = "B2"
f.run = None
state = up.tick(f, state)
f.run = {"id": 10, "status": "completed", "conclusion": "failure", "run_attempt": 2,
         "run_started_at": iso(f.t), "updated_at": iso(f.t)}
f.minutes(3); state = up.tick(f, state)
check("failed check: waits while the batch merge decides", "looking at whether it was a fluke" in f.edits[-1][1])
f.minutes(25); state = up.tick(f, state)
check("still deciding: not given up", state["trackers"])
f.deciding = False
f.minutes(3); state = up.tick(f, state)
check("batch merge done without merging: held back, message closed", "Update held back" in f.edits[-1][1] and not state["trackers"])

# someone deleted the message
f.batches["B3"] = ("M6", [8]); f.refs["batch"] = "B3"; f.run = None
state = up.tick(f, state)
f.gone = True; f.minutes(1); f.run = {"id": 11, "status": "in_progress", "conclusion": None, "run_attempt": 1,
                                      "run_started_at": iso(f.t), "updated_at": iso(f.t)}
f.minutes(3); state = up.tick(f, state)
check("deleted message: dropped, not posted again", not state["trackers"] and len(f.posts) == 3)

# post-update-notes.py leaves out what a bar already showed
import json, subprocess, tempfile
spec2 = importlib.util.spec_from_file_location("notes", os.path.join(ROOT, "server/xelabrain/post-update-notes.py"))
notes = importlib.util.module_from_spec(spec2)
spec2.loader.exec_module(notes)
with tempfile.TemporaryDirectory() as d:
    repo, srv = os.path.join(d, "repo"), os.path.join(d, "srv")
    os.makedirs(os.path.join(srv, "update-progress"))
    g = lambda *a: subprocess.run(["git", "-C", repo, *a], check=True, capture_output=True, text=True).stdout.strip()
    subprocess.run(["git", "init", "-q", repo], check=True)
    g("config", "user.email", "ci@example.com"); g("config", "user.name", "ci")
    g("commit", "-q", "--allow-empty", "-m", "start"); old = g("rev-parse", "HEAD")
    g("commit", "-q", "--allow-empty", "-m", "Merge pull request #5 (batch)", "-m", "Shiny new mounts")
    g("commit", "-q", "--allow-empty", "-m", "Merge pull request #9 (batch)", "-m", "Hand-merged fix for bridges")
    new = g("rev-parse", "HEAD")
    with open(os.path.join(srv, "update-progress", "state.json"), "w") as f:
        json.dump({"covered": [5]}, f)
    covered = notes.bar_covered(srv)
    left = notes.merged_titles(repo, old, new, covered)
    check("notes: a change the bar showed is left out, others stay", left == ["Hand-merged fix for bridges"])
    with open(os.path.join(srv, "update-progress", "state.json"), "w") as f:
        json.dump({"covered": [5, 9]}, f)
    os.environ.update(SERVER_DIR=srv, REPO_DIR=repo)
    out = subprocess.run([sys.executable, os.path.join(ROOT, "server/xelabrain/post-update-notes.py"), "--dry-run", old, new],
                         capture_output=True, text=True, env=os.environ).stdout
    check("notes: nothing posted when the bar showed it all", "already lists this update" in out)
    os.remove(os.path.join(srv, "update-progress", "state.json"))
    out = subprocess.run([sys.executable, os.path.join(ROOT, "server/xelabrain/post-update-notes.py"), "--dry-run", old, new],
                         capture_output=True, text=True, env=os.environ).stdout
    check("notes: no bar, full post as before", "Shiny new mounts" in out and "bridges" in out)

print("Update progress: all checks passed." if not FAILS else f"Update progress: {len(FAILS)} check(s) failed")
sys.exit(1 if FAILS else 0)
