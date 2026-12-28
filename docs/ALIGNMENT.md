# Lining a real recording up with Songsterr's notes

Songsterr's MIDI is on a perfectly steady timeline, and so is its synth audio (the WAV). A real recording is not: it speeds up and
slows down, starts a little early or late, and every drum hit lands a few milliseconds off the grid. To play the real song under the
notes, the app measures **each drum hit against the recording** when you import it. `AlignCore.java` does that, on the tablet,
once per song. The result is stored with the song (`align.json`) so it is never recomputed.

Import: pick the MIDI, Songsterr's WAV and the song's MP3 together (or add the MP3 later from a song's options). The app works out which
audio file is which (the one whose sound lands on the MIDI's drum hits is Songsterr's render), and runs the alignment.

## The pipeline

1. **Offset track.** A smooth "recording minus reference" offset is found with Viterbi over windowed cross-correlation of 32-band onset
   strength. Each drum hit in a window also votes (in the bands its own drum lives in) for the offsets where its onset pattern appears
   in the recording. Without those votes the track can lock one beat off (see "What went wrong on the way").
2. **Local fix.** Two passes of 2 s windows of drum and guitar onset envelopes nudge the map by up to 60 ms.
3. **Per-hit match.** For every drum hit, the reference's onset pattern in a +-60 ms patch (kick: low band; snare: 150 Hz to 6 kHz; hats and
   cymbals: 1.5 kHz and up; toms: 30 Hz to 1.5 kHz) is slid over the recording within +-80 ms, and the best normalised correlation, refined
   to sub-frame precision, is that hit's moment. Hits that sound together share one measurement.
4. **Second pass.** The measured hits are smoothed (robust local-linear, 1.5 s) into a better map, and every hit is measured again
   within +-50 ms of it.

At play time at 100% speed the chart is moved onto the recording's timeline (each note at its own measured time, beats and length by the map).
Below 100% the clean backing track plays instead, because slowing a recording smears it.

## Change log: how the accuracy moved

"Within 20 ms" is the share of 8 s stretches (kicks and snares, tested separately) whose best-fitting shift is within 20 ms of the song's typical shift.
All numbers are for "Flying" by Anathema (Songsterr WAV against the MP3), measured on a desktop.

| Version | What changed | Within 20 ms | Worst stretch |
|---|---|---|---|
| v0 | No alignment (MIDI times used as they are) | 19% | off by up to 0.65 s |
| v1 | Whole-song chroma DTW | 50% | 56 ms |
| v2 | + band-onset DTW in a +-0.35 s corridor | 72% | 78 ms |
| v3 | + local envelope correlation, 2 s windows, two passes | 91% | 56 ms |
| v4 | + per-hit patch matching (this is what ships) | measured per hit, see below | see below |

Per-hit accuracy needs a known answer, so it is measured on audio that has been warped by a known amount (smooth drift, a 0.35 s start offset
and 12 ms of random jitter). Three different random warps each:

| Test (Java `AlignCore`, as shipped) | Typical error | Within 5 ms | Within 10 ms | Worst |
|---|---|---|---|---|
| Songsterr WAV warped, truth known (3 runs) | 2.7 to 2.9 ms | 94 to 95% | 100% | 11 to 22 ms |
| Same, with loud pink noise added (-3 dB, hides many hits) | 6.5 ms | 88% | 98% | 69 ms |
| Real MP3 warped (stress; truth = unwarped run + warp), hits matched with confidence 0.75 or more (48% of hits) | 4.2 ms | 89% | 100% | 61 ms |
| Same, confidence 0.6 or more (73% of hits) | 8.2 ms | 88% | 98% | 107 ms |
| Same, every hit including the unsure ones | 16 to 24 ms | 80 to 82% | 90 to 91% | 116 to 277 ms |

Before the per-hit matching, the same clean test gave 10.5 ms typical error and a worst case of 92 ms, with only 88% of hits within 10 ms.

Reading the table: the match confidence is trustworthy. Where a hit matches with confidence 0.75 or more, it lands within 10 ms every time in the test. On the real MP3
of "Flying", 79% of the 939 drum hits match with confidence 0.6 or more. The rest (mostly hi-hats and cymbals buried under guitars, and the outro) are placed
by the smooth map of their confident neighbours, which is where the large errors in the last row come from.

Notes on reading these numbers:

* The stress test also contains hits the recording does not really have (the song's outro and its first bars differ from the tab), so its tail is partly
  "no right answer exists". Every hit carries a match confidence; the import reports the share matched closely.
* The first stage was the weak one: a chroma-DTW path wobbled by up to 0.5 s in the intro, which is harmless for drums (none play there) but showed
  why the per-hit stage must not depend on it.

## What went wrong on the way (so it is not repeated)

* **One beat off.** On the stress test, the offset track locked on 0.64 s from the truth, which is exactly one beat of that song (95 BPM). Band-onset
  correlation alone cannot tell neighbouring beats apart (the best and second-best peaks differ by about 0.02). Letting each drum hit vote with its own
  band pattern lifted that gap, and the stress-test error fell from 255 ms (std) to 17 ms.
* **Smoothing the hit-to-hit shifts made it worse.** A penalty on jumps between neighbouring hits (an HMM over notes) lowered accuracy, because real
  hits do move by tens of ms from one to the next. It was removed.
* **Snapping to nearby peaks was rejected.** Onset peaks are so dense that almost any hit finds one within 35 ms; a control shifted by 137 ms scored
  almost as well, so that check could not show anything. The patch correlation replaces it.
* **More passes did not help.** Three to five rounds of re-centring gave no gain over two.

## Reproducing the checks

`tools/align/AlignTest.java` runs `AlignCore` on a desktop (`javac AlignCore.java AlignTest.java`, then raw 16-bit stereo 44.1 kHz files and a
`time,lane` CSV). `tools/align/lab/` holds the Python used to find and test each step (`gtj.py` builds the warped-audio tests).
