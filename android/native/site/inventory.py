"""Capture the codecs and formats of the native engine used for the canonical build."""
import argparse
import json
from pathlib import Path
import re
parser=argparse.ArgumentParser()
parser.add_argument("directory",type=Path)
parser.add_argument("output",type=Path)
args=parser.parse_args()
lines=(args.directory/"ffmpeg-formats.txt").read_text().splitlines()
read=set();write=set();enc=set()
for line in lines:
    m=re.match(r"^ ([D ])([E ])[d ] +([^\s]+)\s+",line)
    if m:
        if m[1]=="D":read.update(m[3].split(","))
        if m[2]=="E":write.update(m[3].split(","))
for line in (args.directory/"ffmpeg-encoders.txt").read_text().splitlines():
    m=re.match(r"^ [VAS][A-Z.]{5}\s+([\w-]+)\s",line)
    if m:enc.add(m[1])
ir=set();iw=set()
for line in (args.directory/"magick-formats.txt").read_text().splitlines():
    m=re.match(r"^\s*(\S+?)\s*\*?\s+([r-])([w-])[+-]\s+",line)
    if m:
        fmt=m[1].rstrip("*")
        if m[2]=="r":ir.add(fmt)
        if m[3]=="w":iw.add(fmt)
result={"FFmpeg":{"from":sorted(read),"to":sorted(write),"encoders":sorted(enc)},"ImageMagick":{"from":sorted(ir),"to":sorted(iw)}}
args.output.write_text(json.dumps(result,indent=2)+"\n")
