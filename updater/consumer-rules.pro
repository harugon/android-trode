# updater の API モデル（kotlinx.serialization）を R8 で壊さない
-keepclassmembers @kotlinx.serialization.Serializable class com.harugon.updater.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.harugon.updater.**$$serializer { *; }
-keep class com.harugon.updater.UpdateWorker { <init>(...); }
