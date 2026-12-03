"""Exercise native compiler SDKs, WASI, codecs, archive and speech tools using real files."""
import argparse
import io
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import tempfile
import wave
import zipfile

p=argparse.ArgumentParser()
p.add_argument("--lib",type=Path,required=True)
p.add_argument("--runtime",type=Path,required=True)
p.add_argument("--assets",type=Path,required=True)
p.add_argument("--qemu",type=Path)
p.add_argument("--only",default="")
args=p.parse_args()
lib,rt,assets=map(Path.resolve,(args.lib,args.runtime,args.assets))
prefix=([str(args.qemu.resolve())] if args.qemu else [])+[str(rt / ("linker64" if (rt / "linker64").exists() else "linker"))]
env=dict(os.environ,LD_LIBRARY_PATH=f"{lib}:{rt}",RAYON_NUM_THREADS="2",TZ="UTC")
def call(name,*arguments,folder,timeout=180,input=None):
    return subprocess.run(prefix+[str(lib/("libconvert_"+name+".so")),*map(str,arguments)],cwd=folder,env=env,
        input=input,stdout=subprocess.PIPE,stderr=subprocess.PIPE,check=True,timeout=timeout)
checks=[]
def case(name,fn):
    if args.only and args.only not in name:return
    try:
        with tempfile.TemporaryDirectory() as w:fn(Path(w))
        checks.append(True);print("PASS",name,flush=True)
    except Exception as e:
        detail=(e.stderr or b"").decode(errors="replace") if isinstance(e,subprocess.CalledProcessError) else str(e)
        print("FAIL",name,detail[-590:].replace("\n"," "),flush=True);checks.append(False)
def unpack(archive,path):
    with zipfile.ZipFile(assets/archive) as z:z.extractall(path)
def clang(d,triple,language):
    unpack("sdk-"+triple+".zip",d);unpack("sdk-resources.zip",d)
    if language=="c++":code=b'#include <vector>\n#include <cstdio>\nint main(){std::vector<int> v{3,8};std::printf("Merhaba %d\\n",v[1]);}'
    else:code=b'#include <stdio.h>\nint main(void){puts("Merhaba");}'
    src=d/"source";src.write_bytes(code);out=d/"a.out";obj=d/"a.o"
    wasm=triple.startswith("wasm")
    flags=["--driver-mode="+("g++" if language=="c++" else "gcc"),"--target="+triple,"--sysroot="+str(d/"sysroot"),"-resource-dir="+str(d/"resource"),"-isystem",str(d/"resource/include"),"-O2"]
    if wasm and language=="c++":flags.append("-fwasm-exceptions")
    if not wasm:
        flags+=["-rtlib=compiler-rt","-unwindlib=libunwind"]
        if language=="c++":flags.append("-stdlib=libc++")
    call("clang",*flags,"-x",language,src,"-S","-o",d/"a.s",folder=d)
    assert (d/"a.s").stat().st_size>80
    call("clang",*flags,"-x",language,src,"-c","-o",obj,folder=d)
    log=call("clang",*flags,"-static","--ld-path="+str(lib/"libconvert_link.so"),"-###",obj,"-o",out,folder=d).stderr.decode()
    jobs=[re.findall(r'"((?:[^"\\]|\\.)*)"',line) for line in log.splitlines() if line.startswith(' "')]
    assert len(jobs)==1,log[-500:]
    linker=[]
    for arg in jobs[0][1:]:
        linker.extend(["-lc++","-lc++abi"] if arg=="-lc++_shared" and "linux-musl" in triple else [arg])
    call("link","-flavor","wasm" if wasm else "gnu",*linker,folder=d)
    raw=out.read_bytes()
    assert raw.startswith(b"\0asm" if wasm else b"MZ" if "windows" in triple else b"\x7fELF")
    if wasm:assert b"Merhaba" in call("wasi","run","-W","fuel=1000000000","-W","max-memory-size=268435456",out,folder=d).stdout
for target in ["wasm32-unknown-wasip1","x86_64-unknown-linux-musl","i686-unknown-linux-musl","aarch64-unknown-linux-musl",
               "armv7-unknown-linux-musleabihf","riscv64-unknown-linux-musl","x86_64-w64-windows-gnu","i686-w64-windows-gnu",
               "aarch64-w64-windows-gnu","armv7-w64-windows-gnu"]:
    for language in ["c","c++"]:case("clang "+target+" "+language,lambda w,t=target,l=language:clang(w,t,l))
def gopher(d):
    f=d/"main.go";js=d/"result.js";f.write_text('package main\nimport "fmt"\nfunc main(){fmt.Println("Merhaba İstanbul")}')
    call("gojs",f,js,folder=d)
    assert "Merhaba İstanbul" in subprocess.check_output(["node",js],text=True)
case("GopherJS native compilation",gopher)
def checkwave(w):
    with wave.open(str(w),"rb") as f:
        count=f.getnframes();pcm=f.readframes(count)
        assert count>128 and any(pcm)
def speech(d):
    unpack("espeak-data.zip",d)
    f=d/"tr.txt";f.write_text("İzmir ve İstanbul");out=d/"ses.wav"
    call("speech","--path="+str(d),"-v","tr","-b","1","-w",out,"-f",f,folder=d)
    checkwave(out)
case("Turkish text to speech",speech)
def synth(d):
    track=b"\x00\x90\x3c\x64\x60\x80\x3c\x00\x00\xff\x2f\x00"
    m=d/"melody.mid";m.write_bytes(b"MThd"+struct.pack(">IHHH",6,0,1,96)+b"MTrk"+struct.pack(">I",len(track))+track)
    out=d/"sound.wav";call("sound","midi",m,out,"44100",assets/"TimGM6mb.sf2",folder=d);checkwave(out)
case("MIDI with published SoundFont",synth)
def tracker(d):
    header=bytearray(1084);header[:4]=b"Test";header[42:44]=b"\0\x20";header[45]=64;header[48:50]=b"\0\x01";header[950]=1;header[1080:1084]=b"M.K."
    pat=bytearray(1024);pat[:4]=bytes([1,0xac,0x10,0]);m=d/"sound.mod";m.write_bytes(header+pat+bytes([100,100,156,156])*16)
    out=d/"sound.wav";call("sound","tracker",m,out,"22050",folder=d);checkwave(out)
case("ProTracker MOD synthesis",tracker)
def woff(d):
    src=d/"font.woff2";src.write_bytes(next(assets.glob("academico-*.woff2")).read_bytes())
    call("woffdec",src,folder=d);ttf=d/"font.ttf";assert ttf.read_bytes()[:4] in [b"\0\1\0\0",b"OTTO"]
    src.unlink();call("woffenc",ttf,folder=d);assert src.read_bytes().startswith(b"wOF2")
case("WOFF2 decode and encode",woff)
def binary(d):
    src=d/"math.wat";src.write_text('(module (func (export "add") (param i32 i32) (result i32) local.get 0 local.get 1 i32.add))')
    wasm=d/"math.wasm";wat=d/"roundtrip.wat";call("wat2wasm",src,"-o",wasm,folder=d);call("wasm2wat",wasm,"-o",wat,folder=d)
    assert 'i32.add' in wat.read_text() and 'export "add"' in wat.read_text()
case("WABT round trip",binary)
print("TOTAL",sum(checks),"/",len(checks),flush=True)
raise SystemExit(0 if all(checks) else 1)
