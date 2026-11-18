# Regras ProGuard/R8 do FluxoCerto.
# Mantém o que é acessado por reflexão/serialização; o restante é ofuscado.

# ---- Gson / DTOs ----
-keep class br.com.tecpontes.appfinanceiro.model.** { *; }
-keep class br.com.tecpontes.appfinanceiro.data.local.entity.** { *; }
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes EnclosingMethod
-keepattributes InnerClasses

# ---- Room ----
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep interface br.com.tecpontes.appfinanceiro.data.local.dao.** { *; }
-keep class * extends androidx.room.migration.Migration
-dontwarn androidx.room.paging.**

# ---- Retrofit / OkHttp ----
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn retrofit2.**
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# ---- Hilt / Dagger ----
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }

# ---- Kotlin ----
-keep class kotlin.Metadata { *; }
-dontwarn kotlinx.coroutines.**

# ---- SQLCipher ----
-keep class net.zetetic.database.** { *; }
-dontwarn net.zetetic.database.**

# ---- Security Crypto / Tink (EncryptedSharedPreferences) ----
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**

# ---- Firebase Messaging ----
-keep class com.google.firebase.messaging.** { *; }
-dontwarn com.google.firebase.**

# ---- Entradas da aplicação ----
-keep class br.com.tecpontes.appfinanceiro.AppFinanceiroApplication { *; }
