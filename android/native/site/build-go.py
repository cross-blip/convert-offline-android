"""Build the site's GopherJS playground compiler with imports supplied by an embedded package archive."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
src=Path(__file__).resolve().parent
work,engine,site,go=map(lambda s:Path(s).resolve(),sys.argv[1:5]);abis=sys.argv[5:] or ["arm64-v8a","x86_64"]
work.mkdir(parents=True,exist_ok=True)
sha="786626a4e9f09ecc535c52f33c066bb6aec3a687";archive=work/"playground.tar.gz"
build=work/"native"
if not archive.exists():subprocess.run(["curl","-fsSL","--retry","2","--max-time","180","https://codeload.github.com/gopherjs/gopherjs.github.io/tar.gz/"+sha,"-o",archive],check=True)
if hashlib.sha256(archive.read_bytes()).hexdigest()!="e014047823617bf88b05161141e66d068accadd49d58ba2d91ed80c50152ec3c":raise ValueError("Wrong GopherJS playground revision")
with tarfile.open(archive) as tar:
    for rel in ["go.mod","go.sum","internal/cmd/compile/internal/compiler.go","internal/cmd/compile/internal/packageCache.go","internal/cmd/compile/internal/fetcher.go"]:
        data=tar.extractfile(f"gopherjs.github.io-{sha}/playground/"+rel).read()
        dest=build/rel;dest.parent.mkdir(parents=True,exist_ok=True);dest.write_bytes(data)
inner=build/"internal/cmd/compile/internal"
p=inner/"fetcher.go";s=p.read_text()
s=s.replace('"github.com/gopherjs/gopherjs/js"','"embed"').replace('"honnef.co/go/js/xhr"','"io/fs"')
a=s.index('func (f *fetcher) fetchFile')
b=s.index('\nfunc ',a+5)
s=s[:a]+'''//go:embed pkg
var packages embed.FS

func (f *fetcher) fetchFile(importPath string) ([]byte, error) {
    if !fs.ValidPath(importPath) { return nil, fmt.Errorf("invalid import path %q", importPath) }
    return packages.ReadFile("pkg/"+importPath+".zip")
}
'''+s[b:]
p.write_text(s)
shutil.copytree(site/"external/gopherjs/pkg",inner/"pkg",dirs_exist_ok=True)
main=inner.parent/"android/main.go";main.parent.mkdir(exist_ok=True)
main.write_text('''package main
import ("fmt"; "os"; "path/filepath"; backend "github.com/gopherjs/gopherjs.github.io/playground/internal/cmd/compile/internal")
func run() error {
    if len(os.Args)!=3 {return fmt.Errorf("expected Go source and JavaScript destination")}
    data,err:=os.ReadFile(os.Args[1]);if err!=nil{return err}
    output,err:=backend.NewCompiler(backend.NewFetcher()).Compile(map[string]string{filepath.Base(os.Args[1]):string(data)})
    if err!=nil{return err};return os.WriteFile(os.Args[2],[]byte(output),0600)
}
func main(){if err:=run();err!=nil{fmt.Fprintln(os.Stderr,err);os.Exit(1)}}
''')
for abi in abis:
    arch={"armeabi-v7a":"arm","arm64-v8a":"arm64","x86_64":"amd64"}[abi]
    env=dict(os.environ,GOOS="android",GOARCH=arch,CGO_ENABLED="1",CC=str(Path(os.environ["ANDROID_NDK"])/"toolchains/llvm/prebuilt/linux-x86_64/bin"/({"arm":"armv7a-linux-androideabi","arm64":"aarch64-linux-android","amd64":"x86_64-linux-android"}[arch]+"28-clang")),CGO_LDFLAGS="-Wl,-z,max-page-size=16384",GOCACHE=str(work/"cache"),GOMODCACHE=str(work/"modules"),GOTOOLCHAIN="local")
    subprocess.run([go,"build","-mod=mod","-trimpath","-buildmode=pie","-ldflags=-linkmode=external -s -w -buildid=","-o",engine/"lib"/abi/"libconvert_gojs.so","./internal/cmd/compile/android"],cwd=build,env=env,check=True)
