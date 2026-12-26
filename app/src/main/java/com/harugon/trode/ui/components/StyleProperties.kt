package com.harugon.trode.ui.components

import org.maplibre.android.style.layers.PropertyValue

/**
 * レイヤーから読んで退避したプロパティを、setProperties でそのまま元へ戻せる形にする
 *
 * - 式（縮尺で変わる色など）は JSON の配列で読めるが、そのままでは MapLibre が受け付けず、上書きした値が残る。
 *   [org.maplibre.android.style.expressions.Expression] に直して渡す
 * - スタイルで指定のないプロパティは null で読める。null のまま渡すと、上書きを消して既定の値に戻る（飛ばさない）
 */
internal fun PropertyValue<*>.toRestorable(): PropertyValue<*> =
    if (isExpression) PropertyValue(name, expression) else this
