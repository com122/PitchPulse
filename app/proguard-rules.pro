# Keep the JavaScript bridge used by the Leaflet calibration WebView.
-keepclassmembers class com.pitchpulse.app.ui.pitches.MapJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve annotations, generics, ViewModels, Room entities, and kotlinx.serialization metadata.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keep class com.pitchpulse.app.data.model.** { *; }
-keep class com.pitchpulse.app.data.db.** { *; }
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keep,includedescriptorclasses class com.pitchpulse.app.**$$serializer { *; }
-keepclassmembers class com.pitchpulse.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.pitchpulse.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn java.lang.invoke.StringConcatFactory
