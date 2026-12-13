"""One explicit Native 0.16 release request. Ordinary pushes and cron stay on latest."""
import hashlib
import json
import subprocess

CANDIDATE = "f95b97de62a6028129d09731020cde291432d0805e457eb76803aab67ed1eae7"
BASE = "a880363765db8a1826afc635cf77fef90e87eb65b38b36cc0b68e4318f524707"
REQUEST = "Native-Engine: native-v0.15"
LOCK_SHA256 = "846d25e05630cb4b175b3f04feb141d3326b303836aac28ea32295500ebb2bff"


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def select(event, ref, tag, lock, resolve):
    if event != "push":
        return resolve(), False
    trailers = git("log", "-1", "--format=%(trailers:key=Native-Engine)")
    if not trailers:
        return resolve(), False
    if (trailers != REQUEST or ref != "refs/heads/main" or tag != "native-v0.15"
            or git("rev-parse", tag + "^{commit}") != BASE
            or git("log", "-1", "--format=%P") != CANDIDATE
            or git("diff", "--name-only", CANDIDATE, "HEAD", "--", "android", "scripts/prepare-engine.sh")
            or hashlib.sha256(lock.read_bytes()).hexdigest() != LOCK_SHA256):
        raise ValueError("Unexpected Native snapshot request or release inputs")
    print("Explicit Native 0.16 GUI/SQLite release using the verified native-v0.15 lock")
    return json.loads(lock.read_bytes()), True
