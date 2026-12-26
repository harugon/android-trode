package com.harugon.trode.di

import com.harugon.trode.time.AppClock
import com.harugon.trode.time.SystemAppClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object ClockModule {

    /** 今の時刻・タイムゾーン・起動からの経過時間の読み方（AppClock）。本番は端末のシステム時計 */
    @Provides
    fun provideClock(): AppClock = SystemAppClock
}
