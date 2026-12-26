package com.harugon.trode.di

import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CoroutineModule {

    /**
     * アプリ全体で使う CoroutineScope（住所・施設名の補完、記録の処理などの裏の処理）
     *
     * 捕まえ損ねた例外があっても、ログに残すだけでプロセスを落とさない（同じプロセスで動いている
     * 記録のサービスまで止まり、記録に空白ができるため）。各処理でも例外は捕まえる。
     */
    @Provides
    @Singleton
    fun provideApplicationScope(): CoroutineScope {
        val handler = CoroutineExceptionHandler { _, e -> Log.e("ApplicationScope", "処理されなかった例外", e) }
        return CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)
    }
}
