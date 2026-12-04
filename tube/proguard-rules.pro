# 오류 기록을 읽기 쉽게 (줄이기·최적화는 그대로)
-dontobfuscate

# 웹 → 앱 다리
-keepclassmembers class com.featherx.tube.** {
    @android.webkit.JavascriptInterface <methods>;
}

# NewPipe Extractor (NewPipe 앱 규칙과 같음)
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.* { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}
-keep class org.ocpsoft.prettytime.i18n.Resources* { *; }

# 안드로이드에 없는 선택 기능 (쓰지 않는 경로)
-dontwarn java.beans.**
-dontwarn java.awt.**
-dontwarn javax.lang.model.**
-dontwarn javax.annotation.**
-dontwarn com.google.re2j.**
-dontwarn org.slf4j.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.checkerframework.**
