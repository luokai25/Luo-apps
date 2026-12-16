# Luo Instruments — Sample Library Sources & Licensing

## Shipping policy
Luo Instruments ships exactly two instruments: Grand Piano and Acoustic Guitar. Only sample collections whose exact collection license permits redistribution in a commercial Android application may be bundled. Prefer CC0 / public-domain sources. Preserve each collection's license, source URL, pinned release, sample map and source metadata.

## Factory sample packs
Both factory packs are from Meta Open Sound:
- Repository: https://github.com/facebookincubator/Meta-open-sound
- Grand Piano: Meta Piano, individually marked CC0 1.0.
- Acoustic Guitar: Meta Nylon Guitar, individually marked CC0 1.0.
- Release archives are mandatory bundled assets; no optional in-app sample downloads are used.
- The Meta Steel Guitar pack is not included.
- VCSL Marimba and Darbuka packs are not included.
- The repository's Oculus Audio Pack is CC BY 4.0 and is not included.

## Build and runtime requirements
1. Download only the pinned Meta Piano and Meta Nylon Guitar OGG release archives.
2. Preserve the upstream SFZ maps and license files alongside each pack.
3. Validate extracted sample filenames and ensure every SFZ sample reference resolves within its pack directory.
4. Keep OGG assets uncompressed for direct AssetFileDescriptor loading.
5. Load only the selected instrument's sample zones and cache shared decoded sample IDs.
6. Use root-key pitch mapping only within the SFZ region's declared key range.
7. Keep synthesized fallback available only for notes outside the mapped sample range.
8. Keep sample loading and any decompression off the UI thread.
9. Measure APK size, memory, sample-load time and polyphony on low-memory Android devices.

## Current implementation boundary
- LuoSfzParser reads global, group and region key/velocity mappings and resolves paths only within the selected pack.
- LuoSfzSampleBank selects a matching region and calculates root-key pitch mapping.
- LuoInstrumentAudio loads the Meta Piano and Meta Nylon Guitar packs through Android assets and SoundPool.
- Reverb, chorus and tone shaping currently affect synthesized fallback voices, not recorded factory samples.
- MIDI capture/export is available; piano supports pressure-sensitive velocity and held-note duration. Guitar note-duration behavior remains a separate improvement.

## Future quality work
Prioritize better Piano and Acoustic Guitar sample coverage, velocity-layer transitions where source metadata supports them, sample playback DSP, guitar string/fret gesture accuracy, low-latency polyphony and physical-device validation. Do not expand the instrument catalogue.
