# -*- coding: utf-8 -*-
"""Builds SlideShowPro-Lite.zip and the single-file SlideShowPro-Lite-Windows.exe."""
import os
import shutil
import struct
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(ROOT)
APP = os.path.join(ROOT, "SlideShowProLite")
SLIDES = os.path.join(APP, "slides")
DECK = os.path.join(REPO, "android-app", "app", "src", "main", "assets", "deck")
LAUNCHER = os.path.join(ROOT, "launcher-lite.exe")
ZIP_OUT = os.path.join(ROOT, "SlideShowPro-Lite.zip")
EXE_OUT = os.path.join(ROOT, "SlideShowPro-Lite-Windows.exe")


def main():
    if os.path.isdir(SLIDES):
        shutil.rmtree(SLIDES)
    os.makedirs(SLIDES, exist_ok=True)
    n = 0
    for i in range(4):
        part = os.path.join(DECK, f"slides_{i:02d}.zip")
        with zipfile.ZipFile(part) as z:
            for name in z.namelist():
                if name.lower().endswith(".png"):
                    with z.open(name) as src, open(os.path.join(SLIDES, os.path.basename(name)), "wb") as dst:
                        shutil.copyfileobj(src, dst)
                    n += 1
    shutil.copyfile(os.path.join(DECK, "deck.json"), os.path.join(APP, "deck.json"))
    print(f"Slides unpacked: {n}")

    if os.path.exists(ZIP_OUT):
        os.remove(ZIP_OUT)
    with zipfile.ZipFile(ZIP_OUT, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for dp, dn, fn in os.walk(APP):
            dn[:] = [d for d in dn if d != "__pycache__"]
            for f in sorted(fn):
                fp = os.path.join(dp, f)
                arc = os.path.relpath(fp, ROOT).replace(os.sep, "/")
                z.write(fp, arc)
    zip_size = os.path.getsize(ZIP_OUT)
    print(f"ZIP: {zip_size} bytes ({zip_size / 1e6:.2f} MB)")

    with open(LAUNCHER, "rb") as f:
        stub = f.read()
    offset = len(stub)
    with open(EXE_OUT, "wb") as f:
        f.write(stub)
        with open(ZIP_OUT, "rb") as zf:
            shutil.copyfileobj(zf, f)
        f.write(b"SSPRO1EX" + struct.pack("<q", offset))
    total = os.path.getsize(EXE_OUT)
    print(f"EXE: {total} bytes ({total / 1e6:.2f} MB)")
    if total > 100 * 1024 * 1024:
        raise SystemExit("ERROR: Lite EXE exceeds 100 MiB")
    if n != 104:
        raise SystemExit(f"ERROR: expected 104 slides, got {n}")


if __name__ == "__main__":
    main()
