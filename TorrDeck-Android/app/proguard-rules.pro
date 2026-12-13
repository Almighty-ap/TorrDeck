# TorrDeck Release R8 rules
#
# Consumer ProGuard rules bundled in dependencies already handle:
# - kotlinx-serialization-core-jvm (Companion / serializer() / $$serializer / @Serializable)
# - androidx.glance:glance-appwidget (GeneratedMessageLite & ActionCallback subclasses)
# - androidx.work:work-runtime (ListenableWorker & InputMerger subclasses)
# - com.squareup.okhttp3:okhttp (Platform reflection, javax.annotation, conscrypt/bouncycastle/openjsse)
# - com.google.crypto.tink:tink-android (Shaded protobuf reflection)
# - AAPT2 (AndroidManifest receivers, activities, and Glance widget providers)

-dontnote kotlinx.serialization.SerializationKt

# Optional runtime dependencies referenced by Okio / Tink on JVM
-dontwarn okio.**
-dontwarn com.google.crypto.tink.**
