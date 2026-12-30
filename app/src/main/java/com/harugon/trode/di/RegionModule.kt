package com.harugon.trode.di

import android.content.Context
import com.harugon.trode.region.RegionCatalog
import com.harugon.trode.region.RegionFiles
import com.harugon.trode.region.RegionPackSource
import com.harugon.trode.region.RegionPackSourceFactory
import com.harugon.trode.region.RegionPacks
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RegionModule {
    @Provides
    @Singleton
    fun providePackSource(@ApplicationContext context: Context, catalog: RegionCatalog, scope: CoroutineScope): RegionPackSource =
        RegionPackSourceFactory.create(context, catalog, scope)

    @Provides
    fun provideRegionFiles(packs: RegionPacks): RegionFiles = packs
}
