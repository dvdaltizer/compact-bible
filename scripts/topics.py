"""Makes tool/src/main/assets/topics.txt from OpenBible.info's topical Bible.

Download https://a.openbible.info/data/topic-scores.zip (CC BY 4.0, www.openbible.info/topics), unzip it, then:

    python3 -I scripts/topics.py path/to/topic-scores.txt tool/src/main/assets/topics.txt

Each line of the output is a topic, a tab, and its passages, best first, as BOOK.chapter.verse[-end]:score with USFM
book codes. A passage running into another chapter keeps only its first chapter's part. At most 20 passages a topic.
"""
import collections
import sys

OSIS = ("Gen Exod Lev Num Deut Josh Judg Ruth 1Sam 2Sam 1Kgs 2Kgs 1Chr 2Chr Ezra Neh Esth Job Ps Prov Eccl Song Isa "
        "Jer Lam Ezek Dan Hos Joel Amos Obad Jonah Mic Nah Hab Zeph Hag Zech Mal Matt Mark Luke John Acts Rom 1Cor 2Cor "
        "Gal Eph Phil Col 1Thess 2Thess 1Tim 2Tim Titus Phlm Heb Jas 1Pet 2Pet 1John 2John 3John Jude Rev").split()
USFM = ("GEN EXO LEV NUM DEU JOS JDG RUT 1SA 2SA 1KI 2KI 1CH 2CH EZR NEH EST JOB PSA PRO ECC SNG ISA JER LAM EZK DAN "
        "HOS JOL AMO OBA JON MIC NAM HAB ZEP HAG ZEC MAL MAT MRK LUK JHN ACT ROM 1CO 2CO GAL EPH PHP COL 1TH 2TH 1TI "
        "2TI TIT PHM HEB JAS 1PE 2PE 1JN 2JN 3JN JUD REV").split()
BOOK = dict(zip(OSIS, USFM))
MOST = 20


def passage(osis):
    first, _, last = osis.partition("-")
    b, c, v = first.split(".")
    out = f"{BOOK[b]}.{int(c)}.{int(v)}"
    if last:
        b2, c2, v2 = last.split(".")
        if b2 == b and c2 == c and int(v2) > int(v):
            out += f"-{int(v2)}"
    return out


def main(src, dst):
    topics = collections.defaultdict(dict)
    skipped = 0
    with open(src, encoding="utf-8") as f:
        next(f)
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            name = " ".join(parts[0].lower().split())
            try:
                p, score = passage(parts[1]), int(parts[2])
            except (KeyError, ValueError):
                skipped += 1
                continue
            if name and score > 0:
                have = topics[name]
                have[p] = max(score, have.get(p, 0))
    with open(dst, "w", encoding="utf-8") as out:
        out.write("# OpenBible.info topical Bible, www.openbible.info/topics, CC BY 4.0. Made by scripts/topics.py.\n")
        for name in sorted(topics):
            best = sorted(topics[name].items(), key=lambda kv: (-kv[1], kv[0]))[:MOST]
            out.write(name + "\t" + " ".join(f"{p}:{s}" for p, s in best) + "\n")
    print(len(topics), "topics,", skipped, "passages skipped")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
