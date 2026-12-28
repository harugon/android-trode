package com.harugon.trode.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.harugon.trode.backup.BackupFormat
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.DatabaseGate
import com.harugon.trode.data.local.WifiTrialDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase {
        // 本当の DB のファイルを開いてはいけないときは開かない。空の仮の DB で起動し、画面で理由を案内する
        // - 復元に失敗して元のデータに戻しきれなかった（DB 本体と WAL が揃っていないかもしれない）
        // - 端末の DB がこのアプリより新しい版（古い版を上書きで入れた。Room は下げられずに落ちる）
        if (DatabaseGate.isBlocked(context)) {
            return Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        }
        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            BackupFormat.DATABASE_NAME
        )
            // WALモード: デフォルトのジャーナルモードより書き込み耐久性が高い
            // - 書き込み中にプロセスが死んでもトランザクション前の状態に戻れる
            // - 読み取りと書き込みを並行実行できるため、書き込みスループットが向上する
            // - checkpointによりWALファイルをメインDBへ定期的にフラッシュする
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            // 既存の記録を残したまま版を上げる
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()
    }

    @Provides
    @Singleton
    fun provideWifiTrialDatabase(@ApplicationContext context: Context): WifiTrialDatabase = WifiTrialDatabase.open(context)

    @Provides
    fun provideActivityDao(db: AppDatabase) = db.activityDao()

    @Provides
    fun provideLocationDao(db: AppDatabase) = db.locationDao()

    @Provides
    fun provideEventGeocodeDao(db: AppDatabase) = db.eventGeocodeDao()

    @Provides
    fun providePlaceDao(db: AppDatabase) = db.placeDao()

    @Provides
    fun provideTripRouteDao(db: AppDatabase) = db.tripRouteDao()

    @Provides
    fun provideVehicleKindCorrectionDao(db: AppDatabase) = db.vehicleKindCorrectionDao()

    @Provides
    fun provideTimelineSnapshotDao(db: AppDatabase) = db.timelineSnapshotDao()

    @Provides
    fun providePhotoOverrideDao(db: AppDatabase) = db.photoOverrideDao()

    @Provides
    fun provideEditHistoryDao(db: AppDatabase) = db.editHistoryDao()

    @Provides
    fun provideDiagnosticsDao(db: AppDatabase) = db.diagnosticsDao()

    @Provides
    fun providePressureSampleDao(db: AppDatabase) = db.pressureSampleDao()

    @Provides
    fun provideImportedSegmentDao(db: AppDatabase) = db.importedSegmentDao()

    @Provides
    fun provideRailDecisionDao(db: AppDatabase) = db.railDecisionDao()

    @Provides
    fun provideNoteDao(db: AppDatabase) = db.noteDao()

    @Provides
    fun provideConfirmationDao(db: AppDatabase) = db.confirmationDao()
}
