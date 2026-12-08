# Add project specific ProGuard rules here.

# ---- Firebase / Google Play Services / Firestore gRPC / Credential Manager ----
-keep class com.google.firebase.** { *; }
-keep class com.google.firestore.** { *; }
-keep class io.grpc.** { *; }
-keepclassmembers class * extends io.grpc.ManagedChannelProvider { *; }
-keepclassmembers class * extends io.grpc.NameResolverProvider { *; }
-keepclassmembers class * extends io.grpc.LoadBalancerProvider { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class com.google.android.gms.auth.** { *; }
-keep class com.google.android.gms.common.** { *; }
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**
-dontwarn io.grpc.**

# Keep data classes used for Firestore deserialization
-keepclassmembers class com.neuroflow.app.data.sync.** {
    *;
}

# ---- Room v22 Database, DAOs & Entities ----
-keep class * extends androidx.room.RoomDatabase
-keep class com.neuroflow.app.data.local.entity.** { *; }
-keep class com.neuroflow.app.data.local.dao.** { *; }
-keep class com.neuroflow.app.data.local.** { *; }
-keep class com.neuroflow.app.domain.model.** { *; }
-keep class androidx.room.migration.Migration { *; }
-keepclassmembers class com.neuroflow.app.data.local.NeuroFlowDatabaseKt { *; }
-keepclassmembers class com.neuroflow.app.data.local.Converters { *; }
-dontwarn androidx.room.paging.**

# ---- Kotlin Coroutines & Flow ----
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.coroutines.** {
    volatile <fields>;
}
-keep class kotlinx.coroutines.flow.** { *; }
-dontwarn kotlinx.coroutines.**

# ---- Foreground Service, WorkManager & Background Workers ----
-keep class androidx.work.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.neuroflow.app.worker.** { *; }
-keep class com.neuroflow.app.service.** { *; }

# ---- Hilt / Dagger Injection ----
-keep class com.neuroflow.app.di.** { *; }
-keep class dagger.hilt.** { *; }
-keep class * extends dagger.hilt.internal.GeneratedComponent { *; }

# ---- Modern Domain Services & ADR-002 Contracts ----
-keep class com.neuroflow.app.domain.service.** { *; }
-keep class com.neuroflow.app.data.calendar.** { *; }
-keep class com.neuroflow.app.presentation.v2.focus.audio.** { *; }
-keep class com.neuroflow.app.data.sleep.** { *; }
-keep class com.neuroflow.app.feature.hyperfocus.service.** { *; }
-keep class com.neuroflow.app.feature.hyperfocus.data.** { *; }
-keep class com.neuroflow.app.presentation.v2.focus.service.** { *; }
-keep class com.neuroflow.app.data.badge.** { *; }
-keep class com.neuroflow.app.domain.engine.** { *; }
-keep class com.neuroflow.app.domain.scheduler.** { *; }

# ---- Enums values() and valueOf() preservation ----
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
