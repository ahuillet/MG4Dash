package app.mg4dash.system

import android.content.Context
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel

/**
 * The app of the top (foreground) activity, followed as it changes: [listen] calls back on the main thread with its
 * package each time it changes.
 *
 * Event-driven: MG4Dash runs as the system uid, so it can register a task stack listener with the activity manager,
 * as SystemUI does (hidden API, through reflection: IActivityManager.registerTaskStackListener on Android 9,
 * IActivityTaskManager from Android 10). The listener is a plain Binder taking any call of the interface as "the
 * tasks changed" (no dependence on its method numbering): the top task is then read again with getRunningTasks(1),
 * as elsewhere in MG4Dash. If the registration is refused, the top task is read every second instead.
 */
object TopApp {
    private const val TAG = "TopApp"
    private const val POLL_MS = 1_000L

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var onChange: ((String?) -> Unit)? = null
    @Volatile private var top: String? = null
    private var listener: Any? = null
    private var polling = false

    /** Follows the top app until [stop]; [cb] is called at once with the current one, then on each change. */
    fun listen(context: Context, cb: (String?) -> Unit) {
        appContext = context.applicationContext
        onChange = cb
        if (listener == null && !polling) {
            listener = register()
            if (listener == null) { polling = true; main.postDelayed(poll, POLL_MS) }
        }
        top = read()
        cb(top)
    }

    fun stop() {
        onChange = null
        main.removeCallbacks(poll)
        polling = false
        listener?.let { l -> try { service()?.let { s -> s.javaClass.getMethod("unregisterTaskStackListener", iface()).invoke(s, l) } } catch (_: Throwable) {} }
        listener = null
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!polling) return
            changed()
            main.postDelayed(this, POLL_MS)
        }
    }

    /** Read off the caller's thread (a binder thread for the listener), told on the main thread when it changed. */
    @Synchronized
    private fun changed() {
        val now = read()
        if (now == top) return
        top = now
        main.post { onChange?.invoke(now) }
    }

    @Suppress("DEPRECATION")
    private fun read(): String? = try {
        (appContext?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)
            ?.getRunningTasks(1)?.firstOrNull()?.topActivity?.packageName
    } catch (_: Throwable) { null }

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION) { changed(); return true }
            return super.onTransact(code, data, reply, flags)
        }
    }

    private fun iface(): Class<*> = Class.forName("android.app.ITaskStackListener")

    /** IActivityTaskManager (Android 10+), else IActivityManager (Android 9). */
    private fun service(): Any? =
        try { Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null) } catch (_: Throwable) { null }
            ?: try { Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null) } catch (_: Throwable) { null }

    private fun register(): Any? = try {
        val s = service() ?: error("no activity manager")
        val l = Class.forName("android.app.ITaskStackListener\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        s.javaClass.getMethod("registerTaskStackListener", iface()).invoke(s, l)
        Log.i(TAG, "following the top app (task stack listener)")
        l
    } catch (e: Throwable) {
        Log.w(TAG, "task stack listener refused (${(e.cause ?: e).message}): top app read every ${POLL_MS / 1000} s")
        null
    }
}
