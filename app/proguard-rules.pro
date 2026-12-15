# SQLCipher calls back into these classes from native code.
-keep,includedescriptorclasses class net.zetetic.database.sqlcipher.** { *; }
-keep,includedescriptorclasses interface net.zetetic.database.sqlcipher.** { *; }

# BouncyCastle: only Argon2 is used; keep it whole to be safe with reflection inside the provider classes.
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters** { *; }
-dontwarn org.bouncycastle.**

# Backup payload is serialised with kotlinx.serialization (its own rules ship with the library);
# keep entity field names stable so old backups stay readable.
-keep class app.openfriday.core.db.** { *; }
-keep class app.openfriday.core.backup.BackupPayload { *; }
-keep class app.openfriday.core.backup.DriveClient$* { *; }

-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# pdfbox-android loads fonts and resources reflectively.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.gemalto.jp2.**
-dontwarn com.tom_roush.**

# Vosk (wake word) goes through JNA, which binds native functions by reflection.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

# sherpa-onnx (natural voice): JNI reads these config classes' fields by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn org.apache.commons.compress.**

# sherpa-onnx (natural voice): native code finds Kotlin classes, fields and the audio callback's
# invoke([F)Ljava/lang/Integer; by name, so R8 must not rename or drop them.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class app.openfriday.assistant.NaturalVoice$Feed { *; }
# Vosk (wake word) goes through JNA, which also binds by name.
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn java.awt.**
