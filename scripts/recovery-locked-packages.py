import hashlib,json,os,sys,shutil,tarfile,subprocess,ast
from pathlib import Path
from unittest.mock import patch
site=Path("android/native/site")
sys.path.insert(0,str(site))
import termux_fetch
root=Path(os.environ["RUNNER_TEMP"])
verified=root/"verified"
verified.mkdir()
refs=[x for p in [site.parent/"termux-packages.json",*(site/n for n in ("media-packages.lock.json","packages.lock.json","image-packages.lock.json"))] for a in json.loads(p.read_text()).values() for x in a.values()]
deb=list(json.loads((site/"pandoc-armhf.lock.json").read_text()).values())
want={x["sha256"]:x["path"] for x in refs+deb}
assert (len(refs),len(deb),len(want))==(491,10,365)
def sha(p):
 with p.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()
for d in sorted(root.glob("input-*")):
 count=0
 for p in d.rglob("*"):
  if p.is_symlink() or not p.is_file() or p.name not in want: continue
  if sha(p)!=p.name: print("CORRUPT",d.name,p.name);continue
  if not (verified/p.name).exists():shutil.copyfile(p,verified/p.name)
  count+=1
 print("CACHE",d.name,count)
nodes=ast.parse((site/"pandoc-armhf.py").read_text()).body
snap=next(ast.literal_eval(n.value) for n in nodes if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=="snapshot_sources" for t in n.targets))
for x in deb:
 p=verified/x["sha256"]
 url=snap.get(x["path"],"https://deb.debian.org/debian/"+x["path"])
 if subprocess.run(["curl","-fsSL","--max-time","30",url,"-o",str(p)]).returncode or sha(p)!=x["sha256"]:p.unlink(missing_ok=True)
missing=[h for h in sorted(want) if not (verified/h).exists()]
for h in missing: print("MISSING",h,want[h])
a=root/"recovery.tar"
with tarfile.open(a,"w") as t:
 for p in sorted(verified.iterdir()):
  info=t.gettarinfo(str(p),p.name);info.mtime=0;info.uid=info.gid=0;info.uname=info.gname="";info.mode=0o600
  with p.open("rb") as f:t.addfile(info,f)
print("ARCHIVE",365-len(missing),len(missing),a.stat().st_size,sha(a))
clean=root/"clean"
clean.mkdir()
with tarfile.open(a) as t:t.extractall(clean,filter="data")
os.environ["TERMUX_PACKAGE_CACHE"]=str(clean)
count=0
with patch("subprocess.run",side_effect=AssertionError("blocked network")):
 for x in refs:
  if not (clean/x["sha256"]).exists():continue
  termux_fetch.download(x,root/"replay"/x["sha256"])
  count+=1
 sample=next(x for x in refs if (clean/x["sha256"]).exists())
 blob=clean/sample["sha256"];blob.unlink()
 for i in range(2):
  if i:blob.write_bytes(b"tampered")
  try:termux_fetch.download(sample,root/f"negative-{i}")
  except AssertionError:pass
  else:raise AssertionError("failed open")
print("OFFLINE",count,"Termux references",sum(sha(clean/x["sha256"])==x["sha256"] for x in deb if (clean/x["sha256"]).exists()),"Debian files; negatives passed")
if missing:sys.exit(1)
