# OBD Gauges: R8 only removes unused code; nothing is renamed.
-dontobfuscate
-ignorewarnings
# The app's own classes stay whole (small, and safe for anything reached by name).
-keep class com.example.obdgauges.** { *; }
