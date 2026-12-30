package com.harugon.trode.i18n

import kotlin.reflect.KProperty

/**
 * 文を含む値を、言語が変わるまで取っておく。`private val labels by localized { mapOf(…) }` のように使う。
 *
 * トップレベルや object の val に文をそのまま入れると、アプリを動かしたまま言語を変えたときに前の言語が残る。
 */
fun <T> localized(build: () -> T): Localized<T> = Localized(build)

class Localized<T>(private val build: () -> T) {
    private class Built<T>(val version: Any, val value: T)

    @Volatile
    private var built: Built<T>? = null

    operator fun getValue(thisRef: Any?, property: KProperty<*>): T {
        val version = Texts.source.version
        built?.let { if (it.version == version) return it.value }
        return build().also { built = Built(version, it) }
    }
}
