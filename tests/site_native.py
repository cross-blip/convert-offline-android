"""Run deployed worker algorithms as compiled Android machine code on real Bionic ELF runtimes."""
import argparse, base64, gzip, hashlib, zlib, io, json, math, os, re, shutil, struct, subprocess, tempfile, wave, zipfile
from pathlib import Path
from PIL import Image

def packed(entries):
    stream=io.BytesIO()
    with zipfile.ZipFile(stream,'w') as z:
        for name,data in entries:z.writestr(name,data)
    return stream.getvalue()

def verify(condition,why):
    if not condition:raise AssertionError(why)

parser=argparse.ArgumentParser()
parser.add_argument("--lib",type=Path,required=True)
parser.add_argument("--runtime",type=Path,required=True)
parser.add_argument("--qemu",type=Path)
parser.add_argument("--assets",type=Path,required=True)
parser.add_argument("--only",default="")
args=parser.parse_args()
lib,rt,assets=map(Path.resolve,(args.lib,args.runtime,args.assets))
prefix=([str(args.qemu.resolve())] if args.qemu else [])+[str(rt / ("linker64" if (rt / "linker64").exists() else "linker"))]
env=dict(os.environ,LD_LIBRARY_PATH=f"{lib}:{rt}",TZ="UTC",LANG="C.UTF-8",RAYON_NUM_THREADS="2")
groups={name:g for g,names in json.loads((Path(__file__).resolve().parents[1]/"android/native/site/modules.json").read_text()).items() for name in names}
def job(handler,source,dest,names,data,options=None):
    with tempfile.TemporaryDirectory() as td:
        root=Path(td)
        for i,b in enumerate(data):(root/f"source-{i}").write_bytes(b)
        for f in assets.glob("stub-*"):os.symlink(f,root/("asset-"+f.name))
        if handler in ("turbowarp","vexFlow"):
            for pat in ("scaffolding*","addons-*","bravura-*","academico-*"):
                for f in assets.glob(pat):os.symlink(f,root/("asset-"+f.name))
            for f in assets.glob("font-*.ttf"):os.symlink(f,root/f.name)
        (root/"job.json").write_text(json.dumps({"handler":handler,"from":source,"to":dest,"files":[{"name":n} for n in names],"options":options or {}}))
        if handler=="flo":
            cmd=[str(lib/"libconvert_flo.so"),source,dest,str(root/"source-0"),str(root/"out-0")]
        elif handler=="css" and source=="scss":
            cmd=[str(lib/"libconvert_dartsass.so"),str(lib/"libsass_snapshot.so"),"--no-source-map","--stdin"]
            p=subprocess.run(prefix+cmd,input=data[0],capture_output=True,env=env,timeout=90)
            if p.returncode:raise RuntimeError(p.stderr.decode(errors="replace")[-400:])
            return [("input.css",p.stdout)]
        else:cmd=[str(lib/"libconvert_site.so"),groups[handler],str(root)]
        p=subprocess.run(prefix+cmd,timeout=300 if args.qemu else 90,env=env,capture_output=True)
        if p.returncode:raise RuntimeError((p.stderr+p.stdout).decode(errors="replace").split("ld.config.txt\"")[-1].strip()[:430] or str(p.returncode))
        if handler=="flo":return [("input."+dest,(root/"out-0").read_bytes())]
        names=json.loads((root/"results.json").read_text())
        return [(f["path"]+"/"+f["name"] if f["path"] else f["name"],(root/f"out-{i}").read_bytes()) for i,f in enumerate(names)]
def one(h,fr,to,data,name=None,opts=None):
    return job(h,fr,to,[name or "input."+fr],[data],opts)[0][1]
def png():
    image=Image.new("RGBA",(16,16))
    image.putdata([(255 if x<8 else 0,70 if y>8 else 0,32,255) for y in range(16) for x in range(16)])
    b=io.BytesIO();image.save(b,format="PNG");return b.getvalue()
