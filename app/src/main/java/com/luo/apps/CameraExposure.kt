package com.luo.apps

/** Converts CameraX's discrete exposure-compensation index to its displayed EV value. */
internal fun cameraExposureIndexToEv(index: Int, stepNumerator: Int, stepDenominator: Int): Float {
    if (stepDenominator == 0) return 0f
    return index.toFloat() * stepNumerator.toFloat() / stepDenominator.toFloat()
}
