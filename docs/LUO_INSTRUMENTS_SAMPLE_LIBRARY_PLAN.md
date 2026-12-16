# Luo Instruments — Sample Library Sources & Licensing

## Shipping policy

Luo Instruments may bundle only sample collections whose individual collection license explicitly permits redistribution inside a commercial Android application. Prefer CC0 / public-domain collections for factory sound packs. Do not assume that a whole repository has one license: inspect the exact collection's LICENSE, manifest and sample-map metadata before importing any audio.

Keep each imported pack's original license text, source URL, pinned release or commit, sample map and source metadata alongside the assets. Do not re-encode or trim samples until the source license and its file-level terms have been checked.

## Factory sample libraries currently wired into the Android build

### Meta Open Sound — CC0 instrument collections

- Repository: https://github.com/facebookincubator/Meta-open-sound
- The Meta Piano, Meta Nylon Guitar and Meta Steel Guitar collections are individually marked CC0 1.0.
- The project provides SFZ maps and OGG preview archives as well as 24-bit / 48 kHz WAV release archives.
- Factory inclusion: the three OGG release archives are mandatory bundled factory libraries, not optional downloads. Their archives total approximately 90.1 MB before APK packaging.
- Instrument mapping: Meta Piano → Grand Piano; Meta Nylon Guitar → Acoustic Guitar; Meta Steel Guitar → Electric Guitar.
- The build downloads the three pinned OGG release archives, extracts their OGG samples, fetches the SFZ map and LICENSE file for each pack, and fails if a pack has no OGG files. The OGG files are bundled as uncompressed Android assets for direct SoundPool loading. The selected VCSL WAV assets are compressed by APK packaging and extracted to app-private cache files before SoundPool loading.
- The current playback path selects a region using the SFZ key and a fixed performance velocity, then applies root-key pitch mapping through SoundPool's supported playback-rate range. SFZ velocity crossfades and other advanced opcodes are not yet implemented.
- The current build checks that each archive contains sample files; Meta archive/sample SHA-256 verification remains a supply-chain hardening task.

The repository's Oculus Audio Pack is CC BY 4.0, not CC0. It is not included in the first factory pack and must not be treated as attribution-free.

## Curated VCSL factory subsets — CC0

- Repository: https://github.com/sgossner/VCSL
- The repository README and official Versilian page identify VCSL as Creative Commons Zero (CC0).
- The full VCSL library is multi-gigabyte (4+ GB); Luo Apps does not bundle the whole archive.
- The build pins VCSL commit c1ea7bcc3c7309650ab0da9d15c9cd1fbc4a4c7e and downloads only the following curated files:
  - Marimba: 30 WAV files, ten recorded root pitches and three velocity recordings; 32,026,662 bytes.
  - Darbuka: twenty WAV files, five hit pads, two velocity recordings and two round-robin takes; 2,512,276 bytes. Both round-robin takes are bundled and alternated by the SoundPool playback layer.
- Combined curated VCSL payload: 34,538,938 bytes (about 32.9 MiB).
- The Gradle task verifies each downloaded file against its Git blob SHA-1 before it is accepted, and stores the VCSL CC0 license text and pinned source commit beside each pack.
- The Marimba velocity boundaries (soft 1–42, medium 43–85, loud 86–127) and Darbuka boundaries (layer 1: 1–63, layer 2: 64–127) are Luo's local mapping choices for the named source recordings, not claims about an upstream SFZ patch.

## Integration requirements for every new sample pack

1. Verify the exact upstream release/tag or commit and each collection's LICENSE file.
2. Download only the required sample files; verify upstream SHA-256 or Git blob checksums where available.
3. Parse or generate SFZ regions with explicit note, velocity, root-key and sample-file mappings. Reject paths that escape the pack directory.
4. Store extracted packs in app-private storage or bundled assets; do not request broad file-system access.
5. Load only the selected instrument's sample zones; use nearest-root pitch mapping only within a declared region.
6. Add round-robin, velocity-layer blending and release behavior only when the source metadata supports them.
7. Preserve source licenses and manifests in an in-app Credits / Sound Library details screen.
8. Keep the synthesized fallback available for offline play and for notes outside a pack's supported range.
9. Measure pack size, memory, sample-load time and polyphony on low-memory Android devices before shipping.

## Current implementation boundary

- LuoSfzParser reads global, group and region key/velocity mappings, ignores unsupported opcodes rather than executing them, and resolves sample paths only when they remain inside the selected pack directory.
- LuoSfzSampleBank selects a matching key/velocity region and calculates root-key pitch mapping.
- LuoInstrumentAudio loads five factory packs through Android assets and SoundPool. OGG samples load from AssetFileDescriptor; compressed WAV samples are copied to app-private cache before loading. It shares a decoded sample ID when multiple notes use the same asset, alternates the two Darbuka round-robin takes, and uses synthesized PCM fallback voices for all other catalogue entries.
- Reverb, chorus and tone shaping currently affect synthesized fallback voices only, not recorded sample playback.
- The metronome uses its own short synthesized click sample.
- MIDI tap capture/export is present, but uses fixed note duration and velocity rather than pressure-sensitive live performance data.

The next engineering steps are velocity-aware performance input, SFZ velocity crossfade support, DSP for recorded sample playback, more curated VCSL instruments, and physical-device latency/memory validation.
