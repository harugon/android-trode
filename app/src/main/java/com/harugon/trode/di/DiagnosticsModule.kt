package com.harugon.trode.di

import com.harugon.trode.analytics.RemoteServices
import com.harugon.trode.diagnostics.RemoteCrashReporter
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DiagnosticsModule {

    /** 外部へのクラッシュ送信（任意。ユーザーが設定で同意したときだけ） */
    @Provides
    @Singleton
    fun provideRemoteCrashReporter(services: RemoteServices): RemoteCrashReporter = services.crashes
}
