package com.harugon.trode.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 位置の記録中に、スマートフォンが Android Auto で車につながっていた時間（CarLinkRecorder）
 *
 * どの車かは分からず、残さない。つながっている間は [endTime] を延ばし続けるので、アプリが途中で終わっても、
 * そこまでの時間が残る。足す・読む・消すのは、同じく乗り物を決める手直しの窓口（[VehicleKindCorrectionDao]）から。
 */
@Entity(
    tableName = "car_links",
    indices = [Index("startTime")]
)
data class CarLinkEntity(
    @PrimaryKey(autoGenerate = true)
    val linkId: Long = 0,
    val startTime: Long,
    val endTime: Long
)
