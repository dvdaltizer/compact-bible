# CompactBible

The Bible for the Light Phone III, to read and to listen to, built with the [Light SDK](https://github.com/lightphone/light-sdk)
by Slow Pixels. It began as CompactBible for the Mudita Kompakt; the Bible itself (texts, search, plans, notes) came
across unchanged, and every screen was made again from Light's own kit.

<p>
  <img src="assets/home.png" alt="Home: a pen drawing of the sun rising over hills, the day's verse under it, the morning reading with a small sun beside it, today's reading-plan day, and Search, Read and the books along the foot" height="320">
  <img src="assets/reader.png" alt="Psalm 23: the book's name in spaced capitals, a large thin chapter number, the heading and the poetry indented; along the foot the speaker, BSB and the books" height="320">
  <img src="assets/listen.png" alt="Psalm 23 read aloud: a thin bar beside the verse being read, and the speaker along the foot showing its sound waves" height="320">
</p>

- **Three Bibles on the phone** from the first launch: the Berean Standard Bible, the King James Version and the World
  English Bible. Twenty more in English, the NET Bible among them, and sixty in other languages download free from
  eBible.org (2 to 4 MB each).
- **The popular ones, if you want them**, read over the internet because their publishers don't let them be shared
  whole: the English Standard Version (a free code of your own from
  Crossway) and the NIV, CSB, NKJV, NASB, Amplified Bible, The Message and others through the American Bible Society's
  API.Bible (a free account of your own, which comes with three of them). The easiest way to get the codes is on a computer at slowpixels.com/biblesetup, which
  walks through both sign-ups and makes one QR code to scan with the tool. Nothing is added unless you choose it, under
  Menu › Translation. One from API.Bible can be kept on the phone, the New Testament or all of it, to read with no
  connection.
- **A chapter at a time**, scrolling, with the chapter's number set large and thin. Swipe sideways for the chapter
  before or after. Footnotes open from their small letters. Jesus' words in bold, or plain.
- **Hold a verse** to choose it, tap more to add them, then bookmark (a star beside it), highlight (a soft band) or write
  a note (a dot beside it) on LightOS's own keyboard.
- **Search** opens on 43 everyday topics to start from (anxiety, grief, hope, work…), or type with LightOS's keyboard:
  words or their beginnings ("forgiv"), a phrase in quotes, or a reference
  ("John 3:16", "ps 23") to go straight there. Or ask about a topic as you would a person: "verses about anxiety",
  "I feel lonely", "grief". The passages people most often chose for it come first, from OpenBible.info's topical
  Bible (about 6,700 topics, kept on the phone), then the verses with the words. A word finds its other forms too
  ("worry" finds worried and worries). The topic list only points at verses; the words are the translation you read,
  or the BSB for a translation read online whose chapter hasn't been fetched.
- **Read aloud**: Bob Hays' public-domain reading of the Berean Standard Bible, streamed a chapter at a time, with a bar
  beside the verse being read and the page following along. While it plays the page shows the BSB, the words being
  heard, whatever translation you read, and a line says so for a few seconds ("The CSB has no recording, so you're
  hearing the BSB"). The speaker at the foot is a switch: tap it again and the reading stops and your choice comes back,
  at the verse it had reached; once more and it carries on from there. Reading the ESV, you hear Crossway's own
  recording instead (with your ESV code). Crossway gives no verse times, so the tool finds them: as an ESV chapter starts it
  fetches the recording a second time (about 1 MB for each minute), listens for the reader's pauses and puts each
  verse's start at the pause nearest where its words would have it. Tried on twelve ESV chapters whose verse starts
  were measured from the sound, the bar is on the verse being read about 97% of the time; until the pauses are found
  (a few seconds), and whenever they can't be, it goes by the length of each verse's words (about 80%). This is done
  only while the tool is on the screen, and nothing of the recording is kept. Scroll the page yourself and it stays where you put it,
  with "Reading verse 14 · Follow" at the foot to go back. Swipe to the next chapter or the one before and the reading
  comes along. The dots at the top open the Listen page: a verse back or on, a line through the chapter to tap along
  for any verse, a chapter back or on, and Stop. It goes on with the screen off and shows on the lock screen. Speed and a
  sleep timer (a time or the end of the chapter).
- **Today**: a verse for each day of the year on Home, under a small pen drawing (a sunrise on Monday, a boat on
  Tuesday, sheep on Wednesday, an olive tree, a dove, a mountain and a lamp, and a night sky after dark), and
  C. H. Spurgeon's *Morning and Evening*.
- **Reading plans** at your own pace: the next day is always the first one not yet read.
- Text size, a sans or serif face, line spacing, a dark or light page, and the volume keys to turn pages if you like.

## Privacy

No ads or tracking, and no account needed. Highlights, bookmarks, notes, plans, settings and your codes stay in the
tool's own storage, the codes sealed with a key that never leaves the phone's keystore (`data/Sealed.kt`). It asks for the camera (`CAMERA`) only to scan the setup code from slowpixels.com/biblesetup, a page that turns your ESV and API.Bible codes into a QR code inside your own browser; nothing is photographed or kept. It asks for the internet (`INTERNET` in `lighttool.toml`) for three things only: a translation you
choose to download, from eBible.org; the chapters of a translation you added to read online, from
Crossway (api.esv.org) or API.Bible (rest.api.bible), which see which chapters are asked for; and the
reading aloud, from openbible.com (or Crossway, for the ESV's recording). Nothing about you is sent to any of them, and
the reading aloud is streamed, not kept (an ESV chapter is fetched twice, once to play and once to find the reader's
pauses for the bar).

## How it fits LightOS

- Every screen is Light's kit: `LightTopBar`, `LightBottomBar`, `LightScrollView`, `LightTextInputEditor` for typing,
  `LightProgressBar` for plans. Bottom bars have an icon at each side and one word between. The chosen row in a list is
  underlined, as LightOS's settings are. Nothing ticks: the sleep timer shows when it ends, not a countdown.
- The chapter is laid out once (`read/ChapterLayout.kt`) and drawn a block at a time, beside LightOS's scroll rail.
- The pen drawings and ornaments (`ui/Scenes.kt`, after the Kompakt's) are drawn, not pictures: one thin weight of line
  in the theme's own ink, so they follow LightOS's dark or light page. A day's verse that would have to be set small
  to fit under the drawing goes without it.
- The reading aloud plays through Light's detached player (`capabilities = ["detached-audio"]`) with
  `LightAudioUsage.Speech`, so LightOS owns the foreground service, audio focus and the lock-screen controls.
  `audio/Listen.kt` queues the chapters ahead and reads the verse being spoken from bundled verse times
  (`bsb_audio_times.txt`). The recordings are MP3s with a changing bit rate, where a player lands near the time asked
  for and its clock is then off from the sound by a fixed amount: `bsb_audio_seeks.txt` holds, for every verse, the
  time to ask for and how far the clock then runs ahead. It is worked out for the way Media3 1.10.1 seeks (a unit test
  checks the version the kit builds with); after a Media3 update, make both files again with `scripts/audio_times.py`.
- The three bundled Bibles are plain-text USFM books in `tool/src/main/assets/bibles/` (Light's builder takes no
  zips); `scripts/bibles_to_text.py` makes them from eBible.org's downloads.
- The translations read online (`data/Online.kt`) arrive as HTML and are turned into USFM (`data/Html.kt`), so the same
  reader lays them out with their headings, poetry, footnotes and Jesus' words. Each keeps only what its publisher
  allows: the ESV at most 500 verses and never half a book, for two weeks; API.Bible's chapters as they're read for
  14 days, and a translation kept to read offline for as long as API.Bible says, at least every 30 days, that its text
  hasn't changed (its terms, section 11; checked every two weeks when there's a connection that isn't mobile data). The owner's codes are never in the code: Crossway's terms forbid sharing one, and this repository is
  public. API.Bible's usage reporting is for websites, so a phone app needn't send any.

## Building

This is a copy of Light's SDK (commit 2f02ecd) with the tool in `tool/`. Build it as any Light tool:

```bash
./gradlew :tool:installDebug
```

To run it on the LightOS emulator, see [the emulator guide](docs/system_app/README.md). The tests (references, every
book of the three Bibles, Jesus' words, plans, search, saving, settings, every day's readings and every chapter's verse
times):

```bash
./gradlew :tool:testDebugUnitTest
```

## Sources

- Bible texts: eBible.org, public domain (BSB, KJV, WEB) and Creative Commons for some downloads; the NET Bible® by
  permission of Biblical Studies Press, L.L.C. (netbible.com), without its notes. Each translation's licence is under
  Menu › Translation (hold one).
- Read online if added: the ESV® Bible, © 2001 Crossway, from the ESV API with the owner's own key; other translations
  through [API.Bible](https://api.bible) from the American Bible Society, each under its publisher's copyright, shown
  in the tool.
- Words of Jesus: the World English Bible's marks, borrowed where a translation has none of its own.
- Reading aloud: the Berean Standard Bible read by Bob Hays, public domain, from openbible.com. Where each verse starts
  is measured from the sound itself by `scripts/audio_times.py` (the words heard by
  [whisper.cpp](https://github.com/ggml-org/whisper.cpp), matched to the BSB's words and set on the reader's pauses),
  along with the time to ask the player for so that a jump to a verse starts on it.
- Devotional: C. H. Spurgeon, *Morning and Evening* (1865), public domain, from CCEL.
- Topics: the [OpenBible.info topical Bible](https://www.openbible.info/topics/), CC BY 4.0, trimmed to 20 passages a
  topic by `scripts/topics.py` into `tool/src/main/assets/topics.txt`.

## Licence

MIT, as the SDK is. See [LICENSE](LICENSE) for the SDK and [LICENSE-COMPACT-BIBLE](LICENSE-COMPACT-BIBLE) for the code in `tool/`.
