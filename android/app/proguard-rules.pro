# Rust calls these methods by name.
-keep interface io.github.sh_bd.kothaboard.core.Native$Listener { *; }
-keepclassmembers class * implements io.github.sh_bd.kothaboard.core.Native$Listener {
    public void on*(...);
}

# Real names and line numbers in crash reports; the source is public anyway.
-dontobfuscate
-dontoptimize
-keepattributes SourceFile,LineNumberTable
