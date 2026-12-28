package com.harugon.trode.timeline

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.WifiTrialDatabase
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.diagnostics.WifiTrialStore
import com.harugon.trode.time.AppClock
import com.harugon.trode.tracker.WifiTrialSettings

/** テスト用: 本物の気圧の記録と、同梱の駅の一覧を使う */
fun placeMatching(db: AppDatabase, clock: AppClock, wifi: WifiTrialStore = wifiTrial(clock)) = PlaceMatching(
    PressureSampleStore(db.pressureSampleDao(), clock),
    StationIndex(),
    ShopDensity(FsqPlacesStore(ApplicationProvider.getApplicationContext())),
    WifiEvidenceSource(wifi, WifiTrialSettings(ApplicationProvider.getApplicationContext()), db.placeDao(), clock)
)

/** テスト用: 端末に残さない Wi-Fi の記録 */
fun wifiTrial(clock: AppClock): WifiTrialStore {
    val context = ApplicationProvider.getApplicationContext<Context>()
    return WifiTrialStore(Room.inMemoryDatabaseBuilder(context, WifiTrialDatabase::class.java).allowMainThreadQueries().build(), clock)
}

/** テスト用: 端末内の施設データ（同梱か、取り込んだもの）で、自動の施設名を決める */
fun facilityChooser(store: FsqPlacesStore = FsqPlacesStore(ApplicationProvider.getApplicationContext())) = FacilityChooser(store, ShopDensity(store))
