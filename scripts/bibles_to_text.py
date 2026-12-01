#!/usr/bin/env python3
"""Puts the Bibles that come with CompactBible into tool/src/main/assets/bibles as plain-text books.

    python3 -I scripts/bibles_to_text.py <folder holding engbsb.zip, eng-kjv2006.zip and engwebp.zip>

The zips are eBible.org's USFM downloads (public domain; built by the Kompakt app's scripts/prepare_assets.py, or
fetched from https://ebible.org/Scriptures/<id>_usfm.zip). Light's builder takes only some file types from assets,
and .zip isn't one, so each book goes in as its own .txt file (USFM is text), with Strong's numbers taken out (they
aren't shown, and they double a book's size). contents.txt lists the books; copr.html is eBible.org's licence page.
"""
import os, re, shutil, sys, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "tool/src/main/assets/bibles")
BUNDLED = ["engbsb", "eng-kjv2006", "engwebp"]
# The same pattern the tool uses on downloaded books (Bibles.STRONGS): "word|strong=\"G1234\"\w*" keeps "word\w*".
STRONGS = re.compile(r'\|[^\\|\n]*?(\\\+?w\*)')

def main(src):
    for tid in BUNDLED:
        z = zipfile.ZipFile(os.path.join(src, tid + ".zip"))
        dest = os.path.join(OUT, tid)
        shutil.rmtree(dest, ignore_errors=True)
        os.makedirs(dest)
        books = []
        for info in z.infolist():
            name = info.filename.rsplit("/", 1)[-1]
            if info.is_dir():
                continue
            if name.lower().endswith((".usfm", ".sfm")):
                text = STRONGS.sub(r"\1", z.read(info).decode("utf-8"))
                open(os.path.join(dest, name + ".txt"), "w", encoding="utf-8", newline="").write(text)
                books.append(name)
            elif name == "copr.htm":
                open(os.path.join(dest, "copr.html"), "wb").write(z.read(info))
        books.sort()
        open(os.path.join(dest, "contents.txt"), "w", encoding="utf-8").write("\n".join(books) + "\n")
        size = sum(os.path.getsize(os.path.join(dest, f)) for f in os.listdir(dest))
        print(f"{tid}: {len(books)} books, {size / 1e6:.1f} MB")

if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "/Volumes/U35 Bolt+/Claude/Kompakt Bible/app/src/main/assets/bibles")
