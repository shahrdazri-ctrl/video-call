# Consumer R8 rules for :core:network
# zstd-jni resolves its Java peers (contexts, dictionaries, exceptions) by name from native code.
-keep class com.github.luben.zstd.** { *; }
-dontwarn com.github.luben.zstd.**
