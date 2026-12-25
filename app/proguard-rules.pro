# Retrofit & OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-keepattributes Signature
-keepattributes Exceptions
-keepattributes *Annotation*
-keep,allowobfuscation,allowshrinking interface com.player.iptv.data.api.XtreamCodesApi { *; }

# Gson
-keepattributes EnclosingMethod
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep class com.player.iptv.data.model.** { *; }
-keep class com.player.iptv.core.session.SessionSnapshot { *; }

# Media3 / ExoPlayer (consumer rules packaged in AARs)
-dontwarn androidx.media3.**

# Room (consumer rules packaged in AARs)
-dontwarn androidx.room.**
-keep class * extends androidx.room.RoomDatabase
-keep class com.player.iptv.data.db.entity.** { *; }
-keep class com.player.iptv.data.db.dao.StreamFavoriteKey { *; }
-keep class com.player.iptv.data.db.dao.ChannelListItem { *; }

# Google Tink
-keep class com.google.crypto.tink.integration.android.** { *; }
-keep class com.google.crypto.tink.proto.** { *; }
-dontwarn com.google.crypto.tink.proto.**
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite {
    <fields>;
}

# Jetpack DataStore Preferences
-keep class androidx.datastore.*.** { *; }
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# Strip android.util.Log calls in release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}
