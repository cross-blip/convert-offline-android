"""One explicit Native 0.22 release request. Ordinary pushes and cron stay on latest."""
import hashlib
import json
import subprocess

CANDIDATE = "e5ce796a8effe8101b84ed7dc364bd711d32ab2fbd23518f88fea162d3e5bd67"
BASE = "993be5b97f7291648941349990080df6eaaeb7f7c49dffd405d2973ddd2a9726"
REQUEST = "Native-Engine: native-v0.21"
LOCK_SHA256 = "56824933dfd40a7f1816d5c360ef068a7e9032cf1fa560d2b87ae86b78e349e6"


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def select(event, ref, tag, lock, resolve):
    if event != "push":
        return resolve(), False
    trailers = git("log", "-1", "--format=%(trailers:key=Native-Engine)")
    if not trailers:
        return resolve(), False
    if (trailers != REQUEST or ref != "refs/heads/main" or tag != "native-v0.21"
            or git("rev-parse", tag + "^{commit}") != BASE
            or git("log", "-1", "--format=%P") != CANDIDATE
            or git("diff", "--name-only", CANDIDATE, "HEAD", "--", "android", "scripts/prepare-engine.sh")
            or hashlib.sha256(lock.read_bytes()).hexdigest() != LOCK_SHA256):
        raise ValueError("Unexpected Native snapshot request or release inputs")
    print("Explicit Native 0.22 Termux maintenance release using the verified native-v0.21 lock")
    return json.loads(lock.read_bytes()), True
