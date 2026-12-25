# Shizuku starts this class by name, in its own process.
-keep class io.github.adrielggmotion.toolbox.ShellService { *; }
-keepclassmembers class * implements android.os.Parcelable { public static final ** CREATOR; }
-dontobfuscate
