# Luo Instruments — Product Specification

## Product intent

Luo Instruments is a native, touch-first music studio inside Luo Apps. It lets users discover an instrument, understand its character and play notes or percussion patterns directly on the phone. It is a built-in launcher app, not a web wrapper or a link to another application.

## Experience principles

- Make the instrument itself the hero: each selection changes the visual artwork, accent palette, description, range and playable surface.
- Keep the studio calm and immersive: black/silver Liquid Glass foundations with restrained instrument-family accents.
- Let the player reach a sound quickly: searchable catalogue, family filters and one-tap instrument selection.
- Make touch interaction feel physical: piano keys depress, strings visibly react to plucks/bows, and drum pads pulse on hits.
- Keep playback local and offline after installation. Factory sample libraries are mandatory build inputs; no in-app sample download or account is required.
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

The playback layer uses Android SoundPool for low-latency note triggering. Five catalogue entries currently use recorded, offline CC0 factory samples:

- Grand Piano — Meta Open Sound Meta Piano.
- Acoustic Guitar — Meta Open Sound Meta Nylon Guitar.
- Electric Guitar — Meta Open Sound Meta Steel Guitar.
- Marimba — curated Versilian Community Sample Library (VCSL) samples, with ten recorded root-key zones and three velocity layers.
- Darbuka — curated VCSL samples, with five separate percussion pads, two velocity layers and two round-robin takes per hit.

The three Meta Open Sound OGG archives are mandatory build inputs. The two curated VCSL packs add 34,538,938 bytes of WAV samples; only the selected Marimba and Darbuka files are downloaded from a pinned VCSL commit, not the multi-gigabyte VCSL archive. The build verifies each selected VCSL file against its Git blob SHA-1 before bundling it. OGG assets remain uncompressed for direct AssetFileDescriptor loading. WAV assets are copied to app-private cache files before SoundPool loads them. APK compression is under active verification: the v1.0.634 artifact inspection found that WAV entries were still stored uncompressed, so no package-size saving is claimed until a later APK proves WAV entries are deflated and cache extraction passes instrumentation tests.

SFZ zones are selected from key and velocity metadata at a fixed performance velocity of 96. Root-key pitch mapping is applied within SoundPool's supported playback-rate range. The Darbuka alternates between its two matching round-robin takes for each hit; its currently selected velocity layer is fixed. Repeated notes that map to the same recorded sample share one decoded SoundPool sample ID, avoiding duplicate memory loads. The metronome uses a dedicated short click sample rather than a pitched note from the selected instrument.

The other catalogue instruments currently use locally synthesized PCM fallback voices with instrument-specific harmonic profiles and amplitude envelopes. Expressive touch velocity, velocity-layer switching, SFZ crossfade and full SFZ opcode support are not implemented yet; round-robin playback is currently limited to the two Darbuka takes. Reverb, chorus and tone shaping are applied to synthesized fallback voices; recorded factory samples currently bypass those DSP effects. This distinction is intentional and must remain clear in product claims.

The engine must never perform synthesis or file I/O on the UI thread. Factory samples remain available offline after installation. The synthesized fallback remains available for instruments without a recorded factory pack and for notes outside a pack's mapped range.

## Interaction model

- Piano/electronic: two-octave keyboard with octave shift.
- Fretted strings: instrument-tuned fretboard positions for acoustic/electric guitar, bass and sitar.
- Fretless strings: continuous string lanes for violin, viola, cello and oud; concert harp has a separate vertical string-plucking surface.
- Winds: instrument-body and fingering-hole prototype plus note-range strip; fingering maps remain a correctness task and are not yet claimed as authentic.
- Percussion: dedicated darbuka Doum/Tek/Ka/Slap zones, separate tabla bol surfaces, and spatially grouped drum-kit/drum-machine pads. Marimba bars and kalimba tines use distinct mallet surfaces.
- Studio controls: master volume, dedicated metronome enable and tempo adjustment, plus offline reverb, chorus and tone shaping with an explicit Apply action for synthesized voices.
- Performance capture: record played note taps with relative timing, then export a Standard MIDI File (SMF format 0) through Android's secure share sheet.
- Current capture assigns a short fixed note duration and fixed velocity to each tap; live note-hold, pressure-sensitive velocity and a multitrack timeline are future work.
- All touch targets must remain usable on compact Android phones and landscape layouts.