image=png()
def raster(b):return Image.open(io.BytesIO(b)).convert("RGBA")
def sound():
    stream=io.BytesIO()
    with wave.open(stream,"wb") as f:
        f.setparams((1,2,22050,0,"NONE",""));f.writeframes(b"".join(struct.pack("<h",int(9000*math.sin(i*.08))) for i in range(2048)))
    return stream.getvalue()
audio=sound()
text="İstanbul ü\n"
raw=json.dumps({"city":"İstanbul","list":[True,7]}).encode()
checks=[]
def case(name,fn):
    if args.only and args.only not in name:return
    try:verify(fn() is not False,name);print("PASS",name,flush=True);checks.append((name,True))
    except Exception as e:print("FAIL",name,str(e).replace("\n"," ")[:550],flush=True);checks.append((name,False))
def goldsrc_bmp():
    sample = Image.new("RGBA", (16, 16), (0, 0, 255, 255))
    sample.putpixel((0, 0), (0, 0, 0, 0))
    with io.BytesIO() as encoded:
        sample.save(encoded, format="PNG")
        raw = one("goldsrcBmp", "png", "goldsrc-bmp", encoded.getvalue())
    bmp = Image.open(io.BytesIO(raw))
    assert bmp.size == (16, 16) and bmp.mode == "P"
    assert struct.unpack_from("<H", raw, 28)[0] == 8
    assert bmp.getpixel((0, 0)) == 255 and bmp.getpixel((1, 0)) != 255
    palette = bmp.getpalette()
    return palette[255 * 3:256 * 3] == [0, 0, 255] and bmp.convert("RGB").getpixel((1, 0)) == (0, 0, 254)

registry=Path(__file__).resolve().parents[1]/"android/native/java/NativeSiteIndex.java"
if 'module("goldsrcBmp",' in registry.read_text():
    case("GoldSrc BMP palette and transparency",goldsrc_bmp)
def xspf_links():
    playlist = b'<playlist xmlns="http://xspf.org/ns/0/" xml:base="https://example.invalid/"><trackList><track><location>track.ogg</location></track></trackList></playlist>'
    output = json.loads(one("xspf", "xspf", "jspf", playlist))
    return output["playlist"]["track"][0]["location"] == ["https://example.invalid/track.ogg"]

def openssh_to_ppk():
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / "test-key"
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(path)], check=True)
        public = base64.b64decode(path.with_suffix(".pub").read_bytes().split()[1])
        result = one("sshKey", "openssh", "ppk", path.read_bytes(), "test.key").splitlines()
    assert result[0] == b"PuTTY-User-Key-File-3: ssh-ed25519"
    assert result[1] == b"Encryption: none"
    assert result[3] == b"Public-Lines: 2"
    return base64.b64decode(result[4] + result[5]) == public and re.fullmatch(rb"Private-MAC: [a-f0-9]{64}", result[-1]) is not None

if 'module("xspf",' in registry.read_text():
    case("XSPF relative track URI", xspf_links)
if 'module("sshKey",' in registry.read_text():
    case("OpenSSH to PPK public identity", openssh_to_ppk)
for t in ["json5","jsonc","yaml","toml","ini"]:
    simple=b'{"city":"Istanbul"}'
    case("config "+t,lambda t=t:json.loads(one("config",t,"json",one("config","json",t,simple)))==json.loads(simple))
for h,mid in [("bson","bson"),("toon","toon"),("minecraftLang","minecraft-lang")]:
    val=raw if h!="minecraftLang" else b'{"entry":"text"}'
    case(h,lambda h=h,mid=mid,v=val:json.loads(one(h,mid,"json",one(h,"json",mid,v)))==json.loads(v))
for form in ["csv","tsv","yaml","jsonl","xml"]:
    val=b'[{"city":"Istanbul","type":"urban"}]' if form!="xml" else b'{"root":{"city":"Istanbul"}}'
    case("fromJson / toJson "+form,lambda form=form,v=val:b"Istanbul" in one("toJson",form,"json",one("fromJson","json",form,v)))
