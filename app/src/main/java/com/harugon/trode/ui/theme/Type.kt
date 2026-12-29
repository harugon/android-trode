package com.harugon.trode.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.sp
import com.harugon.trode.R

// Material 3 Typography
// Material 3 の段階をもとに、見出し・タイトルを SemiBold にして強弱をはっきりさせる

/** 数字を等幅にする（時刻・距離・時間が縦にそろう） */
private const val TABULAR_NUMBERS = "tnum"

/**
 * 改行の決まり: 日本語を文節で折り返す
 *
 * 決めないと日本語は文字の間ならどこでも折り返すので、「分かりま」「す」のように最後の1文字だけが次の行に落ちたり、
 * 「比」「較」のように言葉の途中で切れたりする。
 */
private val PhraseLineBreak = LineBreak(
    strategy = LineBreak.Strategy.HighQuality,
    strictness = LineBreak.Strictness.Strict,
    wordBreak = LineBreak.WordBreak.Phrase
)

/**
 * 大きな数字の書体（Google Sans Flex。SIL Open Font License 1.1、assets/licenses に同梱）
 *
 * 幅を少し狭め、角を少し丸めて、距離や時間の大きな数字を計器のように引き締めて見せる。
 * ファイルは数字・英字・記号だけに絞り、軸も太さ（400〜900）・幅（75〜100）・丸み（0〜100）だけ残して小さくしてある（約110KB）。
 * 日本語の文字は入っていないので、「1時間」の「時間」などは端末の書体で描かれる（文字ごとに端末の書体へ切り替わる）。
 */
@OptIn(ExperimentalTextApi::class)
val NumberFontFamily: FontFamily = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold, FontWeight.Black).map { weight ->
        Font(
            resId = R.font.google_sans_flex,
            weight = weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.width(NUMBER_WIDTH),
                FontVariation.Setting("ROND", NUMBER_ROUNDNESS)
            )
        )
    }
)

/** 大きな数字の幅（100 が標準。狭めると桁の多い数字も1行に収まりやすい） */
private const val NUMBER_WIDTH = 88f

/** 大きな数字の角の丸み（0〜100） */
private const val NUMBER_ROUNDNESS = 40f

/** 強調の段階: もとの段階を太くする（Expressive の …Emphasized） */
private fun TextStyle.emphasized(weight: FontWeight = FontWeight.Bold) = copy(fontWeight = weight)

private val baseTypography = Typography(
    // Display styles - Large, prominent text
    displayLarge = TextStyle(
        // display の段階は大きな数字（年のまとめ・統計の合計）にだけ使うので、数字の書体にする
        fontFamily = NumberFontFamily,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Normal,
        fontSize = 57.sp,
        lineHeight = 64.sp,
        letterSpacing = (-0.25).sp
    ),
    displayMedium = TextStyle(
        // display の段階は大きな数字（年のまとめ・統計の合計）にだけ使うので、数字の書体にする
        fontFamily = NumberFontFamily,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Normal,
        fontSize = 45.sp,
        lineHeight = 52.sp,
        letterSpacing = 0.sp
    ),
    displaySmall = TextStyle(
        // display の段階は大きな数字（年のまとめ・統計の合計）にだけ使うので、数字の書体にする
        fontFamily = NumberFontFamily,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Normal,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = 0.sp
    ),

    // Headline styles - High emphasis text
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = 0.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = 0.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.sp
    ),

    // Title styles - Medium emphasis text
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),

    // Body styles - Long form text
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp
    ),

    // Label styles - Small text for components
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontFeatureSettings = TABULAR_NUMBERS,
        lineBreak = PhraseLineBreak,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
)

// Material 3 Expressive: 強調の段階（大きな数字・選ばれた項目・ボタンなど、目立たせたい文字に使う）
val Typography = baseTypography.copy(
    displayLargeEmphasized = baseTypography.displayLarge.emphasized(),
    displayMediumEmphasized = baseTypography.displayMedium.emphasized(),
    displaySmallEmphasized = baseTypography.displaySmall.emphasized(),
    headlineLargeEmphasized = baseTypography.headlineLarge.emphasized(),
    headlineMediumEmphasized = baseTypography.headlineMedium.emphasized(),
    headlineSmallEmphasized = baseTypography.headlineSmall.emphasized(),
    titleLargeEmphasized = baseTypography.titleLarge.emphasized(),
    titleMediumEmphasized = baseTypography.titleMedium.emphasized(),
    titleSmallEmphasized = baseTypography.titleSmall.emphasized(),
    bodyLargeEmphasized = baseTypography.bodyLarge.emphasized(FontWeight.Medium),
    bodyMediumEmphasized = baseTypography.bodyMedium.emphasized(FontWeight.Medium),
    bodySmallEmphasized = baseTypography.bodySmall.emphasized(FontWeight.Medium),
    labelLargeEmphasized = baseTypography.labelLarge.emphasized(),
    labelMediumEmphasized = baseTypography.labelMedium.emphasized(),
    labelSmallEmphasized = baseTypography.labelSmall.emphasized()
)
