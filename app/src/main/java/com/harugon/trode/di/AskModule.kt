package com.harugon.trode.di

import com.harugon.trode.ask.GeminiNanoModel
import com.harugon.trode.ask.QuestionModel
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class AskModule {
    @Binds
    abstract fun bindModel(model: GeminiNanoModel): QuestionModel
}
