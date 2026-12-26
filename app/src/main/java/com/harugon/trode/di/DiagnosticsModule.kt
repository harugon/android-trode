package com.harugon.trode.di

import com.harugon.trode.diagnostics.RemoteCrashReporter
import com.harugon.trode.diagnostics.RemoteCrashReporters
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DiagnosticsModule {

    /** 外部へのクラッシュ送信（ビルドで Sentry か「送らない」を選ぶ。RemoteCrashReporters） */
    @Provides
    @Singleton
    fun provideRemoteCrashReporter(): RemoteCrashReporter = RemoteCrashReporters.create()
}