## Instrument-room visual redesign

The instrument workspace is being rebuilt around dedicated instrument rooms rather than a generic music-app dashboard. The selected instrument owns the screen: the catalogue rail is compact, search is optional, and performance controls remain secondary until explicitly opened.

Visual identity is material-led and instrument-specific, not inherited from Luo Apps' general blue accent:
- Grand piano, upright piano and harpsichord use polished ebony, ivory keytops and restrained brass trim.
- Acoustic strings use natural wood, dark fingerboards, visible strings, frets or bridges, and instrument-specific proportions.
- Violin-family instruments use warm carved wood, a long fingerboard, bridge and bow-oriented interaction.
- Winds use metal or wood tube finishes and finger-hole/key layouts.
- Darbuka and tabla use skin, shell and rim details with distinct named playing zones.
- Marimba and kalimba use wooden bars or metal tines on resonant bodies.
- Synthesizer and drum machine use a hardware control-panel language with waveform display, knobs and step controls.

The first implementation adds bespoke Compose/Canvas instrument artwork and distinct playable surfaces for strings, winds, percussion, mallets and synth. These are an initial vector-rendered pass, not photographic 3D models; they must be visually reviewed on-device and iterated until proportions, material cues and playing behavior read clearly as the real instrument. Do not claim photorealism or physical-model accuracy until validated.

## Redesign acceptance criteria

- Every catalogue instrument must have its own correct silhouette, material palette, proportions and interaction model; sharing an audio engine is fine, sharing one generic instrument surface is not.
- Piano keys must retain real white/black-key geometry and multi-touch response.
- Guitar, bass, oud and sitar surfaces must show separate strings, fret positions and the selected instrument's tuning. Bowed strings must not be presented as fretted guitars.
- Winds must use coherent instrument-specific key/fingering layouts; the current generic hole-count mapping is a prototype and must be replaced with tested fingering maps before being described as accurate.
- Darbuka must clearly distinguish Doum, Tek, Ka and Slap playing zones; tabla must distinguish Dayan and Bayan techniques; drum kit pieces must be spatially recognizable.
- Marimba bars and kalimba tines must have distinct geometry and note mapping.
- Synthesizer controls must visibly communicate oscillator, filter, envelope and modulation roles.
- Keep the instrument artwork and play surface dominant; keep search, recording, export and sound-shaping controls compact and contextual.
- Preserve sample assets and sample playback quality during UI work. Package-size optimization must use lossless compression, deduplication or asset packaging improvements; do not downsample or lossy-re-encode factory recordings merely to reduce APK size.

## Accessibility and performance

- Every instrument and control must have a meaningful content description or label.
- Respect system font scaling and safe drawing insets.
- Release SoundPool resources when the activity leaves composition.
- Cache shared sample files by asset path so multiple mapped notes do not duplicate decoded audio in memory; compressed WAV source assets are extracted to app-private cache before SoundPool loading.
- Bound sample generation and cache growth; avoid generating samples on the main thread.
- Validate touch latency, overlapping notes, audio focus, interruptions, process recreation and memory use on low- and high-end devices.

## Release gates

1. Android CI compile and unit tests pass.
2. Verify every SFZ-mapped sample path in all five factory banks exists in the APK, then decode a representative sample from each bank through SoundPool.
3. Verify synthesized fallback voices for every remaining catalogue entry.
4. Test multi-touch/polyphony, pitch mapping, audio interruptions, back navigation and resource release.
5. Test on physical Android API 26–35 devices, including compact screens and the target phone.
6. Only then mark the app device-verified.