case("infiniteCraft",lambda:[v["text"] for v in json.loads(gzip.decompress(one("infiniteCraft","text","ic",b"Istanbul\nSeoul")))["items"]]==["Istanbul","Seoul"])
case("chessjs",lambda:b"rnbqkbnr" in one("chessjs","pgn","fen",b"1. e4 e5 2. Nf3 *"))
def har_archive():
    fixture=json.dumps({"log":{"entries":[{"request":{"url":"https://example.org/folder/hello.txt"},"response":{"content":{"text":text,"mimeType":"text/plain"}}}]}}).encode()
    output=one("har","har","zip",fixture)
    with zipfile.ZipFile(io.BytesIO(output)) as archive:
        return archive.read("example.org/folder/hello.txt")==text.encode()
case("har → zip",har_archive)
for h,ext in [("brarchive","brarchive"),("lzh","lzh"),("wad","wad")]:
    def archive(h=h,ext=ext):
        source=packed([("one.txt",b"one"),("two.txt",b"two")])
        result=one(h,"zip",ext,source)
        reopened=one(h,ext,"zip",result)
        with zipfile.ZipFile(io.BytesIO(reopened)) as contents:
            return {contents.read(name) for name in contents.namelist() if not name.endswith(".wadmeta.json")}=={b"one",b"two"}
    case(h,archive)
for h,fr,to in [("cbzRename","cbz","zip"),("cbtRename","cbt","tar"),("cbrRename","cbr","rar"),("cb7Rename","cb7","7z")]:
    case(h,lambda h=h,fr=fr,to=to:one(h,fr,to,b"verbatim")==b"verbatim")
for fr,to in [("gmd2","gmd"),("gdlvl","gmd")]:
    case("gdlvl "+fr,lambda fr=fr,to=to:one("gdlvl",fr,to,one("gdlvl","gmd",fr,b"<k>level</k>"))==b"<k>level</k>")
for k,filename in [("kra","mergedimage.png"),("kra","preview.png"),("krz","preview.png")]:
    case(k+" "+filename,lambda k=k,filename=filename:one(k,k,"png",packed([(filename,image)]))==image)
case("qoaFu",lambda:one("qoaFu","qoa","wav",one("qoaFu","wav","qoa",audio))[:4]==b"RIFF")
case("flo",lambda:one("flo","flo","wav",one("flo","wav","flo",audio))[:4]==b"RIFF")
for f in ("s16le","f32le","u8","s24be"):
    case("wavebreak "+f,lambda f=f:one("wavebreak",f,"wav",bytes(240))[:4]==b"RIFF")
case("midiCodec",lambda:one("midiCodec","rtttl","mid",b"song:d=4,o=5,b=120:c,d,e")[:4]==b"MThd")
for h,fmt in [("qoiFu","qoi"),("rgba","rgba"),("ota","ota"),("icns","icns"),("mcMap","mcmap")]:
    def rt_image(h=h,fmt=fmt):
        before=raster(image);data=one(h,"png",fmt,image);after=raster(one(h,fmt,"png",data))
        return before.tobytes()==after.tobytes() if h=="qoiFu" else after.width>0 and after.height>0
    case(h+" raster",rt_image)
case("svgTrace",lambda:b"<svg" in one("svgTrace","png","svg",image,opts={"colors":4}))
case("cybergrind",lambda:len(one("cybergrind","png","cgp",image).splitlines())>=16)
case("imageToIcs",lambda:b"BEGIN:VCALENDAR" in one("imageToIcs","png","ics",image,opts={"start":"2026-12-03"}))
case("htmlEmbed",lambda:b"data:image/png;base64," in one("htmlEmbed","png","html",image))
case("canvasToBlob PNG JPEG",lambda:raster(one("canvasToBlob","png","jpeg",image)).size==(16,16))
case("bunburrows",lambda:raster(one("bunburrows","bunlevel","png",b",".join([b"T"]*135))).size==(75,45))
case("opusMagnumTTM",lambda:len(one("opusMagnumTTM","txt","molecule",b"AB"))>0)
case("vectorDrawable",lambda:b"pathData" in one("vectorDrawable","svg","vectordrawable",b'<svg xmlns="http://www.w3.org/2000/svg" width="8" height="8"><path fill="#f00" d="M0 0L5 0L0 5Z"/></svg>'))
case("pyTurtle",lambda:b"turtle" in one("pyTurtle","svg","py",b'<svg xmlns="http://www.w3.org/2000/svg" width="8" height="8"><path fill="#f00" d="M0 0L5 0L0 5Z"/></svg>'))
def wrapper():
    exe=one("batToExe","bat","exe",b"echo test")
    wrapper=one("exeToBat","exe","bat",exe)
    return exe.startswith(b"MZ") and base64.b64encode(exe)[:64] in wrapper
