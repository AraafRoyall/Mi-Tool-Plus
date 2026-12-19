# libadb loads these Conscrypt entry points by class and method name at runtime.
-keep class org.conscrypt.OpenSSLProvider { *; }
-keep class org.conscrypt.Conscrypt { *; }

# Conscrypt includes compatibility adapters for legacy Android runtimes. These
# platform-internal SSLParametersImpl classes are not part of the app/runtime SDK.
-dontwarn com.android.org.conscrypt.SSLParametersImpl
-dontwarn org.apache.harmony.xnet.provider.jsse.SSLParametersImpl
