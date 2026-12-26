package com.harugon.trode.di

import android.content.Context
import com.harugon.trode.BuildConfig
import com.harugon.trode.analytics.Analytics
import com.harugon.trode.analytics.AnalyticsSinks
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

    /** 利用状況の計測（任意）。最初の画面で同意した人からだけ送る */
    @Provides
    @Singleton
    fun provideAnalytics(@ApplicationContext context: Context, clock: AppClock): Analytics =
        Analytics(context, AnalyticsSinks.create(context), isAvailable = BuildConfig.ANALYTICS_AVAILABLE, now = clock::millis)
}
