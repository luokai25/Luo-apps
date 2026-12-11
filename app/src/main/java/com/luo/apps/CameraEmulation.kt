package com.luo.apps

/**
 * A camera emulation profile describes capture/render characteristics, not a color filter.
 * Values are normalized so the renderer can map them to device-independent operations.
 */
internal data class CameraEmulationProfile(
    val id: String,
    val cameraName: String,
    val maker: String,
    val era: String,
    val lensCharacter: String,
    val saturation: Float,
    val contrast: Float,
    val warmth: Float,
    val grain: Float,
    val vignette: Float,
    val halation: Float,
    val softness: Float,
    val aspectRatio: String,
    val highlightRollOff: Float = 0.16f
) {
    init {
        require(id.isNotBlank() && cameraName.isNotBlank() && maker.isNotBlank())
        require(saturation in 0f..2f)
        require(contrast in 0.5f..1.8f)
        require(warmth in -1f..1f)
        require(grain in 0f..1f && vignette in 0f..1f)
        require(halation in 0f..1f && softness in 0f..1f)
        require(aspectRatio.matches(Regex("""\d+:\d+""")))
        require(highlightRollOff in 0f..1f)
    }
}

internal object CameraEmulationCatalog {
    val profiles = listOf(
        CameraEmulationProfile("leica-m3", "Leica M3", "Leica", "1950s–1960s", "Classic 50mm rangefinder", 0.92f, 1.12f, 0.04f, 0.12f, 0.10f, 0.04f, 0.10f, "3:2", 0.18f),
        CameraEmulationProfile("nikon-f", "Nikon F", "Nikon", "1960s", "Classic Nikkor SLR", 0.96f, 1.10f, 0.02f, 0.10f, 0.08f, 0.03f, 0.08f, "3:2", 0.14f),
        CameraEmulationProfile("canonet-ql17", "Canonet QL17", "Canon", "1960s", "40mm fast rangefinder", 0.90f, 1.08f, 0.10f, 0.16f, 0.14f, 0.06f, 0.12f, "3:2", 0.22f),
        CameraEmulationProfile("olympus-trip-35", "Olympus Trip 35", "Olympus", "1960s", "40mm zone-focus compact", 0.88f, 1.04f, 0.12f, 0.18f, 0.12f, 0.08f, 0.16f, "3:2", 0.24f),
        CameraEmulationProfile("minolta-srt101", "Minolta SRT-101", "Minolta", "1960s", "Rokkor SLR lens", 0.94f, 1.10f, 0.06f, 0.14f, 0.10f, 0.05f, 0.10f, "3:2", 0.18f),
        CameraEmulationProfile("hasselblad-500c", "Hasselblad 500C", "Hasselblad", "1960s", "Medium-format Zeiss", 1.02f, 1.14f, 0.02f, 0.08f, 0.06f, 0.03f, 0.04f, "1:1", 0.12f),
        CameraEmulationProfile("kodak-instamatic", "Kodak Instamatic", "Kodak", "1960s", "Simple fixed-focus snapshot", 0.78f, 1.02f, 0.14f, 0.28f, 0.20f, 0.12f, 0.30f, "3:2", 0.28f),
        CameraEmulationProfile("polaroid-land-100", "Polaroid Land Camera 100", "Polaroid", "1960s", "Instant-film folding lens", 0.82f, 1.02f, 0.16f, 0.08f, 0.16f, 0.18f, 0.16f, "1:1", 0.30f),
        CameraEmulationProfile("rolleiflex-2-8f", "Rolleiflex 2.8F", "Rollei", "1960s", "80mm medium-format", 0.98f, 1.12f, 0.04f, 0.10f, 0.08f, 0.04f, 0.06f, "1:1", 0.14f),
        CameraEmulationProfile("yashica-mat-124", "Yashica Mat-124", "Yashica", "1960s", "80mm TLR", 0.90f, 1.08f, 0.08f, 0.14f, 0.10f, 0.05f, 0.10f, "1:1", 0.20f),
        CameraEmulationProfile("kodak-brownie", "Kodak Brownie", "Kodak", "1900s–1960s", "Simple meniscus lens", 0.72f, 0.98f, 0.18f, 0.32f, 0.28f, 0.10f, 0.42f, "4:3", 0.32f),
        CameraEmulationProfile("agfa-isoly", "Agfa Isoly", "Agfa", "1960s", "Compact medium-format", 0.84f, 1.04f, 0.10f, 0.22f, 0.16f, 0.08f, 0.20f, "4:3", 0.24f),
        CameraEmulationProfile("canon-ae1", "Canon AE-1", "Canon", "1970s", "FD SLR lens", 1.00f, 1.10f, 0.02f, 0.12f, 0.08f, 0.04f, 0.08f, "3:2", 0.16f),
        CameraEmulationProfile("nikon-fm2", "Nikon FM2", "Nikon", "1980s", "Nikkor manual SLR", 1.02f, 1.12f, 0.00f, 0.10f, 0.06f, 0.03f, 0.06f, "3:2", 0.12f),
        CameraEmulationProfile("contax-t2", "Contax T2", "Contax", "1990s", "Sonnar compact lens", 1.08f, 1.14f, 0.02f, 0.08f, 0.08f, 0.04f, 0.04f, "3:2", 0.10f),
        CameraEmulationProfile("fuji-disposable", "Fujicolor QuickSnap", "Fujifilm", "1980s–today", "Disposable fixed lens", 0.96f, 1.08f, 0.06f, 0.24f, 0.18f, 0.10f, 0.22f, "3:2", 0.26f),
        CameraEmulationProfile("holga-120", "Holga 120", "Holga", "1980s", "Toy-camera plastic lens", 0.82f, 1.06f, 0.08f, 0.26f, 0.42f, 0.12f, 0.46f, "1:1", 0.30f),
        CameraEmulationProfile("lomo-lc-a", "Lomo LC-A", "Lomo", "1980s", "Wide Minitar lens", 1.12f, 1.20f, 0.04f, 0.20f, 0.34f, 0.08f, 0.18f, "3:2", 0.14f),
        CameraEmulationProfile("kodak-retina-iiic", "Kodak Retina IIIC", "Kodak", "1950s", "Schneider Retina rangefinder lens", 0.94f, 1.10f, 0.04f, 0.12f, 0.10f, 0.04f, 0.08f, "3:2", 0.18f),
        CameraEmulationProfile("canon-p", "Canon P", "Canon", "1950s", "LTM rangefinder lens", 0.92f, 1.12f, 0.02f, 0.12f, 0.10f, 0.04f, 0.08f, "3:2", 0.18f),
        CameraEmulationProfile("pentax-spotmatic", "Asahi Pentax Spotmatic", "Pentax", "1960s", "Takumar SLR lens", 0.98f, 1.10f, 0.02f, 0.12f, 0.08f, 0.04f, 0.08f, "3:2", 0.16f),
        CameraEmulationProfile("konica-c35", "Konica C35", "Konica", "1960s", "Hexanon 38mm compact lens", 0.92f, 1.06f, 0.08f, 0.16f, 0.12f, 0.05f, 0.12f, "3:2", 0.22f),
        CameraEmulationProfile("mamiya-c330", "Mamiya C330", "Mamiya", "1960s", "Interchangeable-lens TLR", 0.98f, 1.12f, 0.02f, 0.10f, 0.08f, 0.03f, 0.05f, "1:1", 0.12f),
        CameraEmulationProfile("polaroid-sx70", "Polaroid SX-70", "Polaroid", "1970s", "Folding SLR instant lens", 0.84f, 1.04f, 0.12f, 0.08f, 0.14f, 0.20f, 0.14f, "1:1", 0.32f),
        CameraEmulationProfile("olympus-om1", "Olympus OM-1", "Olympus", "1970s", "Zuiko compact SLR lens", 0.98f, 1.08f, 0.04f, 0.12f, 0.08f, 0.04f, 0.07f, "3:2", 0.16f),
        CameraEmulationProfile("nikon-f3", "Nikon F3", "Nikon", "1980s", "Nikkor professional SLR lens", 1.00f, 1.12f, 0.00f, 0.10f, 0.06f, 0.03f, 0.05f, "3:2", 0.12f),
        CameraEmulationProfile("fuji-klasse", "Fujifilm Klasse", "Fujifilm", "2000s", "Super EBC compact lens", 1.04f, 1.10f, 0.02f, 0.08f, 0.06f, 0.03f, 0.04f, "3:2", 0.10f),
        CameraEmulationProfile("fuji-x100", "Fujifilm X100", "Fujifilm", "2010s", "23mm fixed-lens digital", 1.06f, 1.08f, 0.00f, 0.02f, 0.04f, 0.02f, 0.02f, "3:2", 0.06f),
        CameraEmulationProfile("sony-rx100", "Sony Cyber-shot RX100", "Sony", "2010s", "Zeiss-branded compact zoom", 1.02f, 1.06f, 0.00f, 0.01f, 0.03f, 0.01f, 0.01f, "3:2", 0.05f)
    )

    fun find(id: String): CameraEmulationProfile? = profiles.firstOrNull { it.id == id }
}
