#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-or-later
# Fetch the source and published web assets used in Convert Offline 1.2.
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
revision=ea2d70e4111939bf691e8e4950d56e420de66b37
layer_hash=a69b70e1e7b24d34d687e30ba6ec000cccac455f68c285754181ffe8dfebb46e
archive_hash=ed54c44163fc82ba874202029690f0eacdc6ca1cce2caabd98ba25dbbe87618d
inputs="$repo_dir/build/inputs"
if [[ ${1:-} == --native ]]; then
    read -r revision layer_hash archive_hash < <(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["revision"], d["layer"], d["archive"])' "$repo_dir/android/native/engine.lock.json")
    [[ $revision =~ ^[a-f0-9]{40}$ && $layer_hash =~ ^[a-f0-9]{64}$ && $archive_hash =~ ^[a-f0-9]{64}$ ]]
fi

mkdir -p "$repo_dir/build"
exec 9>"$repo_dir/build/prepare-engine.lock"
flock 9
if [[ -d "$inputs" ]]; then
    if [[ -f "$inputs/engine.sha256" && "$(<"$inputs/engine.sha256")" == "$layer_hash" && -s "$inputs/convert/index.html" && -s "$inputs/convert/cache.json" ]] &&
        (cd "$inputs" && echo "$archive_hash  upstream-source.tar.gz" | sha256sum --status --check); then
        echo "1.2 motoru hazır: $inputs"
        exit 0
    fi
    echo "Mevcut girdiler doğrulanamadı. build/inputs klasörünü başka bir konuma taşıyıp tekrar çalıştır." >&2
    exit 1
fi

stage="$(mktemp -d "$repo_dir/build/inputs.XXXXXXXX")"
trap 'rm -rf -- "$stage"' EXIT
fetch=(curl --fail --location --silent --show-error --retry 2 --connect-timeout 20 --proto '=https' --proto-redir '=https')
registry=https://ghcr.io/v2/p2r3/convert
"${fetch[@]}" "https://codeload.github.com/p2r3/convert/tar.gz/$revision" -o "$stage/upstream-source.tar.gz"
token="$("${fetch[@]}" 'https://ghcr.io/token?service=ghcr.io&scope=repository:p2r3/convert:pull' | python3 -c 'import json, sys; print(json.load(sys.stdin)["token"])')"
"${fetch[@]}" -H "Authorization: Bearer $token" "$registry/blobs/sha256:$layer_hash" -o "$stage/engine.tar.gz"
unset token
(
    cd "$stage"
    echo "$archive_hash  upstream-source.tar.gz" | sha256sum --check
    echo "$layer_hash  engine.tar.gz" | sha256sum --check
    mkdir convert
    tar --extract --gzip --file=engine.tar.gz --directory=convert --strip-components=5 --no-same-owner usr/share/nginx/html/convert
    test -s convert/index.html
    test -s convert/cache.json
    echo "$layer_hash" >engine.sha256
    rm -- engine.tar.gz
)
mv -T -- "$stage" "$inputs"
trap - EXIT
echo "1.2 motoru hazır: $inputs"
