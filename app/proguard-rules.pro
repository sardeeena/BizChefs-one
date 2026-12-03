# BizChefs One ProGuard / R8 Rules

# Preserve Room Database, DAOs, and Entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *

# Preserve Domain & Security Models
-keep class com.example.domain.model.** { *; }
-keep class com.example.data.local.** { *; }

# Keep stack trace line numbers for diagnostics (without exposing secrets)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
