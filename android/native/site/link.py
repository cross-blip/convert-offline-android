"""Cross-compile generated C units using the same build definitions as their runtime."""
import argparse
import concurrent.futures
import json
import os
from pathlib import Path
import re
import shlex
import subprocess

parser=argparse.ArgumentParser()
parser.add_argument("work",type=Path)
parser.add_argument("ndk",type=Path)
parser.add_argument("abi",choices=["armeabi-v7a","arm64-v8a","x86_64"])
parser.add_argument("destination",type=Path)
parser.add_argument("--jobs",type=int,default=2)
args=parser.parse_args()
work=args.work.resolve()
src=Path(__file__).resolve().parent
tools=work/"tools"
abi=args.abi
target={"armeabi-v7a":"armv7a-linux-androideabi","arm64-v8a":"aarch64-linux-android","x86_64":"x86_64-linux-android"}[abi]+"28"
compiler=args.ndk.resolve()/"toolchains/llvm/prebuilt/linux-x86_64/bin"
obj=work/("objects-"+abi)
obj.mkdir(exist_ok=True)
dst=args.destination.resolve()
dst.mkdir(parents=True,exist_ok=True)
groups=list(json.loads((src/"modules.json").read_text()))
header = [f'extern "C" SHUnit *sh_export_site_{g}();' for g in ["platform"]+groups]
header += ['static SHUnitCreator findUnit(const std::string &group) {',
           *[f'    if(group=="{g}") return sh_export_site_{g};' for g in groups],
           '    return nullptr;', '}']
(obj/"units.h").write_text("\n".join(header)+"\n")
build=(tools/abi/"build.ninja").read_text()
spec=next(s for s in build.split("\n\n") if re.search(r"^build [^\n]*internal_unit\.c\.o:",s,re.M))
flags=shlex.split(re.search(r"^  DEFINES = (.*)$",spec,re.M)[1])
includes=[tools/"hermes/include",tools/"hermes/public",tools/"hermes/API",tools/"hermes/API/jsi",tools/"hermes/external/llvh/include",tools/abi/"include",tools/abi/"external/llvh/include",tools/"image",tools/"image/libwebp-1.5.0/src",obj]
common=[*flags,*shlex.split(re.search(r"^  INCLUDES = (.*)$",spec,re.M)[1]),*["-I"+str(p) for p in includes],"-DNDEBUG","-fPIC","-g0","-fvisibility=hidden","-ffunction-sections","-fdata-sections"]
names=["platform",*groups]
def compile(unit):
    source=work/"gen"/(unit+".c"); out=obj/(unit+".o")
    if not out.exists() or source.stat().st_mtime>out.stat().st_mtime:
        subprocess.run([compiler/(target+"-clang"),*common,"-w","-O0","-c",source,"-o",out],check=True)
with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as pool:
    list(pool.map(compile,names))
for unit in ["runner","raster"]:
    subprocess.run([compiler/(target+"-clang++"),*common,"-std=c++17","-O1","-c",src/(unit+".cpp"),"-o",obj/(unit+".o")],check=True)
image=tools/"image"/abi
runtime=tools/abi/"lib/libhermesvmlean.so"
if not runtime.exists(): raise SystemExit("Build the Android lean runtime before linking")
runtime_tmp=dst/(runtime.name+".tmp")
subprocess.run([compiler/"llvm-strip","--strip-unneeded",runtime,"-o",runtime_tmp],check=True)
runtime_tmp.replace(dst/runtime.name)
executable=dst/"libconvert_site.so.tmp"
subprocess.run([compiler/(target+"-clang++"),"-static-libstdc++","-fPIE","-pie","-Wl,--gc-sections,-z,max-page-size=16384,-rpath,$ORIGIN",
    "-o",executable,*[obj/(s+".o") for s in ["runner","raster",*names]],"-L"+str(dst),"-lhermesvmlean",
    image/"libwebp.a",image/"libsharpyuv.a",image/"libcpufeatures-webp.a","-lm","-ldl","-llog"],check=True)
subprocess.run([compiler/"llvm-strip","--strip-unneeded",executable],check=True)
executable.replace(dst/"libconvert_site.so")
