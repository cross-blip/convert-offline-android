"""One explicit Native 0.17 release request. Ordinary pushes and cron stay on latest."""
import hashlib
import json
import subprocess

CANDIDATE = "1cb3609f7e396fb70c36e841c24417c5f1c37275dc97e9fd7263adebb34ff634"
BASE = "fd927cef5be7e72cfdbf359c750f4988166a4cb89fc62b7a6d964903c68ac246"
REQUEST = "Native-Engine: native-v0.16"
LOCK_SHA256 = "846d25e05630cb4b175b3f04feb141d3326b303836aac28ea32295500ebb2bff"


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def select(event, ref, tag, lock, resolve):
    if event != "push":
        return resolve(), False
    trailers = git("log", "-1", "--format=%(trailers:key=Native-Engine)")
    if not trailers:
        return resolve(), False
    if (trailers != REQUEST or ref != "refs/heads/main" or tag != "native-v0.16"
            or git("rev-parse", tag + "^{commit}") != BASE
            or git("log", "-1", "--format=%P") != CANDIDATE
            or git("diff", "--name-only", CANDIDATE, "HEAD", "--", "android", "scripts/prepare-engine.sh")
            or hashlib.sha256(lock.read_bytes()).hexdigest() != LOCK_SHA256):
        raise ValueError("Unexpected Native snapshot request or release inputs")
    print("Explicit Native 0.17 SQLite/CSV release using the verified native-v0.16 lock")
    return json.loads(lock.read_bytes()), True
