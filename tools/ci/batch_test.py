#!/usr/bin/env python3
"""Watches the full test of a batch (batch-merge.yml) so that a batch is only failed for what it broke.

    batch_test.py <Build run id>

What it does, the way the big merge queues do it (Chromium's commit queue, docs/ci.md has the details):
  1. Waits for the run. Green: done.
  2. Failed: re-runs only the failed jobs, once, on the same code. In parallel it runs the failed play test
     groups on main, without the batch ("main check").
  3. The retry passes: the test is flaky. The batch counts as green and an issue "Flaky play test: <key>" is
     opened (or gets a comment), so the test is fixed instead of forgotten.
  4. The retry fails and the same section fails on main too: main is red, the batch didn't do it. An issue
     "Red on main: <key>" (label red-on-main) is opened. While it is open, a play test that fails ONLY in that
     section passes with a warning (Build's Verdict step reads the issues); the section still runs every time.
     The failed jobs are run once more under that rule.
  5. Anything else stays a failure and goes to the blame step, with the failed sections it should look at.
A red-on-main issue is closed by the first batch whose run passes that section.

Outputs (GITHUB_OUTPUT): conclusion, sections (failed play test keys the batch is blamed for), other (1 when
a job that is not a play test failed), flaky, red.
"""
import json
import os
import re
import subprocess
import sys
import time
from datetime import datetime, timezone

REPO = os.environ.get("REPO", "")
SERVER = os.environ.get("GITHUB_SERVER_URL", "https://github.com")
BOT = "github-actions[bot]"
PLAY = "Agent play test"
FAIL_IN = re.compile(r"KINGDOM_CORE_PLAYTEST: FAIL in '([^']+)'")
FOOTER = "\n\n---\n_Opened by the batch merge (tools/ci/batch_test.py)._"


def gh(*args, parse=True, check=True):
    out = subprocess.run(["gh", "api", *args], capture_output=True, text=True)
    if out.returncode != 0:
        if check:
            raise RuntimeError(f"gh api {' '.join(args)}: {out.stderr.strip()[:300]}")
        return None
    return json.loads(out.stdout) if parse and out.stdout.strip() else out.stdout


def run_url(run, attempt=None):
    return f"{SERVER}/{REPO}/actions/runs/{run}" + (f"/attempts/{attempt}" if attempt else "")


def wait_run(run, attempt, minutes=100):
    """Conclusion of the run once its attempt number `attempt` (or a later one) has finished."""
    end = time.time() + minutes * 60
    while time.time() < end:
        r = gh(f"repos/{REPO}/actions/runs/{run}", check=False)
        if r and r["status"] == "completed" and r.get("run_attempt", 1) >= attempt:
            return r["conclusion"] or "failure"
        time.sleep(10)
    return "timed_out"


def jobs(run, attempt=None):
    path = f"repos/{REPO}/actions/runs/{run}" + (f"/attempts/{attempt}" if attempt else "") + "/jobs"
    found, page = [], 1
    while True:
        got = gh(f"{path}?per_page=100&page={page}")["jobs"]
        found += got
        if len(got) < 100:
            return found
        page += 1


def job_log(job_id):
    """A finished job's whole log. Right after a run ends the log can be missing or cut short (it then has no
    "FAIL in" lines yet, which made the blame step treat a whole group as failed), so ask until its last lines
    are there."""
    text, err = "", ""
    # Newer gh refuses to print output with terminal escape sequences (play test logs have colour codes) unless
    # told it may: without this every log came back empty and whole groups were blamed (2026-12-19).
    flag = ["--allow-escape-sequences"]
    for _ in range(18):
        out = subprocess.run(["gh", "api", *flag, f"repos/{REPO}/actions/jobs/{job_id}/logs"], capture_output=True,
                             text=True, errors="replace")
        text, err = (out.stdout or ""), (out.stderr or "").strip()
        if flag and out.returncode != 0 and "unknown flag" in err:
            flag = []  # an older gh that prints them anyway
            continue
        if "Cleaning up orphan processes" in text or "Post job cleanup" in text:
            return text
        time.sleep(10)
    # say why, so a blame of a whole group can be traced (2026-12-19: every log came back without its FAIL lines)
    print(f"Log of job {job_id} not readable in full: {len(text)} characters, exit message: {err[:300] or '-'}")
    return text


def group_of(name):
    """'Agent play test (...) [caves,wild]' -> ['caves', 'wild']; no brackets -> []."""
    m = re.search(r"\[([a-z_,]+)\]\s*$", name)
    return m.group(1).split(",") if m else []


