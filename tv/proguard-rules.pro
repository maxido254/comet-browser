# jlibtorrent talks to native code through JNI/SWIG; names must survive shrinking.
-keep class com.frostwire.jlibtorrent.** { *; }
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
