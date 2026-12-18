# the FFmpeg decoder is found by reflection
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# ---- Mangas: the extensions (APKs loaded at run time) link to these by name, as in Mihon
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
# whole, private fields too: some reach into HttpSource by reflection (headers$delegate); and no
# renaming anywhere, as in Mihon, for the libraries' internals they may touch the same way
-dontobfuscate
-keep class eu.kanade.tachiyomi.** { *; }
-keep class tachiyomi.** { public protected *; }
-keep,allowshrinking class * extends uy.kohesive.injekt.api.FullTypeReference
-keep,allowoptimization class androidx.preference.** { public protected *; }
-keep,allowoptimization class kotlin.** { public protected *; }
-keep,allowoptimization class kotlinx.coroutines.** { public protected *; }
-keep,allowoptimization class kotlinx.serialization.** { public protected *; }
-keep,allowoptimization class okhttp3.** { public protected *; }
-keep,allowoptimization class okio.** { public protected *; }
-keep class com.squareup.zstd.** { *; }
-keep,allowoptimization class org.jsoup.** { public protected *; }
-keep,allowoptimization class rx.** { public protected *; }
-keep,allowoptimization class uy.kohesive.injekt.** { public protected *; }
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep class kotlinx.serialization.** { *; }
-dontwarn sun.misc.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.google.re2j.**
-dontwarn org.brotli.dec.**
-dontwarn org.jspecify.annotations.**
