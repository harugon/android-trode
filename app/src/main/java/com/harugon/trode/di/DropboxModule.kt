package com.harugon.trode.di

import com.harugon.trode.BuildConfig
import com.harugon.trode.cloud.DropboxAvailability
import com.harugon.trode.cloud.DropboxContent
import com.harugon.trode.cloud.DropboxStorageFactory
import com.harugon.trode.cloud.SdkDropboxStorage
import com.harugon.trode.cloud.TimelineDropboxContent
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class DropboxModule {
    @Binds
    abstract fun bindContent(content: TimelineDropboxContent): DropboxContent

    companion object {
        @Provides
        fun provideStorageFactory(): DropboxStorageFactory =
            DropboxStorageFactory { SdkDropboxStorage(SdkDropboxStorage.readCredential(it)) }

        /** アプリのキーを入れてビルドしたときだけ送る */
        @Provides
        fun provideAvailability(): DropboxAvailability = DropboxAvailability { BuildConfig.DROPBOX_APP_KEY.isNotEmpty() }
    }
}
