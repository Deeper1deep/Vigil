# Keep the device admin receiver and the boot/SMS/dial receivers: the system finds them by name.
-keep class com.deeper.vigil.security.VigilAdmin { *; }
-keep class com.deeper.vigil.security.BootReceiver { *; }
-keep class com.deeper.vigil.security.SecretDialReceiver { *; }
-keep class com.deeper.vigil.sms.SmsCommandReceiver { *; }
-keep class com.deeper.vigil.service.VigilService { *; }

# Nothing is reached by reflection in this app, so the default shrinking is enough.
-dontwarn org.json.**
