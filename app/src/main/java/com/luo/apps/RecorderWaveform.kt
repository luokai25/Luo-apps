package com.luo.apps

import kotlin.math.sqrt

/** Converts MediaRecorder's 0..32767 peak amplitude to a perceptually smoother 0..1 bar height. */
internal fun normalizeRecorderAmplitude(amplitude: Int): Float =
    sqrt(amplitude.coerceIn(0, 32767) / 32767f)