case("batToExe / exeToBat",wrapper)
case("shToElf",lambda:one("shToElf","sh","elf",b"echo hi")[:4]==b"\x7fELF")
case("htmlToExe",lambda:one("htmlToExe","html","exe",b"<b>Hi</b>")[:2]==b"MZ")
case("css LESS",lambda:b"#123456" in one("css","less","css",b"@color: #123456; p { color: @color; }"))
case("css SCSS",lambda:b"#123456" in one("css","scss","css",b"$color: #123456; p { color: $color; }"))
score=b'<score-partwise version="3.1"><part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list><part id="P1"><measure number="1"><attributes><divisions>1</divisions><time><beats>4</beats><beat-type>4</beat-type></time><clef><sign>G</sign><line>2</line></clef></attributes><note><pitch><step>C</step><octave>4</octave></pitch><duration>1</duration><type>quarter</type></note></measure></part></score-partwise>'
case("vexFlow MIDI",lambda:one("vexFlow","musicxml","mid",score)[:4]==b"MThd")
case("vexFlow HTML",lambda:b"data:image/png;base64," in one("vexFlow","musicxml","html",score))
project=packed([("project.json",json.dumps({"targets":[{"isStage":True,"name":"Stage","variables":{},"lists":{},"broadcasts":{},"blocks":{},"comments":{},"currentCostume":0,"costumes":[],"sounds":[],"volume":100,"layerOrder":0,"tempo":60}],"monitors":[],"extensions":[],"meta":{"semver":"3.0.0","vm":"test","agent":"reference"}}))])
def scratch():
    html=one("turbowarp","sb3","html",project)
    unpacked=one("turbowarp","html","sb3",html)
    return "project.json" in zipfile.ZipFile(io.BytesIO(unpacked)).namelist()
case("turbowarp round trip",scratch)
def cursor():
    head=b"Xcur"+struct.pack("<III",16,0x10000,1)+struct.pack("<III",0xfffd0002,16,28)
    chunk=struct.pack("<IIIIIIIII",36,0xfffd0002,16,1,2,2,0,0,0)+bytes([30,20,10,255])*4
    return raster(one("xcursor","xcur","png",head+chunk)).getpixel((0,0))==(10,20,30,255)
case("X11 cursor",cursor)
def vtf():
    header=bytearray(64);header[:4]=b"VTF\0";struct.pack_into("<IIIHH",header,4,7,1,64,2,2)
    struct.pack_into("<H",header,24,1);header[56]=1;struct.pack_into("<i",header,57,-1)
    result=raster(one("vtf","vtf","png",bytes(header)+bytes([10,20,30,255])*4))
    return result.size==(2,2) and result.getpixel((0,0))==(10,20,30,255)
case("Valve Texture Format",vtf)
def piskel():
    layer=json.dumps({"frameCount":1,"opacity":1,"chunks":[{"base64PNG":"data:image/png;base64,"+base64.b64encode(image).decode()}]})
    data=json.dumps({"modelVersion":2,"piskel":{"width":16,"height":16,"layers":[layer]}}).encode()
    png=one("piskel","piskel","png",data)
    frames=zipfile.ZipFile(io.BytesIO(one("piskel","piskel","zip",data)))
    return raster(png).size==(16,16) and len(frames.namelist())==1 and raster(frames.read(frames.namelist()[0])).size==(16,16)
