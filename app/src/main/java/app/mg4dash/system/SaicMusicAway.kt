package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import app.mg4dash.media.SaicMedia

/**
 * The SAIC music player (com.saicmotor.hmi.music) kept away (setting, on by default): Auxio plays the music stick.
 * The car's media service opens it by itself now and then (the stick mounted at each start, its USB player starting by
 * itself, #106). Every second the top task is read, as for the SAIC climate screen; when the player comes in front,
 * the task that was there is brought back (MG4Dash's home if none). Only the screen: the player is not stopped, and
 * the media service (radio / USB / Bluetooth state) is never touched.
 *
 * Left in front when the driver asked for it: opened by MG4Dash in the last 5 s (side bar, media card), or from the
 * SAIC launcher. Brought back 3 times in 30 s, it is left: something wants it there.
 */
object SaicMusicAway {
    private const val TAG = "SaicMusic"
    private const val POLL_MS = 1_000L
    private const val OPENED_BY_US_MS = 5_000L
    private const val REPEAT_WINDOW_MS = 30_000L
    private const val REPEAT_MAX = 3
    private val SAIC_LAUNCHERS = setOf(Firmware.LEGACY_LAUNCHER, "com.saicmotor.launcher")

    private val handler by lazy { Handler(HandlerThread("mg4dash-saic-music").apply { start() }.looper) }
    private var started = false
    private var lastTask = -1
    private var lastPkg: String? = null
    private var musicInFront = false
    private val sentBack = ArrayDeque<Long>()

    fun start(context: Context) {
        if (started) return
        started = true
        val ctx = context.applicationContext
        if (!Firmware.installed(ctx, SaicMedia.HMI_PKG)) return
        handler.post(object : Runnable {
            override fun run() {
                try { check(ctx) } catch (e: Throwable) { Log.w(TAG, "watch: ${e.message}") }
                handler.postDelayed(this, POLL_MS)
            }
        })
    }

    private fun check(ctx: Context) {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        @Suppress("DEPRECATION")
        val top = am.getRunningTasks(1).firstOrNull() ?: return
        val pkg = top.topActivity?.packageName ?: return
        if (pkg != SaicMedia.HMI_PKG) { musicInFront = false; lastTask = top.id; lastPkg = pkg; return }
        // Acted once per appearance: then it is the driver's to close
        if (musicInFront) return
        musicInFront = true
        if (!Prefs(ctx).hideSaicMusic) return
        val now = SystemClock.elapsedRealtime()
        val prev = lastPkg
        if (now - Apps.openedAt < OPENED_BY_US_MS) { Log.i(TAG, "SAIC music player opened from MG4Dash: left"); return }
        if (prev in SAIC_LAUNCHERS) { Log.i(TAG, "SAIC music player opened from $prev: left"); return }
        while (sentBack.isNotEmpty() && now - sentBack.first() > REPEAT_WINDOW_MS) sentBack.removeFirst()
        if (sentBack.size >= REPEAT_MAX) { Log.i(TAG, "SAIC music player back ${sentBack.size} times in ${REPEAT_WINDOW_MS / 1000} s: left"); return }
        sentBack.addLast(now)
        // The task that was in front, unless it was another SAIC screen (start-up notice…): MG4Dash's home then
        if (prev != null && !prev.startsWith("com.saicmotor") && lastTask != top.id) try {
            am.moveTaskToFront(lastTask, 0)
            Log.i(TAG, "SAIC music player ${top.topActivity?.flattenToShortString()} came in front by itself: $prev brought back")
            return
        } catch (e: Throwable) { Log.w(TAG, "bringing $prev back: ${e.message}") }
        try {
            ctx.startActivity(Intent(ctx, app.mg4dash.MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Log.i(TAG, "SAIC music player came in front by itself (before: ${prev ?: "nothing"}): MG4Dash's home brought back")
        } catch (e: Throwable) { Log.w(TAG, "home: ${e.message}") }
    }
}
