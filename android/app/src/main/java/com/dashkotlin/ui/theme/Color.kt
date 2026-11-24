package com.dashkotlin.ui.theme

import androidx.compose.ui.graphics.Color

// Material You will override these on Android 12+, but these are fallback colors
val Teal200 = Color(0xFF80CBC4)
val Teal500 = Color(0xFF009688)
val Teal700 = Color(0xFF00796B)
val Cyan200 = Color(0xFF80DEEA)
val Cyan400 = Color(0xFF26C6DA)

// Temperature colors
val TempCold = Color(0xFF4FC3F7)    // < 40°C — blue
val TempGood = Color(0xFF66BB6A)    // < 60°C — green
val TempWarm = Color(0xFFFFCA28)    // < 80°C — yellow
val TempHot = Color(0xFFEF5350)     // >= 80°C — red

// Card backgrounds
val CardDark = Color(0xFF1E1E2E)
val SurfaceDark = Color(0xFF121218)

fun tempColor(temp: Float?): Color {
    if (temp == null) return Color.Gray
    return when {
        temp < 40f -> TempCold
        temp < 60f -> TempGood
        temp < 80f -> TempWarm
        else -> TempHot
    }
}

fun loadColor(load: Float?): Color {
    if (load == null) return Color.Gray
    return when {
        load < 60f -> TempGood
        load < 85f -> TempWarm
        else -> TempHot
    }
}
