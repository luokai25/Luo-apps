# Luo Instruments — Product Specification

## Product intent

Luo Instruments is a native, touch-first music studio inside Luo Apps. It lets users discover an instrument, understand its character and play notes or percussion patterns directly on the phone. It is a built-in launcher app, not a web wrapper or a link to another application.

## Experience principles

- Make the instrument itself the hero: each selection changes the visual artwork, accent palette, description, range and playable surface.
- Keep the studio calm and immersive: black/silver Liquid Glass foundations with restrained instrument-family accents.
- Let the player reach a sound quickly: searchable catalogue, family filters and one-tap instrument selection.
- Make touch interaction feel physical: piano keys depress, strings visibly react to plucks/bows, and drum pads pulse on hits.
- Keep playback local and offline after installation. The APK includes factory piano and guitar sample libraries; no in-app sample download or account is required.
- Keep controls contextual and compact. Octave, master volume and tempo controls should not dominate the instrument.

## Instrument catalogue

Initial catalogue: grand piano, upright piano, electric piano, harpsichord, acoustic guitar, electric guitar, bass guitar, violin, viola, cello, concert harp, oud, sitar, concert flute, ney, clarinet, saxophone, trumpet, drum kit, tabla, darbuka, marimba, kalimba, synthesizer and drum machine.

Families:
- Keys
- Strings
- Winds
- Percussion
- Electronic

## Playback architecture

The playback layer generates short, instrument-specific PCM tones locally and loads them into Android SoundPool for low-latency polyphonic triggering. Harmonic profiles and amplitude envelopes vary by instrument. A lightweight offline DSP stage applies adjustable reverb, chorus and tone shaping before samples are loaded. Applying a new sound-shaping preset regenerates the selected instrument's cache on an IO dispatcher. The engine must never perform synthesis or file I/O on the UI thread.

This is a synthesizer foundation, not a claim that the tones are studio-recorded acoustic samples. Future work may add licensed sample packs, velocity layers, sustain/release envelopes, pitch bend, live note-hold capture, loop arrangement and a full multitrack timeline.

## Interaction model

- Piano/electronic: two-octave keyboard with octave shift.
- Strings: tuning-aware pluck/bow lanes with note labels that match guitar, bass, violin, viola, cello, harp, oud and sitar.
- Winds: fingering pads with instrument-specific playable registers.
- Percussion: four large drum pads; marimba and kalimba use dedicated mallet-bar/tine surfaces.
- Studio controls: master volume, metronome enable and tempo adjustment, plus offline reverb, chorus and tone shaping with an explicit Apply action.
- Performance capture: record played note taps with relative timing, then export a Standard MIDI File (SMF format 0) through Android's secure share sheet.
- MIDI export preserves pitch, velocity, tempo and note timing. The current capture mode assigns a short fixed note duration to each tap; live note-hold recording is a later refinement.
- All touch targets must remain usable on compact Android phones and landscape layouts.

## Accessibility and performance

- Every instrument and control must have a meaningful content description or label.
- Respect system font scaling and safe drawing insets.
- Release SoundPool resources when the activity leaves composition.
- Bound sample generation and cache growth; avoid generating samples on the main thread.
- Validate touch latency, overlapping notes, audio focus, interruptions, process recreation and memory use on low- and high-end devices.

## Release gates

1. Android CI compile and unit tests pass.
2. Verify the activity is reachable from the icon-only launcher and obeys AppLock routing.
3. Verify every catalogue entry selects and plays its corresponding tone profile.
4. Verify all mandatory sample assets are present in the APK and that piano/guitar sampled notes play offline; test fallback voices for the remaining catalogue.\n5. Test multi-touch/polyphony, audio interruptions, back navigation and resource release.
5. Test on physical Android API 26–35 devices, including compact screens and the user's target phone.
6. Only then mark the app device-verified.
