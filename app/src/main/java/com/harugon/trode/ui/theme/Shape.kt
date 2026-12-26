package com.harugon.trode.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

// Material 3 Expressive Shapes
// Material 3 の段階より少し丸くする（画面の部品はここの段階を使い、角の丸さを直書きしない）。
// Expressive で増えた大きい段階（largeIncreased・extraLargeIncreased・extraExtraLarge）は、
// 大きな数字のカードや地図の上に浮かぶ部品など、目立たせたい面に使う
val Shapes = Shapes(
    // Extra small - Used for small components like chips, badges
    extraSmall = RoundedCornerShape(6.dp),

    // Small - Used for buttons, text fields, small cards
    small = RoundedCornerShape(10.dp),

    // Medium - Used for cards, dialogs
    medium = RoundedCornerShape(16.dp),

    // Large - Used for larger containers, bottom sheets
    large = RoundedCornerShape(20.dp),

    // Extra large - Used for full-screen dialogs, large sheets
    extraLarge = RoundedCornerShape(28.dp),

    // Expressive: 大きな面（統計の大きな数字のカードなど）
    largeIncreased = RoundedCornerShape(24.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp)
)
