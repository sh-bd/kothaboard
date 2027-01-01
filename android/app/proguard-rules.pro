# Rust calls these methods by name.
-keep interface io.github.sh_bd.kothaboard.core.Native$Listener { *; }
-keepclassmembers class * implements io.github.sh_bd.kothaboard.core.Native$Listener {
    public void on*(...);
}
