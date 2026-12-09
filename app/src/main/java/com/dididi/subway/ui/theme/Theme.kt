package com.dididi.subway.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

@Composable
fun DididiTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val c = if (dark) DarkColors else LightColors
    CompositionLocalProvider(LocalDididiColors provides c) {
        MaterialTheme(colorScheme = materialScheme(c, dark), content = content)
    }
}

object D {
    val colors: DididiColors
        @Composable @ReadOnlyComposable get() = LocalDididiColors.current
}
