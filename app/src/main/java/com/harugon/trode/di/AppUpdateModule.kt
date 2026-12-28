package com.harugon.trode.di

import android.content.Context
import com.harugon.trode.analytics.RemoteServices
import com.harugon.trode.update.AppUpdateSinks
import com.harugon.trode.update.AppUpdates
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppUpdateModule {

    /** アプリ内更新（任意）。google-services.json を置いた配布版だけ動く */
    @Provides
    @Singleton
    fun provideAppUpdates(@ApplicationContext context: Context, services: RemoteServices): AppUpdates =
        AppUpdateSinks.create(context, services::prepareForUpdates)
}
