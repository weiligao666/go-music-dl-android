# Keep application entry points & Android components
-keep public class com.gomusicdl.android.GoMusicApp { *; }
-keep public class com.gomusicdl.android.MainActivity { *; }
-keep public class com.gomusicdl.android.ui.WebLoginActivity { *; }
-keep public class com.gomusicdl.android.player.MusicPlaybackService { *; }
-keep public class com.gomusicdl.android.player.DesktopLyricsService { *; }
-keep public class com.gomusicdl.android.data.DownloadForegroundService { *; }
-keep class com.gomusicdl.android.model.** { *; }

# Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# OkHttp / Okio / Conscrypt / Kotlinx
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**

# Coil
-dontwarn coil.**
