package com.harugon.trode.di

import android.content.Context
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.SettingsClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LocationModule {

    @Provides
    @Singleton
    fun provideFusedLocationProviderClient(
        @ApplicationContext context: Context
    ): FusedLocationProviderClient {
        // Googleの高性能な位置情報クライアントを作成して返します
        return LocationServices.getFusedLocationProviderClient(context)
    }

    /** 端末の位置情報の設定（「Google 位置情報の精度」など）を確かめるクライアント */
    @Provides
    @Singleton
    fun provideSettingsClient(
        @ApplicationContext context: Context
    ): SettingsClient = LocationServices.getSettingsClient(context)
}