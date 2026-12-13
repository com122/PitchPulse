# Health Services uses Protobuf Lite metadata to look these fields up by name.
-keepclassmembers class androidx.health.services.client.proto.** extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}
