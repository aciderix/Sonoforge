package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Light palette — Warm porcelain daylight studio (high legibility)
val LightBackground = Color(0xFFF5F4F0)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceLow = Color(0xFFECEAE3)
val LightSurfaceHigh = Color(0xFFE2DFD6)
val LightSurfaceHighest = Color(0xFFD9D5CA)
val LightOutline = Color(0xFF8A9199)
val LightOutlineVariant = Color(0xFFD4D0C5)
val LightOnSurface = Color(0xFF14191E)
val LightOnSurfaceVariant = Color(0xFF454F59)

val LightPrimary = Color(0xFF0B6E68)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightPrimaryContainer = Color(0xFFD2EFEA)
val LightOnPrimaryContainer = Color(0xFF043835)

val LightSecondary = Color(0xFFC8552E)
val LightOnSecondary = Color(0xFFFFFFFF)
val LightSecondaryContainer = Color(0xFFFCE2D8)
val LightOnSecondaryContainer = Color(0xFF521B09)

val LightTertiary = Color(0xFF34568B)
val LightOnTertiary = Color(0xFFFFFFFF)
val LightTertiaryContainer = Color(0xFFDCE7F7)
val LightOnTertiaryContainer = Color(0xFF132645)

val LightError = Color(0xFFB3261E)
val LightOnError = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFF9DEDC)
val LightOnErrorContainer = Color(0xFF410E0B)

// Dark palette — Calm slate acoustic workbench
val DarkBackground = Color(0xFF111518)
val DarkSurface = Color(0xFF181E23)
val DarkSurfaceLow = Color(0xFF1E252B)
val DarkSurfaceHigh = Color(0xFF262F36)
val DarkSurfaceHighest = Color(0xFF303B44)
val DarkOutline = Color(0xFF7B8792)
val DarkOutlineVariant = Color(0xFF333E47)
val DarkOnSurface = Color(0xFFEFF2F4)
val DarkOnSurfaceVariant = Color(0xFFA8B3BD)

val DarkPrimary = Color(0xFF4CC9BE)
val DarkOnPrimary = Color(0xFF003733)
val DarkPrimaryContainer = Color(0xFF0E4440)
val DarkOnPrimaryContainer = Color(0xFFB9F2EC)

val DarkSecondary = Color(0xFFF08A67)
val DarkOnSecondary = Color(0xFF4E1908)
val DarkSecondaryContainer = Color(0xFF6B2A14)
val DarkOnSecondaryContainer = Color(0xFFFFDBD0)

val DarkTertiary = Color(0xFF8BB0E3)
val DarkOnTertiary = Color(0xFF102A4F)
val DarkTertiaryContainer = Color(0xFF223D66)
val DarkOnTertiaryContainer = Color(0xFFDCE7F7)

val DarkError = Color(0xFFF2B8B5)
val DarkOnError = Color(0xFF601410)
val DarkErrorContainer = Color(0xFF8C1D18)
val DarkOnErrorContainer = Color(0xFFF9DEDC)

@Immutable
data class LayerColors(
    val vocal: Color,
    val vocalContainer: Color,
    val transients: Color,
    val transientsContainer: Color,
    val noise: Color,
    val noiseContainer: Color,
    val modal: Color,
    val modalContainer: Color,
    val sub: Color,
    val subContainer: Color,
    val originalTrace: Color,
    val playhead: Color,
    val success: Color,
)

val LightLayerColors = LayerColors(
    vocal = Color(0xFF34568B),
    vocalContainer = Color(0xFFE3ECF9),
    transients = Color(0xFFC8552E),
    transientsContainer = Color(0xFFFCE6DE),
    noise = Color(0xFF9E660E),
    noiseContainer = Color(0xFFF9EED7),
    modal = Color(0xFF0B6E68),
    modalContainer = Color(0xFFD8F0EC),
    sub = Color(0xFF6E4878),
    subContainer = Color(0xFFEEE4F1),
    originalTrace = Color(0xFF88929C),
    playhead = Color(0xFFC8552E),
    success = Color(0xFF1B7A46),
)

val DarkLayerColors = LayerColors(
    vocal = Color(0xFF8BB0E3),
    vocalContainer = Color(0xFF203452),
    transients = Color(0xFFF08A67),
    transientsContainer = Color(0xFF4B2417),
    noise = Color(0xFFE6B65C),
    noiseContainer = Color(0xFF443314),
    modal = Color(0xFF4CC9BE),
    modalContainer = Color(0xFF103B38),
    sub = Color(0xFFC49AD0),
    subContainer = Color(0xFF3A2740),
    originalTrace = Color(0xFF6F7B86),
    playhead = Color(0xFFF08A67),
    success = Color(0xFF5BD18D),
)