def sections_failed_in(job, names, whole_group=True):
    """Keys of the sections a play test job failed in. An unreadable log blames the job's whole group, unless
    whole_group is False (the main check: a section is only called red on main when its FAIL line is seen)."""
    keys = {names[n] for n in FAIL_IN.findall(job_log(job["id"])) if n in names}
    return keys or (set(group_of(job["name"])) if whole_group else set())


def failures(job_list, names):
    """(failed play test keys, their groups as 'a,b,c', whether any other job failed)."""
    keys, groups, other = set(), [], False
    for j in job_list:
        if j["conclusion"] not in ("failure", "timed_out"):
            continue
        if j["name"].startswith(PLAY):
            keys |= sections_failed_in(j, names)
            if group_of(j["name"]):
                groups.append(",".join(group_of(j["name"])))
        elif j["name"] not in ("all-passed", "playtest-results", "deploy"):
            other = True
            print(f"Failed job: {j['name']}")
    return keys, groups, other


def ensure_label(name, color, description):
    if gh(f"repos/{REPO}/labels/{name}", check=False) is None:
        gh("-X", "POST", f"repos/{REPO}/labels", "-f", f"name={name}", "-f", f"color={color}",
           "-f", f"description={description}", check=False)


def bot_issues(label):
    """Open issues with this label that the workflow itself opened: {key: number}."""
    found = {}
    for i in gh(f"repos/{REPO}/issues?state=open&labels={label}&per_page=100") or []:
        m = re.match(r"^[^:]+: ([a-z_]+)\b", i["title"])
        if m and "pull_request" not in i and i["user"]["login"] == BOT:
            found[m.group(1)] = i["number"]
    return found


def note(label, title, key, body):
    """Opens the issue for this key, or adds a comment when it is already open."""
    open_ones = bot_issues(label)
    if key in open_ones:
        gh("-X", "POST", f"repos/{REPO}/issues/{open_ones[key]}/comments", "-f", f"body={body}{FOOTER}", check=False)
        return open_ones[key]
    made = gh("-X", "POST", f"repos/{REPO}/issues", "-f", f"title={title}", "-f", f"body={body}{FOOTER}",
              "-f", f"labels[]={label}", check=False)
    return made["number"] if made else None


def main_check_failed(groups, since, names, minutes=35):
    """Sections that fail on main without the batch, from the main check runs started at `since`.
    None when a check didn't finish in time (then nothing is known about main)."""
    end = time.time() + minutes * 60
    failed, left = set(), set(groups)
    while left and time.time() < end:
        runs = gh(f"repos/{REPO}/actions/workflows/build.yml/runs?branch=main&event=workflow_dispatch&created=>={since}&per_page=30",
                  check=False) or {"workflow_runs": []}
        for r in runs["workflow_runs"]:
            for j in jobs(r["id"]):
                g = ",".join(group_of(j["name"]))
                if j["name"].startswith(PLAY) and g in left and j["status"] == "completed":
                    left.discard(g)
                    if j["conclusion"] != "success":
                        got = sections_failed_in(j, names, whole_group=False)
                        print(f"Main check [{g}] failed without the batch: {sorted(got)} ({run_url(r['id'])})")
                        failed |= got
                    else:
                        print(f"Main check [{g}] passed without the batch ({run_url(r['id'])})")
        if left:
            time.sleep(20)
    return None if left else failed


