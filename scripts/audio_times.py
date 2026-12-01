#!/usr/bin/env python3
"""Measures where every verse starts in the Berean Standard Bible recording, from the sound itself, and writes the two
files the reader follows the reading with:

    tool/src/main/assets/bsb_audio_times.txt   KEY<TAB>verse:seconds ...         where each verse's first sound is
    tool/src/main/assets/bsb_audio_seeks.txt   KEY<TAB>verse:jumpMs:aheadMs ...  how to jump to it (see "The jumps")

    python3 -I scripts/audio_times.py AUDIO_DIR [--check]

AUDIO_DIR holds the 1,189 chapter recordings (read by Bob Hays, public domain, about 3.9 GB), fetched from
https://openbible.com/audio/hays/BSB_01_Gen_001_H.mp3 to BSB_66_Rev_022_H.mp3, and beside each one what whisper.cpp
heard in it, <name>.mp3.json, made with

    whisper-cli -m ggml-small.en.bin -nfa -dtw small.en -ojf -np -f <name>.mp3

(-dtw gives every word its own time and needs -nfa). Whisper 1.9.5 skipped the opening of Romans 5, 10 and 12, which
were heard again with -ot 2000, and a verse of Acts 11, heard again with -mc 0. It needs ffmpeg and numpy. --check
writes nothing and says whether the files in place are what it would write.

The times. The words heard are matched to the chapter's words in the BSB, verse by verse, and a verse starts where
its first word is heard: at the end of the reader's pause before it where there is one (the quiet ends at his breath,
up to a quarter of a second before the word), otherwise 0.17 s before whisper's time for the word, which runs that
far behind the sound. Verse 1 starts after the spoken title ("Genesis 1") and after a psalm's spoken heading; the 16
verses the BSB leaves out have no time. Heard a second time from another starting point, 60 chapters gave every one
of 1,453 verses the same start to within 0.3 s, and 99.7% of them to within 0.01 s. The script stops, writing
nothing, if a start isn't after the one before or a verse is given far too little time for its words.

The times replace the ones first taken from bsb-align (https://github.com/BSB-publishing/bsb-align), which measured
against the sound are more than two seconds out for about 28% of all verses (two thirds of the Psalms).

The jumps. The recordings are MP3s with a changing bit rate, and a player finds a time in one from a table of 100
points in its header. A jump therefore lands near the time asked for, not on it, and from then on the player's clock
is off from the sound by a fixed amount. Over a jump to every verse the clock comes out 0.22 s ahead of the sound in
the middle case, anywhere from 2.63 s behind to 4.53 s ahead, and more than half a second off for a third of them.
(Psalm 142 alone is recorded at a steady bit rate, which a player finds a time in by arithmetic, exactly.) Where a
jump lands can be worked out ahead: Recording below does what Media3 1.10.1's Mp3Extractor, XingSeeker and
ConstantBitrateSeeker do. It was read from the library's bytecode and then checked against the library itself:
17,700 jumps over eight chapters, 137 ms apart, landed on the same byte with the same clock time in both. For each
verse the seeks file gives the time to ask for so that the sound starts a tenth of a second before the verse, and
how many milliseconds the clock then runs ahead of the sound. The seeks file is good only for a player that seeks
this way (a test checks the Media3 version, and the tool must ask for that time from outside what the player has
buffered, as Listen does); the times file is good for any.
"""
import bisect, json, os, re, struct, subprocess, sys
from multiprocessing import Pool

import numpy as np

FRAME = 0.01  # seconds of sound in one loudness reading


def verses_of(path):
    """{chapter: [(verse, text read aloud)]} of a BSB USFM book: no footnotes, cross references, headings or markers."""
    s = open(path, encoding="utf-8").read()
    s = re.sub(r"\\f .*?\\f\*", "", s, flags=re.S)
    s = re.sub(r"\\x .*?\\x\*", "", s, flags=re.S)
    code = re.search(r"\\id (\w+)", s).group(1)
    out = {}
    for cm in re.finditer(r"\\c (\d+)(.*?)(?=\\c \d|\Z)", s, re.S):
        body = re.sub(r"^\\(s\d?|ms\d?|mr|r|d|sp|qa|cl|sr)\b.*$", "", cm.group(2), flags=re.M)
        vs = []
        for vm in re.finditer(r"\\v (\d+)\S* (.*?)(?=\\v \d|\Z)", body, re.S):
            text = re.sub(r"\s+", " ", re.sub(r"\\\+?\w+\*?", " ", vm.group(2))).strip()
            vs.append((int(vm.group(1)), text))
        out[int(cm.group(1))] = vs
    return code, out


