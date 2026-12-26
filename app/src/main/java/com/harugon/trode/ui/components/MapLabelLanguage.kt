package com.harugon.trode.ui.components

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer

internal fun Style.applyLabelLanguage(fields: List<String>) {
    if (fields.isEmpty()) return
    val names = fields.map { Expression.get(it) }
    val label = names.singleOrNull() ?: Expression.coalesce(*names.toTypedArray())
    for (layer in layers.filterIsInstance<SymbolLayer>()) {
        val field = layer.textField
        if (field.isExpression && field.expression?.toArray()?.isNameLabel() == true) {
            layer.setProperties(PropertyFactory.textField(label))
        }
    }
}

// Mapbox の coalesce と Liberty のラテン文字・現地文字の併記に対応する。
// 道路番号や標高などを組み合わせたラベルは元の式を保つ。
private val nameField = Regex("name([_:]([a-z]{2,3}(-[A-Za-z]+)?|latin|nonlatin))?")

internal fun Array<*>.isNameLabel(): Boolean = when (firstOrNull()) {
    "get" -> size == 2 && nameField.matches(this[1] as? String ?: "")
    "format" -> size == 3 && (this[2] as? Map<*, *>)?.isEmpty() == true &&
        (this[1] as? Array<*>)?.isNameLabel() == true
    "to-string", "string", "coalesce", "concat" ->
        drop(1).any { it is Array<*> } && drop(1).all {
            (it is String && it.isBlank()) || (it is Array<*> && it.isNameLabel())
        }
    "case" -> size == 4 && (this[1] as? Array<*>)?.contentEquals(arrayOf("has", "name:nonlatin")) == true &&
        (this[2] as? Array<*>)?.isNameLabel() == true && (this[3] as? Array<*>)?.isNameLabel() == true
    else -> false
}
