# Consumer ProGuard/R8 rules for roadie-playintegrity.
#
# The SDK's own types are plain Kotlin and need no keep rules. Google Play
# Integrity and Play Services ship their own consumer rules transitively.
# kotlinx.serialization generates serializers referenced by name; keep them for
# the wire model classes in this module.
-keepclassmembers class ai.paroaria.roadie.playintegrity.**$$serializer { *; }
-keepclasseswithmembers class ai.paroaria.roadie.playintegrity.** {
    kotlinx.serialization.KSerializer serializer(...);
}
