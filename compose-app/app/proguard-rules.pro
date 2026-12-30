# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# خدماتنا وكلاسات JSON اللي بتتبني بالانعكاس
-keep class com.example.service.** { *; }
-keep class com.example.data.** { *; }
-keep class com.tamer.tomaside.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class org.json.** { *; }
-keepclassmembers class * implements android.os.Parcelable { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# كود التطبيق نفسه: محتفظ بيه كله (صغير، والحرق في المكتبات)
-keep class com.example.** { *; }
-keepclassmembers class com.example.** { *; }

# okhttp / okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# coroutines
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
-dontwarn kotlinx.coroutines.**

# Kotlin metadata (reflection على الكلاسات)
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,RuntimeVisibleTypeAnnotations,AnnotationDefault
-keep class kotlin.Metadata { *; }

# R8: تقليص بس من غير تحسين — أسرع بكتير وبيوصل لنفس الحجم تقريبًا
-dontoptimize
