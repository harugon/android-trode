package com.harugon.trode.widget

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.glance.GlanceTheme
import androidx.glance.material3.ColorProviders
import com.harugon.trode.ui.theme.DarkColorScheme
import com.harugon.trode.ui.theme.LightColorScheme

/** 経路のウィジェットの配色（アプリの画面と同じ。端末のライト・ダークに合わせる） */
@Composable
internal fun RouteWidgetTheme(content: @Composable () -> Unit) =
    GlanceTheme(colors = ColorProviders(light = LightColorScheme, dark = DarkColorScheme), content = content)

/** 記録の状態のウィジェットの配色（道しるべのテープ。ピンクの地に、土の色の文字とアイコン） */
@Composable
internal fun StatusWidgetTheme(content: @Composable () -> Unit) =
    GlanceTheme(colors = ColorProviders(light = LightColorScheme.onTape(), dark = DarkColorScheme.onTape()), content = content)

/**
 * テープの地に載せる配色
 *
 * ピンクの上では色で状態を分けても読みにくいので、文字とアイコンはどれも濃い色にし、状態はアイコンの形と文言で伝える
 * （警告だけは濃い赤にする）。
 */
private fun ColorScheme.onTape(): ColorScheme = copy(
    surface = primaryContainer,
    surfaceVariant = primaryContainer,
    background = primaryContainer,
    primary = onPrimaryContainer,
    tertiary = onPrimaryContainer,
    error = OnTapeError,
    onBackground = onPrimaryContainer,
    onSurface = onPrimaryContainer,
    onSurfaceVariant = OnTapeVariant
)

private val OnTapeVariant = Color(0xFF4A1D2C)
private val OnTapeError = Color(0xFF5E0014)
