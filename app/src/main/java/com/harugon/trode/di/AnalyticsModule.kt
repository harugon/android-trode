package com.harugon.trode.di

import android.content.Context
import com.harugon.trode.BuildConfig
import com.harugon.trode.analytics.Analytics
import com.harugon.trode.analytics.RemoteFlags
import com.harugon.trode.analytics.RemoteServices
import com.harugon.trode.analytics.RemoteServicesFactory
import com.harugon.trode.time.AppClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AnalyticsModule {

    /** 外部へ送る仕組み（ビルドで Firebase か「送らない」を選ぶ） */
    @Provides
    @Singleton
    fun provideRemoteServices(@ApplicationContext context: Context, flags: RemoteFlags): RemoteServices =
        RemoteServicesFactory.create(context, flags)

    /** 利用状況の計測（任意）。最初の画面で同意した人からだけ送る */
    @Provides
    @Singleton
    fun provideAnalytics(@ApplicationContext context: Context, services: RemoteServices, clock: AppClock): Analytics =
        Analytics(context, services.usage, isAvailable = BuildConfig.FIREBASE_AVAILABLE, now = clock::millis)
}