case("Piskel spritesheet and frames",piskel)
def ani():
    cur=struct.pack("<HHH",0,2,1)+struct.pack("<BBBBHHII",16,16,0,0,0,0,len(image),22)+image
    encoded=one("curani","cur","ani",cur)
    return encoded[:4]==b"RIFF" and one("curani","ani","cur",encoded)==cur
case("Windows animated cursor",ani)
case("Opus Magnum image to molecule",lambda:len(one("opusMagnumITM","png","molecule",image))>8)
def molecule():
    m=one("opusMagnumTTM","txt","molecule",b"Hi")
    return b"<svg" in one("opusMagnumMain","molecule","svg",m)
case("Opus Magnum molecule drawing",molecule)
def aperture():
    bmp=io.BytesIO();raster(image).convert("RGB").save(bmp,format="BMP")
    apf=one("aperturePicture","bmp","apf",bmp.getvalue())
    return apf.startswith(b"APERTURE IMAGE FORMAT") and raster(one("aperturePicture","apf","bmp",apf)).width>0
case("Aperture Picture ASCII/BMP",aperture)
def textenc():
    string="İzmir 🌍"
    for typ in ["utf8WB","utf16le","utf16be","utf32le","utf32be"]:
        raw=one("textEncoding","txt",typ,string.encode())
        restored=one("textEncoding",typ if typ!="utf8WB" else "txt","txt",raw)
        if restored.decode("utf-8-sig")!=string:return False
    return True
case("Unicode code points and BOM",textenc)
case("PDFKit text with page settings",lambda:one("textToPdf","text","pdf",b"Native PDF text with settings",opts={"fontSize":16,"margin":45,"pageSize":"A5"}).startswith(b"%PDF"))
case("Meyda audio spectrogram",lambda:raster(one("meyda","audio","image",audio)).height==1024)
def meyda_image_audio():
    source = Image.new("RGBA", (1, 16))
    source.putpixel((0, 7), (255, 255, 128, 255))
    with io.BytesIO() as encoded:
        source.save(encoded, format="PNG")
        wav = one("meyda", "image", "audio", encoded.getvalue())
    assert wav[:4] == b"RIFF" and wav[8:12] == b"WAVE"
    chunks = {}
    cursor = 12
    while cursor + 8 <= len(wav):
        name, length = struct.unpack_from("<4sI", wav, cursor)
        cursor += 8
        chunks[name] = wav[cursor:cursor+length]
        cursor += length + length % 2
    assert struct.unpack_from("<HHI", chunks[b"fmt "]) == (3, 1, 34000)
    pcm = chunks[b"data"]
    assert len(pcm) == (64 * 1024 + 2048) * 4
    samples = [sample for (sample,) in struct.iter_unpack("<f", pcm)]
    return all(map(math.isfinite, samples)) and 0.99 <= max(map(abs, samples)) <= 1.0001

case("Meyda image as normalized float audio", meyda_image_audio)
case("RPG Maker MV picture",lambda:one("rpgmvp","rpgmvp","png",bytes.fromhex("5250474d560000000003010000000000")+image)==image)
case("Named binary tags",lambda:b"Merhaba" in one("nbt","nbt","snbt",one("nbt","snbt","nbt",b'{city:"Merhaba",score:42}')))
def blockbench():
    obj=json.dumps({"meta":{"format_version":"4.10","model_format":"free"},"elements":[{"name":"Cube","from":[0,0,0],"to":[1,1,1],"uuid":"test","faces":{"north":{"uv":[0,0,1,1]}}}],"outliner":["test"]}).encode()
    data=one("bbmodel","bbmodel","obj",obj)
    return b"v " in data and b"f " in data
case("Blockbench to Wavefront OBJ",blockbench)
def epub():
    mime=b"application/epub+zip"
    container=b'<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>'
    book=b'<package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata/><manifest><item id="ch" href="chapter.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="ch"/></spine></package>'
    return b"Merhaba" in one("epub","epub","html",packed([("mimetype",mime),("META-INF/container.xml",container),("book.opf",book),("chapter.xhtml",b'<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Merhaba</p></body></html>')]))
