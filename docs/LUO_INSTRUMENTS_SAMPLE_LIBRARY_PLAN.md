# Luo Instruments — Sample Library Sources & Licensing

## Shipping policy

Luo Instruments may bundle only sample collections whose individual collection license explicitly permits redistribution inside a commercial Android application. Prefer CC0 / public-domain collections for factory sound packs. Do not assume that a whole repository has one license: inspect the exact collection's LICENSE, manifest and sample-map metadata before importing any audio.

Keep each imported pack's original license text, source URL, release tag, sample map and source metadata alongside the assets. Do not re-encode or trim samples until the source license and its file-level terms have been checked.

## Factory sample libraries currently wired into the Android build

### Meta Open Sound — CC0 instrument collections

- Repository: https://github.com/facebookincubator/Meta-open-sound
- The Meta Piano, Meta Nylon Guitar and Meta Steel Guitar collections are individually marked CC0 1.0.
- The project provides SFZ maps and OGG preview archives as well as 24-bit / 48 kHz WAV release archives.
- Factory inclusion: Meta Piano, Meta Nylon Guitar and Meta Steel Guitar are mandatory bundled factory libraries, not optional downloads. The OGG release archives total approximately 90.1 MB before APK packaging.
- Instrument mapping: Meta Piano → Grand Piano; Meta Nylon Guitar → Acoustic Guitar; Meta Steel Guitar → Electric Guitar.
- The build downloads the three pinned OGG release archives, extracts their OGG samples, fetches the SFZ map and LICENSE file for each pack, and fails if a pack has no OGG files. The OGG files are bundled as uncompressed Android assets for direct SoundPool loading.
- The current playback path selects a region using the SFZ key and a fixed performance velocity, then applies root-key pitch mapping through SoundPool's supported playback-rate range. SFZ velocity crossfades and other advanced opcodes are not yet implemented.
- The current build checks that each archive contains sample files; archive/sample SHA-256 verification is a remaining supply-chain hardening task.

The repository's Oculus Audio Pack is CC BY 4.0, not CC0. It is not included in the first factory pack and must not be treated as attribution-free.

## Curated expansion research

### Versilian Community Sample Library (VCSL)

- Official page: https://versilian-studios.com/vcsl/
- The official page states that VCSL is released under Creative Commons Zero (CC0).
- It contains dozens of orchestral, world and experimental instruments with SFZ patches.
- The full collection is multi-gigabyte (approximately 4+ GB in current library listings), so Luo Instruments should not blindly bundle the entire collection. Evaluate a curated selection of individual instruments and their exact sample files instead.
- Candidate use: orchestral, mallet, harp, kalimba and world-instrument expansions after file-level mapping, size review and Android playback testing.

## Integration requirements for every new sample pack

1. Verify the exact upstream release/tag and each collection's LICENSE file.
2. Download the original sample map and only the required sample files; verify upstream SHA-256 checksums where available.
3. Parse SFZ regions into explicit note, velocity, root-key and sample-file mappings. Reject paths that escape the pack directory.
4. Store extracted packs in app-private storage or bundled assets; do not request broad file-system access.
5. Load only the selected instrument's sample zones; use nearest-root pitch mapping only within a declared region.
6. Add round-robin, velocity-layer blending and release behavior only when the source metadata supports them.
7. Preserve source licenses and manifests in an in-app Credits / Sound Library details screen.
8. Keep the synthesized fallback available for offline play and for notes outside a pack's supported range.
9. Measure pack size, memory, sample-load time and polyphony on low-memory Android devices before shipping.

## Current implementation boundary

- LuoSfzParser reads global, group and region key/velocity mappings, ignores unsupported opcodes rather than executing them, and resolves sample paths only when they remain inside the selected pack directory.
- LuoSfzSampleBank selects a matching key/velocity region and calculates root-key pitch mapping.
- LuoInstrumentAudio loads the three factory packs through Android assets and SoundPool; all other catalogue entries currently use synthesized PCM fallback voices.
- Reverb, chorus and tone shaping currently affect synthesized fallback voices only, not recorded sample playback.
- MIDI tap capture/export is present, but uses fixed note duration and velocity rather than pressure-sensitive live performance data.

The next engineering steps are archive/sample checksum verification, velocity-aware performance input and SFZ crossfade support, sample playback DSP, a curated VCSL expansion, and physical-device latency/memory validation.
