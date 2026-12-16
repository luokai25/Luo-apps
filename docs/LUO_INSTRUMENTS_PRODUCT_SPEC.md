# Luo Instruments — Product Specification

## Product intent

Luo Instruments is a native, touch-first music studio inside Luo Apps. It lets users discover an instrument, understand its character and play notes or percussion patterns directly on the phone. It is a built-in launcher app, not a web wrapper or a link to another application.

## Experience principles

- Make the instrument itself the hero: each selection changes the visual artwork, accent palette, description, range and playable surface.
- Keep the studio calm and immersive: black/silver Liquid Glass foundations with restrained instrument-family accents.
- Let the player reach a sound quickly: searchable catalogue, family filters and one-tap instrument selection.
- Make touch interaction feel physical: piano keys depress, strings visibly react to plucks/bows, and drum pads pulse on hits.
- Keep playback local and offline after installation. The APK build includes mandatory factory sample libraries; no in-app sample download or account is required.
- Keep controls contextual and compact. Octave, master volume and tempo controls should not dominate the instrument.

## Instrument catalogue

Initial catalogue: grand piano, upright piano, electric piano, harpsichord, acoustic guitar, electric guitar, bass guitar, violin, viola, cello, concert harp, oud, sitar, concert flute, ney, clarinet, saxophone, trumpet, drum kit, tabla, darbuka, marimba, kalimba, synthesizer and drum machine.

Families:
- Keys
- Strings
- Winds
- Percussion
- Electronic

## Playback architecture and current coverage

The playback layer uses Android SoundPool for low-latency note triggering. Three catalogue entries currently use recorded, offline CC0 factory samples:
- Grand Piano — Meta Open Sound Meta Piano.
- Acoustic Guitar — Meta Open Sound Meta Nylon Guitar.
- Electric Guitar — Meta Open Sound Meta Steel Guitar.

The three factory archives are mandatory build inputs, not optional in-app downloads. The Gradle task downloads the pinned OGG release archives, extracts the OGG samples, fetches each SFZ map and license, and fails if an archive contains no OGG files. OGG assets are kept uncompressed in the APK so Android can load them through AssetFileDescriptor. Sample zones are selected from the SFZ key and velocity metadata, and note pitch is mapped relative to each region's root key within SoundPool's supported playback-rate range.

The other catalogue instruments currently use locally synthesized PCM fallback voices with instrument-specific harmonic profiles and amplitude envelopes. The current app selects the sample layer at a fixed performance velocity; expressive touch velocity, SFZ crossfade/round-robin behavior, and full SFZ opcode support are not implemented yet. Reverb, chorus and tone shaping are applied to synthesized fallback voices; recorded factory samples currently bypass those DSP effects. This distinction is intentional and must remain clear in product claims.

The engine must never perform synthesis or file I/O on the UI thread. Factory samples remain available offline after installation. The synthesized fallback remains available for instruments without a recorded factory pack and for notes outside a pack's mapped range.

## Interaction model

- Piano/electronic: two-octave keyboard with octave shift.
- Strings: tuning-aware pluck/bow lanes with note labels that match guitar, bass, violin, viola, cello, harp, oud and sitar.
- Winds: fingering pads with instrument-specific playable registers.
- Percussion: four large drum pads; marimba and kalimba use dedicated mallet-bar/tine surfaces.
- Studio controls: master volume, metronome enable and tempo adjustment, plus offline reverb, chorus and tone shaping with an explicit Apply action.
- Performance capture: record played note taps with relative timing, then export a Standard MIDI File (SMF format 0) through Android's secure share sheet.
- Current capture assigns a short fixed note duration and fixed velocity to each tap; live note-hold, pressure-sensitive velocity and a multitrack timeline are future work.
- All touch targets must remain usable on compact Android phones and landscape layouts.

## Accessibility and performance

- Every instrument and control must have a meaningful content description or label.
- Respect system font scaling and safe drawing insets.
- Release SoundPool resources when the activity leaves composition.
- Bound sample generation and cache growth; avoid generating samples on the main thread.
- Validate touch latency, overlapping notes, audio focus, interruptions, process recreation and memory use on low- and high-end devices.

## Release gates

1. Android CI compile and unit tests pass.
2. Verify all three recorded factory sample banks are present in the APK and play offline.
3. Verify synthesized fallback voices for every remaining catalogue entry.
4. Test multi-touch/polyphony, pitch mapping, audio interruptions, back navigation and resource release.
5. Test on physical Android API 26–35 devices, including compact screens and the target phone.
6. Only then mark the app device-verified.
