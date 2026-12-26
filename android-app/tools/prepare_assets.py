# -*- coding: utf-8 -*-
"""Prepare Android assets from the existing SlideShow Pro presentation cache.

Packs the 104 pre-rendered slide PNGs into small slides_00.zip ... slides_03.zip
parts (each well below GitHub's 25 MB per-file web upload limit) and extracts
speaker notes from the PPTX ZIP XML (read-only). Does NOT launch the desktop
program or build an APK.
"""
import glob
import json
import os
import re
import shutil
import zipfile

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WORKSPACE = os.path.dirname(BASE)
SRC_CACHE = os.path.join(WORKSPACE, 'SlideShowPro', 'cache', 'slides')
SRC_PPTX = os.path.join(WORKSPACE, 'Города России.pptx')
OUT = os.path.join(BASE, 'app', 'src', 'main', 'assets', 'deck')
SLIDES_PER_PART = 26


def main():
    os.makedirs(OUT, exist_ok=True)
    old_dir = os.path.join(OUT, 'slides')
    if os.path.isdir(old_dir):
        shutil.rmtree(old_dir)
    for old in glob.glob(os.path.join(OUT, 'slides*.zip')):
        os.remove(old)

    pngs = sorted(glob.glob(os.path.join(SRC_CACHE, '*', 'slide_*.png')))
    if not pngs:
        raise SystemExit('No cached slides found in ' + SRC_CACHE)
    count = len(pngs)

    parts = []
    part_bytes = []
    for start in range(0, count, SLIDES_PER_PART):
        name = 'slides_%02d.zip' % (start // SLIDES_PER_PART)
        path = os.path.join(OUT, name)
        with zipfile.ZipFile(path, 'w', compression=zipfile.ZIP_STORED) as z:
            for i in range(start, min(start + SLIDES_PER_PART, count)):
                z.write(pngs[i], 'slide_%04d.png' % i)
        parts.append(name)
        part_bytes.append(os.path.getsize(path))

    notes = [''] * count
    titles = [''] * count
    with zipfile.ZipFile(SRC_PPTX) as z:
        for n in range(1, count + 1):
            rels_path = 'ppt/slides/_rels/slide%d.xml.rels' % n
            if rels_path not in z.namelist():
                continue
            rels = z.read(rels_path).decode('utf-8', 'replace')
            m = re.search(r'Target="\.\./(notesSlides/notesSlide\d+\.xml)"', rels)
            if not m:
                continue
            xml = z.read('ppt/' + m.group(1)).decode('utf-8', 'replace')
            paras = []
            for para in re.findall(r'<a:p>(.*?)</a:p>', xml, re.S):
                text = ''.join(re.findall(r'<a:t>(.*?)</a:t>', para, re.S)).strip()
                if text and not re.fullmatch(r'\d+', text):
                    paras.append(text)
            idx = n - 1
            if idx < count:
                notes[idx] = '\n'.join(paras)
                titles[idx] = (paras[0][:70] if paras else 'Слайд %d' % n)

    manifest = {
        'name': 'Города России',
        'count': count,
        'parts': parts,
        'partBytes': part_bytes,
        'titles': titles,
        'notes': notes,
    }
    with open(os.path.join(OUT, 'deck.json'), 'w', encoding='utf-8') as f:
        json.dump(manifest, f, ensure_ascii=False, indent=1)
    print('Prepared %d slides in %d zip parts (max %.1f MB) + notes in deck.json'
          % (count, len(parts), max(part_bytes) / 1048576.0))


if __name__ == '__main__':
    main()
