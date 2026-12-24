#!/usr/bin/env python3
"""
Says when the free list stops being updated. Runs after every "Built-in configs" run on main: after LIMIT failed
runs in a row it opens one issue (assigned to the repository's owner, so GitHub e-mails them), with the reason from
the log; the first good run closes it. Uses the gh command. DRY_RUN=1 only prints.
"""
import json
import os
import subprocess
import sys

LIMIT = 3
TITLE = "لیست رایگان به‌روز نمی‌شود"
REPO = os.environ["GITHUB_REPOSITORY"]
RUN = os.environ["GITHUB_RUN_ID"]
DRY = os.environ.get("DRY_RUN") == "1"


def gh(path, *args):
    return subprocess.run(["gh", "api", f"repos/{REPO}/{path}", *args], capture_output=True, text=True, check=True).stdout


def write(path, *args):
    if DRY:
        print("would send:", path, *args)
    else:
        gh(path, *args)


def failures_before():
    """Failed runs in a row on main just before this one (cancelled ones say nothing), newest first."""
    runs = json.loads(gh("actions/workflows/configs.yml/runs?branch=main&status=completed&per_page=50"))["workflow_runs"]
    out = []
    for r in runs:
        if str(r["id"]) == RUN or r["conclusion"] in ("cancelled", "skipped"):
            continue
        if r["conclusion"] == "success":
            break
        out.append(r)
    return out


def reason():
    """The last telling lines of this run's log (none if GitHub hasn't stored it yet)."""
    try:
        jobs = json.loads(gh(f"actions/runs/{RUN}/jobs"))["jobs"]
        job = next(j for j in jobs if j["conclusion"] == "failure")
        lines = [l.split("Z ", 1)[-1].strip() for l in gh(f"actions/jobs/{job['id']}/logs").splitlines()]
        return [l for l in lines if any(w in l for w in ("rejected", "kept", "Error", "error", "did not start"))][-6:]
    except Exception as e:
        print(f"no log: {e}")
        return []


def open_issue():
    issues = json.loads(gh("issues?state=open&per_page=100"))
    return next((i["number"] for i in issues if i["title"] == TITLE and i["user"]["login"] == "github-actions[bot]"), None)


def main():
    issue = open_issue()
    if os.environ["RESULT"] == "success":
        if issue:
            write(f"issues/{issue}/comments", "-f", "body=لیست دوباره به‌روز شد.")
            write(f"issues/{issue}", "-X", "PATCH", "-f", "state=closed")
        print("the list is up to date")
        return
    earlier = failures_before()
    count = len(earlier) + 1
    print(f"{count} failed run(s) in a row; issue: {issue}")
    if count < LIMIT or issue:
        return
    since = earlier[-1]["created_at"].replace("T", " ").rstrip("Z")
    log = reason()
    body = (f"به‌روزرسانی خودکار لیست رایگان {count} بار پشت سر هم خطا داده است (از {since} UTC). "
            "برنامه‌ها همچنان آخرین لیست سالم را می‌گیرند، ولی سرورهای ازکارافتاده جایگزین نمی‌شوند.\n\n"
            f"آخرین اجرا: https://github.com/{REPO}/actions/runs/{RUN}\n")
    if log:
        body += "\n```\n" + "\n".join(l.replace("```", "")[:300] for l in log) + "\n```\n"
    body += "\nبا اولین اجرای موفق، این مورد خودکار بسته می‌شود."
    write("issues", "-f", f"title={TITLE}", "-f", f"body={body}", "-f", f"assignees[]={REPO.split('/')[0]}")


if __name__ == "__main__":
    sys.exit(main())
