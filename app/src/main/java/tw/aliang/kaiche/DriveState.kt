package tw.aliang.kaiche

import android.os.Handler
import android.os.Looper

/** What the screen and floating window show. Written by DriveService, read on the main thread. */
object DriveState {
    @Volatile var running = false
    @Volatile var hasFix = false
    @Volatile var speed = 0
    @Volatile var heading: Double? = null
    @Volatile var place = ""                 // e.g. "北向・桃園市大園區"
    @Volatile var limit = 0                  // limit of the camera ahead, 0 = unknown
    @Volatile var camDist: Int? = null       // metres to the camera ahead (within alert range)
    @Volatile var camKind = ""               // e.g. "限速 100・同方向・下一支在 4.8 公里後"
    @Volatile var nextCam = ""               // e.g. "下一支在 4.8 公里後" (also when no camera is close)
    @Volatile var levelAsk = false           // an elevated road runs over a ground road here: show the 高架/平面 switch
    @Volatile var level = tw.aliang.kaiche.core.LevelChoice.AUTO
    @Volatile var lat: Double? = null
    @Volatile var lon: Double? = null
    @Volatile var cams: List<tw.aliang.kaiche.core.Camera> = emptyList()   // cameras around, for the map
    @Volatile var overspeed = false
    @Volatile var appVisible = false         // one of the app's own screens is showing, so the floating window steps aside
    private var screens = 0                  // how many of the app's own screens are showing (main chat thread only)
    /** Call from every screen's onResume: the floating window must never cover the app's own buttons and switches. */
    fun screenShown() { screens++; if (!appVisible) { appVisible = true; changed() } }
    /** Call from every screen's onPause. Wait a moment before showing the window again, so going from one screen to the next does not flash it. */
    fun screenHidden() {
        screens = maxOf(0, screens - 1)
        main.postDelayed({ val v = screens > 0; if (v != appVisible) { appVisible = v; changed() } }, 500)
    }
    @Volatile var events: List<EventLine> = emptyList()
    @Volatile var roadEmpty = ""             // what the road card says when there is nothing to list
    @Volatile var roadNote = ""              // e.g. "2 分鐘前更新"
    @Volatile var weatherCells: List<Pair<String, String>> = emptyList() // (label, value)
    @Volatile var weatherNote = ""
    @Volatile var alert: String? = null      // current alert card text (floating window)
    @Volatile var alertKind = ""             // camera / over / road / weather
    @Volatile var alertUntil = 0L
    @Volatile var music: MusicInfo? = null
    @Volatile var lastSpoken = ""

    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()
    fun listen(f: () -> Unit) { listeners.add(f) }
    fun unlisten(f: () -> Unit) { listeners.remove(f) }
    fun changed() { main.post { listeners.toList().forEach { it() } } }
}
