"""Audit the Android input/output registry against a specific deployed site catalog."""
import argparse
import csv
import hashlib
import json
import re
import sys
from pathlib import Path

parser=argparse.ArgumentParser()
parser.add_argument("catalog",type=Path)
args=parser.parse_args()
java=Path(__file__).resolve().parents[1]/"android/native/java"
registry=(java/"NativeSiteIndex.java").read_text()
enums={key:(handler,codec) for key,handler,codec in re.findall(
    r'^    (SITE_\w+)\("site", "([^"/]+)/([^"]+)"',(java/"NativeFormat.java").read_text(),re.M)}
quoted=r'("(?:\\.|[^"\\])*")'
installed={}
for line in registry.splitlines():
    match=re.fullmatch(r'\s*module\('+quoted+', '+quoted+', '+quoted+r'\);',line)
    if match:
        name,group,records=map(json.loads,match.groups())
        rows=[row.split("\t") for row in records.splitlines()]
        if any(len(fields)!=4 for fields in rows):raise ValueError(name)
        installed[name]={"group":group,"read":{(row[2],row[1]) for row in rows},"write":set()}
    target=re.fullmatch(r'\s*target\(NativeFormat\.(SITE_\w+), '+quoted+', '+quoted+r'\);',line)
    if target:
        enum,format_id,_=target.groups()
        name,codec=enums[enum]
        installed[name]["write"].add((json.loads(format_id),codec))

evidence={
    "FFmpeg":"Yerel FFmpeg, çevrimdışı RTP kayıtları ve SAP/SDP oturumları. SDP/SAP ile medya dönüşümü için RTP kaydı birlikte seçilir.",
    "ImageMagick":"Yerel ImageMagick. Tek kare, çok kare ve biçime özgü yazıcılar dosyayla sınanır.",
    "threejs":"Sitenin model yükleyici ve dışa aktarıcıları; yerel yazılım çizimi ve Assimp yedeği.",
    "xcf":"GIMP katmanları adlarıyla ayrı PNG dosyalarına yazılır. Yerel ImageMagick ve sitenin katman okuyucusu kullanılır.",
    "meyda":"Ses ve spektrogram arasında dönüşüm. Görselden ses üretiminde özgün algoritmanın frekans ve faz toplamı yerel makine koduyla çalışır.",
    "pptxRenderer":"Sitenin slayt ayrıştırıcısı; grafik ve şekillerin yerel PDF çizimi.",
    "htmlToSvg":"Yerel HTML/CSS yerleşimi MuPDF ile yapılır; tarayıcıya özgü CSS sonucu değişebilir.",
    "pdfjs":"Sayfalar Android için derlenmiş MuPDF ile çizilir.",
    "mediabunny":"Ses ve video Android FFmpeg ile kodlanır; seçeneklerin kullanılabilirliği kapsayıcı ve kodeğe bağlıdır.",
    "sevenZip":"Yerel 7-Zip. Normal dosya içerikleri, arşiv biçimleri arası dönüşüm ve çoklu dosya paketleme.",
    "wasiRunner":"WASI programının standart çıktısı cihazda alınır.",
    "clang":"C ve C++ için on hedefin derleyicisi, bağlayıcısı, başlıkları ve kütüphaneleri.",
    "gopherJs":"Yerel GopherJS ve gömülü Go standart kütüphanesi.",
    "epub":"Okuma sırasını, bölüm bağlantılarını, görselleri ve CSS kaynaklarını bir HTML dosyasında toplar.",
    "css":"Sitenin Less işleyicisi ve yerel Dart Sass.",
    "bsor":"Beat Saber tekrarından kareleri çizmek için sitenin zaman çizelgesi ve yerel 3B çizici kullanılır.",
    "sppd":"Portal 2 tekrar ayrıştırıcısı ve yerel 3B çizici. Farklı oyun sürümleri ayrıca sınanmalıdır.",
}
data=args.catalog.read_bytes()
catalog=json.loads(data)
writer=csv.writer(sys.stdout,lineterminator="\n")
writer.writerow(("Modül","Android uygulaması","Sitedeki girdi sayısı","Android girdi sayısı",
    "Sitedeki çıktı sayısı","Android çıktı sayısı","Sitedeki girdi kimlikleri","Sitedeki çıktı kimlikleri",
    "Android'de eksik girdiler","Android'de eksik çıktılar","Çıktı ayarları","Açıklama"))
global_reference={f["format"] for h in catalog for f in h["supportedFormats"]}
global_source=set()
global_android=set()
model_names={h["name"] for h in catalog}
incomplete = []
for handler in catalog:
    name=handler["name"]
    formats=handler["supportedFormats"]
    mapped=installed.get(name,{"read":set(),"write":set(),"group":""})
    inputs={(f["format"],f["internal"]) for f in formats if f["from"]}
    outputs={(f["format"],f["internal"]) for f in formats if f["to"]}
    global_source.update(x[0] for x in inputs|outputs)
    global_android.update(x[0] for x in mapped["read"]|mapped["write"])
    def ids(pairs):return " | ".join(sorted({key for key,_ in pairs}))
    def missing(pairs):return " | ".join(sorted(key if key==codec else key+" ("+codec+")" for key,codec in pairs))
    if inputs - mapped["read"] or outputs - mapped["write"]:
        incomplete.append(name)
    group=mapped["group"]
    implementation="Yerel motor ve sitenin işleyicisi" if name in {"xcf","meyda","css","font"} else "Yerel motor" if group=="tools" else "Makine koduna derlenen işleyici" if group else "Eksik"
    writer.writerow((name,implementation,
        len(inputs),len(inputs&mapped["read"]),len(outputs),len(outputs&mapped["write"]),
        ids(inputs),ids(outputs),missing(inputs-mapped["read"]),missing(outputs-mapped["write"]),
        " | ".join(sorted({k for f in formats if f["to"] for k in f.get("options",{})})),
        evidence.get(name,"Kayıt sayısı, her girdi ve ayar birleşiminin sınandığını göstermez.")))
print(f"{len(model_names&installed.keys())}/{len(model_names)} modül; "
      f"{len(global_source&global_android)}/{len(global_source)} yönü açık biçim kimliği ({len(global_reference)} toplam); "
      f"SHA-256 {hashlib.sha256(data).hexdigest()}",file=sys.stderr)
if model_names!=installed.keys():raise SystemExit("Reference and Android module sets differ")

if incomplete:
    raise SystemExit("Native input/output coverage differs for: " + ", ".join(incomplete))
