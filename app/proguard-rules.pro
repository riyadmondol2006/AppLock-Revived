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

# Started by name in its own root process (see RootConnection.suCommand), and called by the
# system through framework classes R8 can't see.
-keep class dev.riyadm.applock.root.RootHelperMain {
    public static void main(java.lang.String[]);
}
-keepclassmembers class dev.riyadm.applock.root.** extends android.app.TaskStackListener {
    public void on*(...);
}
