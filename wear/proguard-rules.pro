# kotlinx.serialization: keep generated serializers for the shared watch protocol.
-keepclassmembers class app.openfriday.wearproto.** { *** Companion; }
-keepclasseswithmembers class app.openfriday.wearproto.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class app.openfriday.wearproto.**$$serializer { *; }
