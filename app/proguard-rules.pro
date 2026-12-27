# The draw thread and the Oboe threads in C++ call these by name
-keepclassmembers class dev.roelstevens.musikeys.MainActivity {
    void onSongStop(int, int, int);
    void onRouteChanged();
    void onSoundLost();
    void onDrawingLost();
}
