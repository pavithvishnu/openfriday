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

# Anthropic Java SDK (Claude, optional cloud AI). Jackson builds its models by reflection, so keep only what
# Jackson looks up: annotated constructors/members, the custom (de)serializers and Kotlin metadata.
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keepclassmembers class com.anthropic.** {
    @com.fasterxml.jackson.annotation.JsonCreator *;
    @com.fasterxml.jackson.annotation.JsonProperty *;
    @com.fasterxml.jackson.annotation.JsonAnySetter *;
    @com.fasterxml.jackson.annotation.JsonAnyGetter *;
    @com.fasterxml.jackson.annotation.JsonValue *;
}
-keep @com.fasterxml.jackson.databind.annotation.JsonDeserialize class com.anthropic.** { *; }
-keep @com.fasterxml.jackson.databind.annotation.JsonSerialize class com.anthropic.** { *; }
-keep class com.anthropic.**$Deserializer { *; }
-keep class com.anthropic.**$Serializer { *; }
-keep class com.anthropic.core.** { *; }
-keep class com.fasterxml.jackson.databind.ext.** { *; }
-keep class com.fasterxml.jackson.module.kotlin.** { *; }
-keep class kotlin.Metadata { *; }
-dontwarn com.fasterxml.jackson.**
-dontwarn com.anthropic.**
-dontwarn io.opentelemetry.**
-dontwarn com.github.victools.**
-dontwarn io.swagger.**
-dontwarn com.google.errorprone.**
-dontwarn javax.annotation.**
-dontwarn java.beans.**

# LiteRT-LM (offline models): JNI calls back into these classes by name and reads JSON with Gson.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.**

# MediaPipe vision tasks (camera vision): native code and protobuf-lite options read by reflection.
-keep class com.google.mediapipe.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-dontwarn com.google.mediapipe.**

# WebView bridge for the voice orb
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
