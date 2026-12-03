"""Build the pinned published FLO codec and its PCM file adapter for Android."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile

work,engine=map(lambda x:Path(x).resolve(),sys.argv[1:3])
abis=sys.argv[3:] or ["arm64-v8a","x86_64"]
work.mkdir(parents=True,exist_ok=True)
archive=work/"source.tar.gz"
if not archive.is_file():
    subprocess.run(["curl","-fsSL","--retry","2","https://codeload.github.com/flo-audio/flo/tar.gz/32439de08bf655b11ab88425b35478a8928b3f19","-o",archive],check=True)
if hashlib.sha256(archive.read_bytes()).hexdigest()!="1ebb632cf43106fd690af77b3ae8c063b6a7487d602fbfb6a0756191d85d0caf":raise ValueError("FLO source hash mismatch")
with tarfile.open(archive) as t:
    for m in t:
        parts=Path(m.name).parts[1:]
        if not m.isfile() or not parts or ".." in parts:continue
        if parts[0]=="reflo" and (parts[-1] in {"Cargo.toml","Cargo.lock"} or parts[-1].endswith(".rs")):
            file=work/"source"/Path(*parts);file.parent.mkdir(exist_ok=True,parents=True);file.write_bytes(t.extractfile(m).read())
        if parts==("LICENSE",):(engine/"notices"/"FLO-LICENSE").write_bytes(t.extractfile(m).read())
project=work/"source/reflo"
adapter=project/"src/bin/convert_android.rs"
adapter.parent.mkdir(exist_ok=True)
shutil.copyfile(Path(__file__).with_name("flo.rs"),adapter)
ndk=Path(os.environ["ANDROID_NDK"])/"toolchains/llvm/prebuilt/linux-x86_64/bin"
for abi in abis:
    target={"armeabi-v7a":"armv7-linux-androideabi","arm64-v8a":"aarch64-linux-android","x86_64":"x86_64-linux-android"}[abi]
    rust_env=target.upper().replace("-","_")
    env=dict(os.environ,CARGO_BUILD_JOBS="2",**{"CARGO_TARGET_"+rust_env+"_LINKER":str(ndk/(("armv7a-linux-androideabi" if abi=="armeabi-v7a" else target)+"28-clang")),
        "CARGO_TARGET_"+rust_env+"_RUSTFLAGS":"-C link-arg=-Wl,-z,max-page-size=16384"})
    subprocess.run(["cargo","build","--locked","--no-default-features","--profile","dev","--bin","convert_android","--target",target],cwd=project,env=env,check=True)
    subprocess.run([ndk/"llvm-strip","--strip-unneeded",project/"target"/target/"debug/convert_android","-o",engine/"lib"/abi/"libconvert_flo.so"],check=True)
