# BizChefs One ProGuard / R8 Rules

# Preserve Room Database, DAOs, and Entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *

# Preserve Domain, Security, Backup, Sync & Local Models
-keep class com.example.domain.model.** { *; }
-keep class com.example.data.local.** { *; }
-keep class com.example.data.backup.** { *; }
-keep class com.example.data.sync.** { *; }
-keep class com.example.data.comms.** { *; }
-keep class com.example.data.ai.** { *; }
-keep class com.example.security.** { *; }

# Preserve AndroidX Navigation, Lifecycle, and DataStore reflection/constructors
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keepnames class androidx.navigation.** { *; }
-keepclassmembers class * implements androidx.datastore.core.Serializer { *; }

# Keep stack trace line numbers for diagnostics (without exposing secrets)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
