# Luo Instruments — Product Specification

## Product intent
Luo Instruments is a focused, native, touch-first music studio with exactly two instruments: Grand Piano and Acoustic Guitar. It is not a general-purpose instrument catalogue. The two instruments receive the depth, sound quality and interaction polish that would otherwise be spread across many unfinished instrument prototypes.

## Experience principles
- Open directly into a beautiful, playable instrument room.
- Keep the instrument itself dominant; avoid crowded controls and unnecessary categories.
- Use a premium black, silver and restrained material-led visual language.
- Make touch feel physical: piano keys depress with multi-touch and pressure response; guitar strings visibly react to plucks and fret positions.
- Work offline after installation. Factory sample packs are mandatory bundled assets.
- Keep controls compact and contextual: octave, master volume, tempo, metronome, recording and sound shaping.

## Supported instruments
1. Grand Piano — full-range mapped piano samples, multi-touch keyboard, octave navigation, pressure-sensitive velocity and MIDI note duration.
2. Acoustic Guitar — six-string standard tuning, fret positions, per-string note mapping, pluck gestures and realistic decay.

No electric guitar, bass, orchestral strings, winds, percussion, mallets or synthesizer catalogue entries are shipped. Do not add more instruments without an explicit product decision.

## Audio architecture
- Android SoundPool provides low-latency playback.
- Grand Piano uses the Meta Open Sound Meta Piano CC0 factory pack.
- Acoustic Guitar uses the Meta Open Sound Meta Nylon Guitar CC0 factory pack.
- The Meta Steel Guitar pack and all VCSL packs are excluded from the product build.
- SFZ maps define key, velocity, root-key and sample-file regions. Runtime sample loading must validate paths and load only the selected instrument's bank.
- Keep original source licenses, maps and source metadata with each bundled pack.
- The build may use lossless compression and cache extraction. Never downsample or lossy-re-encode samples just to reduce APK size.
- Synthesized fallback voices may cover notes outside a sample map, but must not replace mapped recordings silently.
- Reverb, chorus and tone shaping currently affect synthesized fallback voices; recorded samples bypass those DSP effects until a tested sample-processing path is implemented.

## Interaction model
### Piano
- Responsive multi-touch keyboard with correct white/black-key geometry.
- Octave shift with a compact control.
- Pressure-aware velocity and accurate press/release timing for MIDI recording.
- Clear active-key feedback without excessive visual effects.

### Guitar
- Six clearly separated strings with standard E2–A2–D3–G3–B3–E4 tuning.
- Fretboard positions map to the correct MIDI pitches for each string.
- Pluck gesture triggers a note; moving between frets must not accidentally create repeated plucks.
- String and fret feedback should remain clear on compact phone displays.

### Shared studio
- Master volume, metronome and tempo.
- Optional reverb, chorus and tone shaping with clear indication of which playback path they affect.
- Record performance and export Standard MIDI File (SMF format 0).
- Keep controls usable in portrait and landscape layouts.

## Visual direction
- Piano room: polished ebony, ivory keytops, subtle metal trim, realistic key spacing and refined lighting.
- Guitar room: natural wood, dark fingerboard, six strings, accurate fret spacing, bridge and tuning details.
- Avoid generic instrument artwork or unrelated instrument selector categories.
- Use restrained motion that reinforces touch and instrument response rather than decorative animation.

## Accessibility and performance
- Every key, string, fret and control has a meaningful content description or label.
- Respect system font scaling and safe drawing insets.
- Release SoundPool resources when the activity leaves composition.
- Keep audio loading and decompression off the UI thread.
- Cache extracted samples by asset path and app version.
- Validate multi-touch/polyphony, pitch mapping, audio focus, interruptions, process recreation and memory use on low- and high-end Android devices.

## Release gates
1. Android CI compile and unit tests pass.
2. Only the Piano and Acoustic Guitar sample packs are present in the APK.
3. Every SFZ-mapped sample path resolves and representative samples decode through SoundPool.
4. Piano pressure, multi-touch and MIDI note duration pass tests.
5. Guitar string/fret pitch mapping and pluck gesture behavior pass tests.
6. Test on physical Android API 26–35 devices, including compact screens and the target phone.
7. Do not mark the app device-verified until physical-device validation is complete.
