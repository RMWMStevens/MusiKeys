# The draw thread in C++ calls this by name
-keepclassmembers class * implements dev.roelstevens.musikeys.SongListener {
    void onSongStop(int, int, int);
}
