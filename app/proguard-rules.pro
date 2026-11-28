# Keep libptp classes (uses Serializable and reflection)
-keep class com.fimagena.libptp.** { *; }

# Keep public model classes & EXIF
-keep class com.morningsea.sonytransfer.ptp.ContentItem { *; }
-keep class com.morningsea.sonytransfer.ptp.PhotoExifInfo { *; }
-keep class androidx.exifinterface.media.ExifInterface { *; }