case("EPUB chapter extraction",epub)
def font():
    ttf=(assets/"font-Academico.ttf").read_bytes()
    converted=one("font","ttf","otf",ttf)
    return converted.startswith(b"OTTO") and b"<font" in one("font","otf","svg",converted)
case("OpenType outlines and SVG font",font)
def threejs():
    mesh=b"v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n"
    png=one("threejs","obj","png",mesh,opts={"width":80,"height":80})
    rendered=raster(png)
    ply=one("threejs","obj","ply",mesh)
    return rendered.size==(80,80) and len(set(rendered.getdata()))>1 and ply.startswith(b"ply")
case("Three.js OBJ preview and binary PLY",threejs)
def replay():
    def string(v):
        raw=v.encode()
        return struct.pack("<i",len(raw))+raw
    data=struct.pack("<iBB",0x442d3d69,1,0)+b"".join(string(v) for v in ["1","1","0","id","Test","pc","head","hmd","pad","hash","Song","Mapper","Easy"])
    data+=struct.pack("<i",0)+b"".join(string(v) for v in ["Standard","Default",""])+struct.pack("<fBffff",1.,0,1.6,0.,0.,1.)
    data+=struct.pack("<Bifi",1,1,0.,30)
    for xyz in [(0.,1.5,0.),(-.25,1.3,0.),(.25,1.3,0.)]:data+=struct.pack("<7f",*xyz,0.,0.,0.,1.)
    data+=b"".join(struct.pack("<Bi",tag,0) for tag in (2,3,4,5))
    img=raster(one("bsor","bsor","png",data,opts={"width":96,"height":64}))
    return img.size==(96,64) and len(set(img.getdata()))>1
case("Beat Saber replay to painted video frame",replay)
def schematic():
    data=one("nbt","snbt","nbt",b'{Width:1s,Height:1s,Length:1s,Blocks:[B;1b],Data:[B;0b]}')
    out=one("mcSchematic","schematic","schem",data)
    return b"Blocks" in one("nbt","nbt","snbt",gzip.decompress(out))
case("Minecraft schematic block data",schematic)
def office():
    sample=packed([("[Content_Types].xml",b'<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>'),("_rels/.rels",b'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>'),("word/document.xml",b'<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Merhaba</w:t></w:r></w:p></w:body></w:document>')])
    with zipfile.ZipFile(io.BytesIO(sample)) as z:
        entries=[(name,z.read(name)) for name in z.namelist()]
    entries.append(("word/_rels/document.xml.rels",b'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"/>'))
    return b"Merhaba" in one("envelope","docx","html",packed(entries))
case("Envelope Office to HTML",office)
def epub_resources():
    container=b'<container><rootfiles><rootfile full-path="book/package.opf"/></rootfiles></container>'
    opf=b'<package><manifest><item id="two" href="chap/two.xhtml" media-type="application/xhtml+xml"/><item id="one" href="one.xhtml" media-type="application/xhtml+xml"/><item id="png" href="art/img.png" media-type="image/png"/></manifest><spine><itemref idref="one"/><itemref idref="two"/></spine></package>'
    entries=[("META-INF/container.xml",container),("book/package.opf",opf),("book/one.xhtml",b'<html><head><link rel="stylesheet" href="art/style.css"/></head><body><a href="chap/two.xhtml#see">First</a></body></html>'),("book/chap/two.xhtml",b'<html><body><p id="see">Second</p><img src="../art/img.png"/></body></html>'),("book/art/style.css",b'p{background-image:url(img.png)}'),("book/art/img.png",image)]
    html=one("epub","epub","html",packed(entries));return html.index(b"First")<html.index(b"Second") and b'href="#chapter-2-see"' in html and html.count(b'data:image/png;base64,')>=2
case("EPUB chapter order, link, embedded CSS and images",epub_resources)
print("TOTAL",sum(ok for _,ok in checks),"/",len(checks),flush=True)
raise SystemExit(0 if all(ok for _,ok in checks) else 1)
