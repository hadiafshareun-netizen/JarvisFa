# Vosk / JNA (بارگذاری بومی با reflection)
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**
# sherpa-onnx (در ساخت با صدای آفلاین اضافه می‌شود)
-keep class com.k2fsa.sherpa.onnx.** { *; }
# کلاس‌هایی که با نام و reflection پیدا می‌شوند
-keep class ir.jarvis.assistant.PiperVoice { *; }
-keep class ir.jarvis.assistant.LlmEngine { *; }
-keep class * extends android.app.admin.DeviceAdminReceiver
-keep class * extends android.content.BroadcastReceiver
-keep class * extends android.accessibilityservice.AccessibilityService
-keep class * extends android.app.Service
# رابط پرداخت مایکت (AIDL)
-keep class com.android.vending.billing.** { *; }
