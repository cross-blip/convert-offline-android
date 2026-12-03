"""Resolve the deployed Linux/amd64 converter, including its matching source revision."""
import hashlib
import json
import re
import subprocess
import tarfile
import tempfile
from pathlib import Path

LOCK = Path("android/native/engine.lock.json")
REGISTRY = "https://ghcr.io/v2/p2r3/convert"
ACCEPT = ", ".join(("application/vnd.oci.image.index.v1+json", "application/vnd.oci.image.manifest.v1+json",
                    "application/vnd.docker.distribution.manifest.list.v2+json", "application/vnd.docker.distribution.manifest.v2+json"))


def fetch(url, *args, headers=()):
    return subprocess.check_output(["curl", "-fsSL", "--retry", "3", "--proto", "=https",
                                    "--proto-redir", "=https", *headers, *args, url])


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def resolve():
    token = json.loads(fetch("https://ghcr.io/token?service=ghcr.io&scope=repository:p2r3/convert:pull"))["token"]
    headers = ["-H", "Authorization: Bearer " + token, "-H", "Accept: " + ACCEPT]

    def document(path, digest=None):
        raw = fetch(REGISTRY + "/" + path, headers=headers)
        if digest and "sha256:" + hashlib.sha256(raw).hexdigest() != digest:
            raise ValueError("Registry metadata digest mismatch")
        return json.loads(raw)

    manifest = document("manifests/latest")
    if "manifests" in manifest:
        digest, = [m["digest"] for m in manifest["manifests"] if m.get("platform", {}).get("os") == "linux"
                   and m["platform"].get("architecture") == "amd64"]
        manifest = document("manifests/" + digest, digest)
    config = manifest["config"]["digest"]
    image = document("blobs/" + config, config)
    labels = image["config"]["Labels"]
    revision = labels["org.opencontainers.image.revision"]
    if labels["org.opencontainers.image.source"].lower() != "https://github.com/p2r3/convert" or not re.fullmatch("[0-9a-f]{40}", revision):
        raise ValueError("Unexpected upstream source")
    history = [h for h in image["history"] if not h.get("empty_layer")]
    layer, = [layer["digest"] for h, layer in zip(history, manifest["layers"], strict=True)
              if "COPY /app/dist /usr/share/nginx/html/convert" in h.get("created_by", "")]
    if not re.fullmatch("sha256:[0-9a-f]{64}", layer):
        raise ValueError("Invalid web layer digest")
    old = json.loads(LOCK.read_text())
    if (old["revision"], old["layer"]) == (revision, layer[7:]):
        return old
    with tempfile.TemporaryDirectory() as tmp:
        source, web = (Path(tmp) / name for name in ("source", "layer"))
        fetch("https://codeload.github.com/p2r3/convert/tar.gz/" + revision, "-o", source)
        fetch(REGISTRY + "/blobs/" + layer, "-o", web, headers=headers)
        if sha(web) != layer[7:]:
            raise ValueError("Web layer digest mismatch")
        with tarfile.open(web, "r:gz") as archive:
            member = archive.getmember("usr/share/nginx/html/convert/cache.json")
            if not member.isfile() or member.size > 16 * 1024 * 1024:
                raise ValueError("Unexpected catalog")
            catalog = hashlib.sha256(archive.extractfile(member).read()).hexdigest()
        return dict(revision=revision, layer=layer[7:], archive=sha(source), catalog=catalog)


if __name__ == "__main__":
    LOCK.write_text(json.dumps(resolve(), indent=2) + "\n")
