package com.harugon.trode.i18n

import android.app.LocaleManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import com.harugon.trode.R
import java.util.Locale
import java.util.ServiceLoader

/**
 * 画面に出す文の取り出し口。文は res/values（英語）と res/values-ja（日本語）の texts.xml に置く。
 *
 * 文は画面のほか、ViewModel・通知・ウィジェット・書き出しでも作る。Context を渡し回さなくてよいように、
 * アプリの起動時に受け取った資源から取り出す（[Texts.install]）。端末やアプリの言語が変わると、次に取り出すときから変わる。
 */
object Texts {
    @Volatile
    private var installed: Source? = null

    /** 資源がないとき（端末のない単体テスト）の取り出し先 */
    private val fallback: Source by lazy {
        ServiceLoader.load(Source::class.java, Source::class.java.classLoader).firstOrNull()
            ?: error("Texts.install を呼ぶ前に文を取り出しました")
    }

    internal val source: Source get() = installed ?: fallback

    fun install(context: Context) {
        installed = ResourceSource(context)
    }

    /** テストで、[install] する前に戻す */
    internal fun reset() {
        installed = null
    }

    /** 文の取り出し先 */
    interface Source {
        /** 言語が変わったかを見分けるための値 */
        val version: Any

        fun text(@StringRes id: Int, args: Array<out Any?>): String

        fun count(@PluralsRes id: Int, count: Int, args: Array<out Any?>): String
    }

    /**
     * 「アプリの言語」（端末の設定で、アプリごとに選ぶ言語）を決めていれば、その言語の資源から取り出す。
     *
     * 決めた言語は、画面を閉じると [context] の資源からは消え、端末の言語に戻る。記録中の通知など、画面がない間に
     * 作る文まで変わらないよう、決めた言語を自分で覚えておく（問い合わせはプロセスをまたぐので、変わりうるときだけする）。
     */
    private class ResourceSource(private val context: Context) : Source, ComponentCallbacks {
        @Volatile
        private var chosen: Resources? = chosenResources()

        private val resources: Resources get() = chosen ?: context.resources

        init {
            context.registerComponentCallbacks(this)
        }

        private fun chosenResources(): Resources? {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales ?: return null
            if (locales.isEmpty) return null
            return context.createConfigurationContext(Configuration().apply { setLocales(locales) }).resources
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            chosen = chosenResources()
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit

        override val version: Any get() = resources.configuration.locales

        // 差し込む値がないときに書式として読むと、文の中の % で落ちる
        override fun text(id: Int, args: Array<out Any?>): String =
            if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)

        override fun count(id: Int, count: Int, args: Array<out Any?>): String =
            resources.getQuantityString(id, count, *args)
    }
}

/** 今の言語の文 */
fun txt(@StringRes id: Int, vararg args: Any?): String = Texts.source.text(id, args)

/** 数で形が変わる文（英語の単数と複数など） */
fun txtCount(@PluralsRes id: Int, count: Int, vararg args: Any?): String = Texts.source.count(id, count, args)

/** 日付や曜日を書くときの言語。画面の文に合わせる（文を用意していない言語の端末では英語） */
fun textLocale(): Locale = if (isJapaneseText()) Locale.JAPAN else Locale.ENGLISH

/** 画面の文が日本語か */
fun isJapaneseText(): Boolean = txt(R.string.text_language) == Locale.JAPANESE.language

/** 月の書き方（日本語は「1」で、後ろに「月」が付く。英語は「Jan」） */
fun monthText(month: Int): String =
    if (isJapaneseText()) month.toString()
    else java.time.Month.of(month).getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH)