def words(text):
    """The words of [text] as they sound: lower case, no punctuation, hyphens and dashes as spaces."""
    t = text.lower().replace("’", "").replace("'", "")
    t = re.sub(r"(?<=\d),(?=\d)", "", t)
    return re.findall(r"[a-z0-9]+", t)


def heard(path):
    """[(word, seconds, sure)] from whisper.cpp's full JSON: a token that starts with a space starts a word, and the
    word's time is its first token's (t_dtw, in hundredths of a second). [sure] is False where that time isn't the
    word's own."""
    d = json.load(open(path, encoding="utf-8", errors="replace"))
    out, cur, at = [], "", None
    for seg in d["transcription"]:
        for tok in seg["tokens"]:
            t = tok["text"]
            if t.startswith("[_") or tok.get("t_dtw", -1) < 0:
                continue
            if t.startswith(" ") or at is None:
                if cur.strip():
                    out.append((cur, at))
                cur, at = t, tok["t_dtw"] / 100.0
            else:
                cur += t
    if cur.strip():
        out.append((cur, at))
    # Whisper puts every word it places past the end of one of its segments at that end, so words that share a time
    # don't have one of their own. Nor do the later pieces of a "word" that holds several ("day—the").
    piled = [False] * len(out)
    for i in range(len(out) - 1):
        if out[i][1] == out[i + 1][1]:
            piled[i] = piled[i + 1] = True
    flat = []
    for (w, t), p in zip(out, piled):
        for k, x in enumerate(words(w)):
            flat.append((x, t, not p and k == 0))
    return flat


def match(ref, hyp):
    """Lines the two word lists up (fewest changes) and returns [(i in ref, j in hyp, same word?)]."""
    n, m = len(ref), len(hyp)
    ids = {}
    a = np.array([ids.setdefault(w, len(ids)) for w in ref], dtype=np.int32)
    b = np.array([ids.setdefault(w, len(ids)) for w in hyp], dtype=np.int32)
    D = np.zeros((n + 1, m + 1), dtype=np.int32)
    ar = np.arange(m + 1, dtype=np.int32)
    D[0] = ar
    for i in range(1, n + 1):
        row = np.empty(m + 1, dtype=np.int32)
        row[0] = i
        row[1:] = np.minimum(D[i - 1, :-1] + (b != a[i - 1]), D[i - 1, 1:] + 1)
        D[i] = np.minimum.accumulate(row - ar) + ar
    pairs, i, j = [], n, m
    while i > 0 and j > 0:
        same = a[i - 1] == b[j - 1]
        if D[i, j] == D[i - 1, j - 1] + (0 if same else 1):
            pairs.append((i - 1, j - 1, bool(same)))
            i, j = i - 1, j - 1
        elif D[i, j] == D[i - 1, j] + 1:
            i -= 1
        else:
            j -= 1
    return pairs[::-1]