def main():
    run = sys.argv[1]
    rules = json.load(open("tools/playtest/sections.json"))
    names = rules["section_names"]
    title_of = {k: n for n, k in names.items()}
    ensure_label("flaky-test", "c5def5", "A play test that failed, then passed on a retry of the same code")
    ensure_label("red-on-main", "b60205", "A play test section that fails on main: it only warns until this is closed")

    conclusion = wait_run(run, 1)
    print(f"Batch run finished: {conclusion}")
    blamed, other, flaky, red = set(), False, set(), set()
    second, attempt = set(), 1

    if conclusion == "failure":
        first, groups, other = failures(jobs(run, 1), names)
        print(f"Failed play test sections: {sorted(first) or '-'}")
        since = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        for g in groups:  # the same groups on main, without the batch, while the retry runs
            gh("-X", "POST", f"repos/{REPO}/actions/workflows/build.yml/dispatches", "-f", "ref=main",
               "-f", f"inputs[playtest_group]={g}", check=False)
        print("Retrying the failed jobs once on the same code.")
        gh("-X", "POST", f"repos/{REPO}/actions/runs/{run}/rerun-failed-jobs", check=False)
        time.sleep(30)
        conclusion = wait_run(run, 2)
        attempt = 2
        print(f"Retry finished: {conclusion}")
        if conclusion != "success":
            second, groups2, other = failures(jobs(run, 2), names)
            fresh = [g for g in groups2 if g not in groups]
            if fresh:
                # These groups first ran in the retry (the first attempt died before them, e.g. a network timeout in
                # the build), so they got no main check and no retry yet: give them both now, as for a first failure.
                print(f"Play test groups that first ran in the retry: {fresh}. Checking them on main and retrying once more.")
                for g in fresh:
                    gh("-X", "POST", f"repos/{REPO}/actions/workflows/build.yml/dispatches", "-f", "ref=main",
                       "-f", f"inputs[playtest_group]={g}", check=False)
                gh("-X", "POST", f"repos/{REPO}/actions/runs/{run}/rerun-failed-jobs", check=False)
                time.sleep(30)
                conclusion = wait_run(run, 3)
                attempt = 3
                print(f"Second retry finished: {conclusion}")
                if conclusion != "success":
                    second, groups2, other = failures(jobs(run, 3), names)
        if conclusion == "success":
            flaky = first | second
        else:
            blamed = second
            on_main = main_check_failed(groups2, since, names) if groups2 else set()
            if on_main is None:
                print("The main check didn't finish in time, so nothing is known about main.")
                on_main = set()
            red = second & on_main
            for key in sorted(red):
                note("red-on-main", f"Red on main: {key} ({title_of.get(key, key)})", key,
                     f"The play test section **{title_of.get(key, key)}** (`{key}`) fails on main **without** any waiting "
                     f"pull request, so the batch that hit it ({run_url(run)}) didn't break it.\n\n"
                     f"While this issue is open, a play test that fails only in this section passes with a warning, so other "
                     f"updates keep shipping. The section still runs every time. The first batch where it passes closes this "
                     f"issue. **This is a broken test or a bug that is live: fix it first.**")
            tolerated = set(bot_issues("red-on-main"))
            if red and not other and second <= tolerated:
                print(f"Only sections that are red on main failed ({sorted(second)}): running the failed jobs once more under that rule.")
                gh("-X", "POST", f"repos/{REPO}/actions/runs/{run}/rerun-failed-jobs", check=False)
                time.sleep(30)
                attempt += 1
                conclusion = wait_run(run, attempt)
                print(f"Run under the red-on-main rule finished: {conclusion}")
                if conclusion != "success":
                    blamed, _, other = failures(jobs(run, attempt), names)
            blamed = blamed - red if conclusion != "success" else set()

    if conclusion == "success":
        for key in sorted(flaky):
            note("flaky-test", f"Flaky play test: {key} ({title_of.get(key, key)})", key,
                 f"The play test section **{title_of.get(key, key)}** (`{key}`) failed in a batch and then **passed on a retry "
                 f"of the same code**: {run_url(run, 1)} (failed), {run_url(run, attempt)} (passed). The batch was merged.\n\n"
                 f"A test that fails at random costs every update about 15 minutes each time. Each new case is added here.")
        # a red-on-main section that passed again in this run: the fix is in, close its issue
        open_red = bot_issues("red-on-main")
        if open_red:
            still = set()
            for j in jobs(run):
                if j["name"].startswith(PLAY) and set(group_of(j["name"])) & set(open_red):
                    log = job_log(j["id"])
                    # no log: nothing is known, so nothing in this group is closed
                    still |= {names[n] for n in FAIL_IN.findall(log) if n in names} if log else set(group_of(j["name"]))
            for key, number in open_red.items():
                if key not in still and key not in red:
                    gh("-X", "POST", f"repos/{REPO}/issues/{number}/comments", "-f",
                       f"body=`{key}` passed in the batch run {run_url(run)}, so this is closed.{FOOTER}", check=False)
                    gh("-X", "PATCH", f"repos/{REPO}/issues/{number}", "-f", "state=closed", check=False)
                    print(f"Closed red-on-main issue #{number} ({key} passes again).")

    out = {"conclusion": conclusion, "sections": " ".join(sorted(blamed)), "other": "1" if other else "0",
           "flaky": " ".join(sorted(flaky)), "red": " ".join(sorted(red))}
    print(out)
    with open(os.environ.get("GITHUB_OUTPUT", os.devnull), "a") as f:
        for k, v in out.items():
            f.write(f"{k}={v}\n")
    summary = []
    if flaky:
        summary.append(f"Flaky (passed on a retry, issue opened): {', '.join(sorted(flaky))}")
    if red:
        summary.append(f"Red on main without the batch (issue opened): {', '.join(sorted(red))}")
    with open(os.environ.get("GITHUB_STEP_SUMMARY", os.devnull), "a") as f:
        f.write("".join(s + "\n\n" for s in summary))


if __name__ == "__main__":
    main()
