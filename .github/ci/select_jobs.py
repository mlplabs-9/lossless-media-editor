"""Select the LLME checks for the actual GitHub Actions checkout."""
import json
import os
from pathlib import Path
import re
import subprocess

DOCS = {b"README.md", b".github/pull_request_template.md"}
ANDROID_CI = b".github/workflows/android-debug.yml"
RUST_CI = b".github/workflows/rust-core-ci.yml"
ANDROID_BUILD = {ANDROID_CI, b".github/ci/ffmpeg.py", b".github/ci/build-ffmpeg.sh"}


def git(*args):
    return subprocess.check_output(["git", *args], timeout=45)


def valid_sha(value):
    return isinstance(value, str) and bool(re.fullmatch(r"[0-9a-f]{40}", value)) and value != "0" * 40


def changed(revisions):
    # Treat moves as removal plus addition. A newline may be part of a name.
    raw = git("diff", "--no-renames", "--name-only", "-z", "--no-ext-diff",
              "--no-textconv", "--ignore-submodules=none", revisions, "--")
    if raw and not raw.endswith(b"\0"):
        raise SystemExit("Truncated Git name list")
    return set(raw.split(b"\0")[:-1])


def changes(event, data, sha):
    if event == "workflow_dispatch":
        return None
    if event == "pull_request":
        pr = data.get("pull_request") or {}
        base = (pr.get("base") or {}).get("sha")
        head = (pr.get("head") or {}).get("sha")
        if not (valid_sha(base) and valid_sha(head)):
            raise SystemExit("Incomplete PR identity")
        parents = git("show", "-s", "--format=%P", sha).decode().split()
        if parents != [base, head] or pr["base"].get("ref") != "main":
            raise SystemExit("Not the expected PR merge checkout")
        ranges = [f"{base}...{head}", f"{base}..{sha}"]
    elif event == "push":
        if data.get("ref") != "refs/heads/main" or data.get("after") != sha:
            raise SystemExit("Unexpected push target")
        before = data.get("before")
        if not valid_sha(before):
            return None
        ranges = [f"{before}..{sha}"]
    else:
        raise SystemExit("Unsupported event")
    try:
        names = set().union(*(changed(span) for span in ranges))
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
        print("::warning::Git diff unavailable, running both jobs")
        return None
    return names or None


def validate_doc(name):
    # Only the two fixed paths in DOCS can be read here, never an arbitrary PR path.
    path = name.decode("ascii")
    entry = git("ls-tree", "-z", "HEAD", "--", path)
    if not entry.startswith(b"100644 blob "):
        raise SystemExit(f"Expected a regular document: {path}")
    try:
        body = git("show", f"HEAD:{path}").decode("utf-8-sig")
    except UnicodeDecodeError:
        raise SystemExit(f"Expected UTF-8 text: {path}") from None
    if not body.strip() or "\0" in body or re.search(r"^(?:<<<<<<< |=======\r?$|>>>>>>> )", body, re.M):
        raise SystemExit(f"Empty, binary or conflicted document: {path}")


def select(names):
    if not names:
        return "both"
    android = rust = False
    for name in names - DOCS:
        if name.startswith(b"android/") or name == ANDROID_CI:
            android = True
        elif name == RUST_CI:
            rust = True
        else:
            # All core/** changes affect the native Android build. Unknown paths
            # (including this selector and the caller workflow) also run both.
            return "both"
    if android and rust:
        return "both"
    return "android" if android else "rust" if rust else "docs"


def main():
    sha = os.environ["GITHUB_SHA"]
    if not valid_sha(sha) or git("rev-parse", "HEAD").decode().strip() != sha:
        raise SystemExit("Wrong checkout")
    event = os.environ["GITHUB_EVENT_NAME"]
    data = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_bytes())
    names = changes(event, data, sha)
    for name in sorted(DOCS if names is None else DOCS & names):
        validate_doc(name)
    plan = select(names)
    # Compare clean and normal checkouts only on PRs that can change the native build.
    cold = event == "pull_request" and (names is None or bool(ANDROID_BUILD & names))
    print(f"Selected: {plan} at {sha}")
    print(f"Additional cold build: {cold}")
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
        print(f"plan={plan}", file=out)
        print(f"cold={str(cold).lower()}", file=out)
        print(f"tested_sha={sha}", file=out)


if __name__ == "__main__":
    main()
