# Luo Instruments — Sample Library Sources & Licensing

## Shipping policy

Luo Instruments may bundle or download only sample collections whose individual collection license explicitly permits redistribution inside a commercial Android application. Prefer CC0 / public-domain collections for factory sound packs. Do not assume that a whole repository has one license: inspect the exact collection's LICENSE, manifest and sample-map metadata before importing any audio.

Keep each imported pack's original license text, source URL, release tag, SHA-256 manifest and instrument mapping alongside the assets. Do not re-encode or trim samples until the source license and its file-level terms have been checked.

## Approved candidates for technical evaluation

### Meta Open Sound — CC0 instrument collections

- Repository: https://github.com/facebookincubator/Meta-open-sound
- Collection licenses are explicit and collection-specific. The Meta Piano, Meta Nylon Guitar and Meta Steel Guitar instrument collections are CC0 1.0.
- The project provides SFZ maps, note/velocity metadata, OGG preview archives and 24-bit / 48 kHz WAV release archives.
- OGG archive sizes observed from the upstream GitHub releases:
  - Meta Piano: 48,182,366 bytes.
  - Meta Nylon Guitar: 16,483,193 bytes.
  - Meta Steel Guitar: 25,440,465 bytes.
- Factory inclusion: Meta Piano, Meta Nylon Guitar and Meta Steel Guitar are mandatory bundled factory libraries, not optional downloads. Their OGG archives total approximately 90.5 MB before APK packaging. Every Android build downloads the pinned release archives, verifies that each contains OGG samples, extracts the note samples and bundles them in the APK. The piano backs Grand Piano; nylon guitar backs Acoustic Guitar; steel guitar backs Electric Guitar.
- The repository's Oculus Audio Pack is CC BY 4.0, not CC0. It must not be treated as attribution-free; do not include it in the first factory pack.

### Versilian Community Sample Library (VCSL)

- Official page: https://versilian-studios.com/vcsl/
- The official page states that VCSL is released under Creative Commons Zero (CC0).
- It covers orchestral, world and experimental instruments and supplies SFZ patches with WAV samples.
- Candidate use: optional orchestral/world expansion packs after a curated subset has been mapped and tested on Android.

## Integration requirements before shipping any sample pack

1. Verify the exact upstream release tag and each collection's LICENSE file.
2. Download the original SFZ map and sample archive; verify upstream SHA-256 checksums where provided.
3. Parse SFZ regions into explicit note, velocity, root-key and sample-file mappings. Reject paths that escape the pack directory.
4. Store extracted packs in app-private storage. Do not request broad file-system access.
5. Load only the selected instrument's sample zones; use nearest-root pitch mapping only within a declared region.
6. Add round-robin and velocity-layer selection only when the source metadata supports it.
7. Preserve source licenses and manifests in an in-app Credits / Sound Library details screen.
8. Keep the synthesized fallback available for offline play and for notes outside a pack's supported range.
9. Measure pack size, memory, sample-load time and polyphony on low-memory Android devices before making a pack available.

## Current implementation boundary

A first SFZ parser foundation is now present in the app source. It reads global, group and region key/velocity mappings, ignores unsupported opcodes rather than executing them, and resolves sample paths only when they remain inside the selected pack directory. It is covered by unit tests. This is not yet a pack downloader or an active sample playback engine.

The built-in voices remain locally synthesized. The current app now has offline reverb, chorus and tone shaping plus note-tap MIDI export. The CC0 libraries above are researched candidates, not yet imported or playable in Luo Instruments. The next engineering step is a secure SFZ/sample-pack loader and optional pack installer, followed by curated piano and guitar packs.
