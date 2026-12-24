# Keep the device admin receiver and the boot/SMS/dial receivers: the system finds them by name.
-keep class com.deeper.vigil.security.VigilAdmin { *; }
-keep class com.deeper.vigil.security.BootReceiver { *; }
-keep class com.deeper.vigil.security.SecretDialReceiver { *; }
-keep class com.deeper.vigil.sms.SmsCommandReceiver { *; }
-keep class com.deeper.vigil.service.VigilService { *; }

# Nothing is reached by reflection in this app, so the default shrinking is enough.
-dontwarn org.json.**

# Tink (inside androidx.security-crypto) references annotation classes that are not shipped.
-dontwarn javax.annotation.**
-dontwarn javax.annotation.concurrent.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.crypto.tink.**