def loudness(mp3):
    """The recording's loudness in dB, one reading every FRAME seconds."""
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", mp3, "-ac", "1", "-ar", "16000", "-f", "s16le", "-"],
                         capture_output=True, check=True).stdout
    x = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
    n = int(16000 * FRAME)
    x = x[: len(x) // n * n].reshape(-1, n)
    return 10 * np.log10(np.mean(x * x, axis=1) + 1e-10)


def pauses(db, least=0.15):
    """[(start, end)] in seconds of every stretch quieter than speech for at least [least] seconds."""
    loud = np.percentile(db, 95)
    quiet = db < loud - 30
    out, start = [], None
    for k, q in enumerate(quiet):
        if q and start is None:
            start = k
        elif not q and start is not None:
            if (k - start) * FRAME >= least:
                out.append((start * FRAME, k * FRAME))
            start = None
    if start is not None:
        out.append((start * FRAME, len(quiet) * FRAME))
    return out


LAG = 0.17  # whisper's time for a word runs this far behind the word's first sound (the median over the whole Bible)


def onset(j, hyp, gs, ge):
    """Where the heard word [j] starts sounding: (seconds, whether a pause's end says so). [gs], [ge]: the pauses'
    starts and ends. A verse nearly always follows a pause, and the end of that pause is the first sound of its
    first word; whisper's own time for the word only says which pause."""
    t = hyp[j][1]
    if not hyp[j][2]:
        # No time of its own: between the nearest words that have one, by the letters on either side.
        a = next((i for i in range(j - 1, -1, -1) if hyp[i][2]), None)
        b = next((i for i in range(j + 1, len(hyp)) if hyp[i][2]), None)
        if a is not None and b is not None:
            before = sum(len(hyp[i][0]) for i in range(a, j))
            after = sum(len(hyp[i][0]) for i in range(j, b))
            lo, hi = hyp[a][1] - LAG, hyp[b][1] - LAG
            x = lo + (hi - lo) * before / (before + after)
            near = [e for e in ge[bisect.bisect_right(ge, lo + 0.05):bisect.bisect_left(ge, hi - 0.05)] if abs(e - x) <= 1.5]
            return (min(near, key=lambda e: abs(e - x)), True) if near else (max(x, 0.0), False)
    # The time falls inside a pause: nothing sounds there, and the word starts where the pause ends (whisper is
    # often early with the first word after a silence).
    i = bisect.bisect_right(gs, t) - 1
    if i >= 0 and t < ge[i]:
        return ge[i], True
    # Otherwise the pause that ends just before it, and after the word before. Up to a second before: where the reader
    # draws breath before a verse, the quiet ends at the breath and whisper's time comes 0.6 to 0.9 s later.
    floor = max(hyp[j - 1][1] + 0.05 if j > 0 else 0.0, t - 1.0)
    near = ge[bisect.bisect_left(ge, floor):bisect.bisect_right(ge, t)]
    if near:
        return min(near, key=lambda e: abs(e - (t - LAG))), True
    # No pause before it, but a long one between it and the next word: the word comes after that pause, and
    # whisper put it too early.
    b = next((i for i in range(j + 1, len(hyp)) if hyp[i][2]), None)
    if b is not None:
        k = bisect.bisect_right(ge, hyp[b][1] - 0.05) - 1
        if k >= 0 and gs[k] > t and ge[k] - gs[k] >= 0.4 and hyp[b][1] - ge[k] <= 1.2:
            return ge[k], True
    return max(t - LAG, 0.0), False


def starts(vs, hyp, gaps, length):
    """[(verse, seconds, how)] for one chapter. [vs]: (verse, text); [hyp]: (word, seconds); [gaps]: the pauses."""
    ref, owner = [], []
    for k, (_, text) in enumerate(vs):
        for w in words(text):
            ref.append(w)
            owner.append(k)
    pairs = match(ref, [h[0] for h in hyp])
    by_ref = {i: (j, same) for i, j, same in pairs}
    first = {}
    for i, k in enumerate(owner):
        first.setdefault(k, i)
    same_count = [0] * len(vs)
    size = [0] * len(vs)
    for i, k in enumerate(owner):
        size[k] += 1
        if i in by_ref and by_ref[i][1]:
            same_count[k] += 1
    gs, ge = [a for a, _ in gaps], [b for _, b in gaps]
    out = []
    for k, (v, _) in enumerate(vs):
        if k not in first:
            out.append((v, None, "empty", 0.0))
            continue
        r0 = first[k]
        how = "word"
        if r0 in by_ref:
            j = by_ref[r0][0]
            if not by_ref[r0][1]:
                how = "near"
        else:
            # The verse's first word wasn't heard as written: the first of its words that was, and what was heard
            # between the verse before and that word, shared out by how many words each side is missing.
            nxt = next((i for i in range(r0, len(ref)) if i in by_ref), None)
            prv = next((i for i in range(r0 - 1, -1, -1) if i in by_ref), None)
            if nxt is None:
                out.append((v, None, "lost", 0.0))
                continue
            jn = by_ref[nxt][0]
            jp = by_ref[prv][0] if prv is not None else -1
            missing_before = r0 - 1 - prv if prv is not None else 0
            missing_after = nxt - r0
            extra = jn - jp - 1
            j = jp + 1 + round(extra * missing_before / max(missing_before + missing_after, 1))
            j = min(max(j, 0), jn)
            how = "guess"
        t = hyp[j][1]
        snapped, paused = onset(j, hyp, gs, ge)
        if not hyp[j][2]:
            how += "+pile"
        if paused:
            how += "+pause"
        out.append((v, snapped, how, same_count[k] / max(size[k], 1), t, j))
    return out, sum(same_count) / max(len(ref), 1)



KBPS = {1: [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320],
        2: [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160]}
RATES = {3: [44100, 48000, 32000], 2: [22050, 24000, 16000], 0: [11025, 12000, 8000]}


def header(b, at):
    """(bytes in the frame, samples in it, sample rate, mono?, MPEG version bits) of the layer III frame header at
    [at], or None if there isn't one."""
    if at + 4 > len(b):
        return None
    h = struct.unpack_from(">I", b, at)[0]
    ver, layer, br, sr = (h >> 19) & 3, (h >> 17) & 3, (h >> 12) & 15, (h >> 10) & 3
    if h >> 21 != 0x7FF or ver == 1 or layer != 1 or br in (0, 15) or sr == 3:
        return None
    rate = RATES[ver][sr]
    size = (144 if ver == 3 else 72) * KBPS[1 if ver == 3 else 2][br] * 1000 // rate + ((h >> 9) & 1)
    return size, 1152 if ver == 3 else 576, rate, ((h >> 6) & 3) == 3, ver


class Recording:
    """One MP3: its Xing table as Media3 reads it, and where every frame of sound really starts."""

    def __init__(self, path):
        b = open(path, "rb").read()
        at = 0
        if b[:3] == b"ID3":
            at = 10 + ((b[6] << 21) | (b[7] << 14) | (b[8] << 7) | b[9]) + (10 if b[5] & 0x10 else 0)
        while header(b, at) is None:
            at += 1
        size, self.spf, self.rate, mono, ver = header(b, at)
        side = (17 if mono else 32) if ver == 3 else (9 if mono else 17)
        p = at + 4 + side
        self.tag = b[p:p + 4]
        self.toc, self.seekable, self.steady = None, False, False
        self.start, self.xing_size = at, size
        if self.tag in (b"Xing", b"Info"):
            flags = struct.unpack_from(">I", b, p + 4)[0]
            p += 8
            count = bytes_ = -1
            if flags & 1:
                count = struct.unpack_from(">I", b, p)[0]; p += 4
            if flags & 2:
                bytes_ = struct.unpack_from(">I", b, p)[0]; p += 4
            if flags & 4:
                self.toc = list(b[p:p + 100]); p += 100
            self.count = count
            # XingFrame.computeDurationUs
            self.duration = (count * self.spf - 1) * 1_000_000 // self.rate if count > 0 else -1
            # XingSeeker.create
            self.size = bytes_
            if bytes_ != -1 and len(b) != at + bytes_:
                self.size = min(bytes_, len(b) - at)
            self.seekable = self.tag == b"Xing" and self.toc is not None and bytes_ != -1 and self.duration > 0
            # An "Info" header marks a steady bit rate instead (Psalm 142 is the one such recording), found by
            # arithmetic: Mp3Extractor.getConstantBitrateSeeker and ConstantBitrateSeekMap.
            self.steady = self.tag == b"Info" and self.duration > 0
            if self.steady:
                self.cbr_end = at + bytes_ if bytes_ != -1 else len(b)
                sound = self.cbr_end - at - size
                self.cbr_first = at + size
                self.cbr_rate = (2 * sound * 8_000_000 + self.duration) // (2 * self.duration)  # rounded half up
                self.cbr_frame = (2 * sound + count) // (2 * count)
                self.seekable = True
            first = at + size
        else:
            first = at
        # Every frame of sound: where it starts in the file. Frame k's real time is k * spf / rate.
        self.frames = []
        q = first
        while True:
            h = header(b, q)
            if h is None or q + h[0] > len(b):
                break
            self.frames.append(q)
            q += h[0]
        self.end, self.length = q, len(b)

    def byte_for(self, us):
        """getSeekPoints(timeUs).first.position: XingSeeker's, or ConstantBitrateSeekMap's for a steady bit rate."""
        if self.steady:
            off = us * self.cbr_rate // 8_000_000 // self.cbr_frame * self.cbr_frame
            return self.cbr_first + max(min(off, self.cbr_end - self.cbr_first - self.cbr_frame), 0)
        us = min(max(us, 0), self.duration)
        percent = us * 100.0 / self.duration
        if percent <= 0:
            scaled = 0.0
        elif percent >= 100:
            scaled = 256.0
        else:
            i = int(percent)
            a = self.toc[i]
            c = 256 if i == 99 else self.toc[i + 1]
            scaled = a + (percent - i) * (c - a)
        off = int(scaled / 256 * self.size + 0.5)  # Math.round
        off = min(max(off, self.xing_size), self.size - 1)
        return self.start + off

    def label_of(self, position):
        """getTimeUs(position): the time Media3 gives the frame it finds at [position]."""
        if self.steady:
            return max(0, position - self.cbr_first) * 8_000_000 // self.cbr_rate
        off = position - self.start
        if off <= self.xing_size:
            return 0
        scaled = off * 256.0 / self.size
        v = int(scaled)
        # Util.binarySearchFloor(toc, v, inclusive = true, stayInBounds = true)
        k = bisect.bisect_left(self.toc, v)
        i = k if k < 100 and self.toc[k] == v else k - 1
        i = max(i, 0)
        prev_t, next_t = self.duration * i // 100, self.duration * (i + 1) // 100
        a = self.toc[i]
        c = 256 if i == 99 else self.toc[i + 1]
        frac = 0.0 if a == c else (scaled - a) / (c - a)
        return prev_t + int(frac * (next_t - prev_t) + 0.5)

    def land(self, ms):
        """A jump to [ms] that reads the file afresh: (the real time in seconds of the first sound played, how far the
        player's clock runs ahead of the sound from then on, in seconds)."""
        k = bisect.bisect_left(self.frames, self.byte_for(ms * 1000))
        k = min(k, len(self.frames) - 1)
        true = k * self.spf / self.rate
        label = self.label_of(self.frames[k])
        # Frames whose time is before the one asked for are decoded but not played.
        frame = self.spf * 1_000_000 / self.rate
        skipped = max(0, -(-(ms * 1000 - label) // frame))
        return true + skipped * self.spf / self.rate, label / 1e6 - true

    def aim(self, second, lead=0.10):
        """For a verse whose first word sounds at [second]: (the time to jump to in ms so that the sound starts as
        late as it can and still at least [lead] before the word, the clock's lead over the sound after that jump
        in ms). (0, 0) when the start of the recording is the place."""
        want = second - lead
        lo, hi = 0, int(self.seconds() * 1000)
        if want <= 0 or self.land(0)[0] > want:
            return 0, 0
        while lo < hi:  # the first sound never moves back as the time asked for moves on
            mid = (lo + hi + 1) // 2
            if self.land(mid)[0] <= want:
                lo = mid
            else:
                hi = mid - 1
        return lo, round(self.land(lo)[1] * 1000)

    def seconds(self):
        return len(self.frames) * self.spf / self.rate



ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "tool/src/main/assets")
TIMES = os.path.join(ASSETS, "bsb_audio_times.txt")
SEEKS = os.path.join(ASSETS, "bsb_audio_seeks.txt")
LEAD = 0.10  # a jump to a verse starts the sound this long before the verse
# A verse of some length given less than this share of the time its words take was misheard.
SHORT, SHORT_LETTERS = 0.6, 25


def one(job):
    """One chapter: (key, its length in seconds, [(verse, letters, start in seconds, the time to jump to in ms, how
    far the clock is then ahead of the sound in ms, how long before the verse the sound then starts in seconds)])."""
    key, mp3, vs = job
    db = loudness(mp3)
    rows, _ = starts(vs, heard(mp3 + ".json"), pauses(db), len(db) * FRAME)
    r = Recording(mp3)
    out = []
    for (v, text), row in zip(vs, rows):
        t = None if row[1] is None else round(float(row[1]), 2)
        jump, ahead, early = None, None, None
        if t is not None and r.seekable:
            jump, ahead = r.aim(t, LEAD)
            early = t - (r.land(jump)[0] if jump else 0.0)
        out.append((v, len(text), t, jump, ahead, early))
    return key, len(db) * FRAME, out


def faults(key, length, vs):
    """What is wrong with a chapter's measured starts, in words (nothing, when they can be trusted)."""
    t = [x[2] for x in vs]
    if any(x is None for x in t):
        return [f"{key}: no start found for verse {', '.join(str(x[0]) for x in vs if x[2] is None)}"]
    out = []
    if any(x[3] is None for x in vs):
        out.append(f"{key}: the recording has no table to jump by")
    if vs[0][0] != 1:
        out.append(f"{key}: begins at verse {vs[0][0]}")
    out += [f"{key}:{vs[i][0]} starts at {t[i]:.2f}, not after verse {vs[i - 1][0]} at {t[i - 1]:.2f}"
            for i in range(1, len(vs)) if t[i] <= t[i - 1]]
    if len(vs) >= 4:
        n = [max(x[1], 1) for x in vs]
        pace = (t[-1] - t[1]) / sum(n[1:-1])  # verse 1's time may hold a pause after the title; the last runs to the end
        for i in range(len(vs)):
            share = ((t[i + 1] if i + 1 < len(vs) else length) - t[i]) / (n[i] * pace)
            if n[i] >= SHORT_LETTERS and share < SHORT:
                out.append(f"{key}:{vs[i][0]} is given {share:.2f} of the time its {n[i]} letters take")
    return out


def main(audio, check):
    d = os.path.join(ASSETS, "bibles/engbsb")
    # The recordings number the books 01 to 66, in the order the BSB's own files come in.
    books = [verses_of(os.path.join(d, f)) for f in sorted(os.listdir(d)) if f.endswith(".usfm.txt")]
    jobs = []
    for f in sorted(os.listdir(audio)):
        m = re.fullmatch(r"BSB_(\d\d)_[A-Za-z0-9]+_(\d\d\d)_H\.mp3", f)
        if m and 1 <= int(m.group(1)) <= len(books):
            code, chapters = books[int(m.group(1)) - 1]
            jobs.append((f"{code} {int(m.group(2))}", os.path.join(audio, f), chapters[int(m.group(2))]))
    if len(books) != 66 or len(jobs) != 1189:
        sys.exit(f"Expected 66 books and 1189 recordings; found {len(books)} and {len(jobs)}.")
    with Pool(min(14, os.cpu_count() or 1)) as pool:
        done = pool.map(one, jobs, chunksize=4)
    bad = [line for key, length, vs in done for line in faults(key, length, vs)]
    if bad:
        sys.exit("\n".join(["Nothing written:"] + bad))

    times = "".join(f"{key}\t" + " ".join(f"{x[0]}:{x[2]:.2f}" for x in vs) + "\n" for key, _, vs in done)
    seeks = "".join(f"{key}\t" + " ".join(f"{x[0]}:{x[3]}:{x[4]}" for x in vs) + "\n" for key, _, vs in done)
    ahead = sorted(x[4] / 1000 for _, _, vs in done for x in vs if x[3])
    early = sorted(x[5] for _, _, vs in done for x in vs if x[3])
    n = len(ahead)
    print(f"{len(done)} chapters, {sum(len(vs) for _, _, vs in done)} verses.")
    print(f"After a jump the clock is ahead of the sound by {ahead[n // 2]:+.2f} s (median), {ahead[0]:+.2f} to {ahead[-1]:+.2f}; "
          f"more than half a second off for {sum(abs(a) > 0.5 for a in ahead) / n:.0%}.")
    print(f"A jump to a verse starts the sound {early[n // 2]:.2f} s before it (median), at most {early[-1]:.2f}; "
          f"more than 0.3 s before for {sum(e > 0.3 for e in early)} of {n}.")
    for path, text in ((TIMES, times), (SEEKS, seeks)):
        old = open(path, encoding="utf-8").read() if os.path.exists(path) else ""
        same = old == text
        if check:
            print(f"{os.path.basename(path)}: {'as it would be written' if same else 'would change'}")
        else:
            if not same:
                with open(path, "w", encoding="utf-8") as f:
                    f.write(text)
            print(f"{os.path.basename(path)}: {'unchanged' if same else 'written'}, {len(text)} bytes")


if __name__ == "__main__":
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if len(args) != 1:
        sys.exit(__doc__)
    main(args[0], "--check" in sys.argv[1:])
