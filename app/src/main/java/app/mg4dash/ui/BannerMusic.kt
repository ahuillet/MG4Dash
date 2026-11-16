package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The player shown in the SAIC banner, over its music area. That area only knows SAIC's own sources (its media
 * service: Bluetooth, USB, online, and the radio), never Android's media sessions, so Auxio or any other app never
 * showed there; SAIC's media service has no way for another app to give it its track either.
 *
 * A system window that never takes focus, as the side bar ([NavBar]), laid where SystemUI puts its music line
 * (statusbar_container.xml: after the 20 px padding, the 56 px rear fog switch and a 20 px margin; play state icon,
 * 16 px, 400 px of text at 30 px). Its colors are the banner's, by day and by night. Shown only while the navigation app
 * or MG4Dash is the top activity, MG4Dash's full screen off ([app.mg4dash.system.TopApp]); hidden over any other app, with nothing playing
 * (SAIC's line shows through), and with the banner (immersive app in front). Touch: opens the player's app.
 */
@SuppressLint("StaticFieldLeak")
object BannerMusic {
    private const val TAG = "BannerMusic"
    /** Same layer as the side bar and the shortcuts strip, added after the strip: above the banner. */
    private const val TYPE = 2021
    /** SAIC banner's music line, in px of the screen (SystemUI's px_size_* dimensions are plain pixels). */
    private const val LEFT_PX = 96
    private const val WIDTH_PX = 443
    /** The shortcuts strip's band at the very top stays free: the menu is still pulled from there. */
    private const val TOP_PX = ShortcutsPanel.EDGE_PX
    private const val BANNER_PX = 80
    private const val TEXT_PX = 30f
    private const val ICON_PX = 27

    private val main = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private var view: Line? = null
    /** The banner is hidden (immersive app in front). */
    private var bannerHidden = false
    /** Something is playing or paused to show. */
    private var hasTrack = false
    /**
     * The navigation app or MG4Dash is the top activity, MG4Dash's full screen off: the line only shows over them, not
     * over any other app. Not with the full screen on: it hides the banner over MG4Dash and the navigation (forced
     * immersive), and the car does not tell this window the banner is hidden, so the line would stay over their top
     * (Telenav's search field, as over Auxio's back button).
     */
    private var hostInFront = false

    /** The car's navigation (Telenav) when no navigation app is chosen. */
    private const val TELENAV = "com.telenav.app.arp"

    private fun navPackage(c: Context): String = NavBar.navApp(c)?.packageName ?: TELENAV

    /** At start and when the setting changes. */
    fun update(context: Context) {
        main.post {
            val c = context.applicationContext
            if (Prefs(c).bannerMusic) add(c) else remove()
        }
    }

    private fun wm(c: Context) = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun add(c: Context) {
        if (view != null) return
        val v = Line(c)
        val lp = WindowManager.LayoutParams(WIDTH_PX, BANNER_PX - TOP_PX, TYPE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START; x = LEFT_PX; y = TOP_PX
            windowAnimations = 0; title = "MG4Dash banner music"
        }
        try {
            v.visibility = View.GONE
            wm(c).addView(v, lp)
            view = v; bannerHidden = false; hasTrack = false
            // The banner hidden or back (immersive app in front): this line follows
            @Suppress("DEPRECATION")
            v.setOnSystemUiVisibilityChangeListener { vis -> bannerHidden = vis and View.SYSTEM_UI_FLAG_FULLSCREEN != 0; refresh() }
            val s = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main).also { scope = it }
            job?.cancel()
            job = s.launch {
                MediaHub.now.collect { n ->
                    val title = if (n.available) n.title.ifBlank { n.source } else ""
                    v.show(listOf(title, n.artist).filter { it.isNotBlank() }.joinToString(" — "), n.playing)
                    hasTrack = title.isNotBlank()
                    refresh()
                }
            }
            app.mg4dash.system.TopApp.listen(c) { pkg ->
                hostInFront = pkg != null && !Prefs(c).fullscreen && (pkg == navPackage(c) || pkg == c.packageName)
                refresh()
            }
            Log.i(TAG, "added over the banner's music line")
        } catch (e: Throwable) { Log.w(TAG, "add: ${e.message}") }
    }

    /** Shown only with a track, the banner in sight and the navigation (or MG4Dash) in front; hidden, its window lets the touches through. */
    private fun refresh() {
        val v = view ?: return
        val shown = hasTrack && !bannerHidden && hostInFront
        if ((v.visibility == View.VISIBLE) == shown) return
        v.visibility = if (shown) View.VISIBLE else View.GONE
        (v.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
            lp.flags = if (shown) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            try { wm(v.context).updateViewLayout(v, lp) } catch (_: Throwable) {}
        }
        Log.i(TAG, if (shown) "shown" else "hidden")
    }

    private fun remove() {
        val v = view ?: return
        job?.cancel(); job = null
        app.mg4dash.system.TopApp.stop()
        hostInFront = false
        try { wm(v.context).removeViewImmediate(v) } catch (_: Throwable) {}
        view = null
        Log.i(TAG, "removed")
    }

    private fun openPlayer(c: Context) {
        val pkg = MediaHub.now.value.packageName ?: return
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Log.w(TAG, "player $pkg: ${e.message}") }
    }

    /** Play state icon and the scrolling title, in the banner's colors. */
    @SuppressLint("ViewConstructor")
    private class Line(c: Context) : LinearLayout(c) {
        private val state = ImageView(c)
        private val text = TextView(c)

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(state, LayoutParams(ICON_PX, ICON_PX))
            text.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, TEXT_PX)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1
                isSelected = true
                includeFontPadding = false
                gravity = Gravity.CENTER_VERTICAL
            }
            addView(text, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = 16 })
            isClickable = true
            setOnClickListener { openPlayer(context) }
            colors()
        }

        /** The icon tells the state: "play" while it plays, "pause" while paused (not the action a touch would do). */
        fun show(line: String, playing: Boolean) {
            if (text.text.toString() != line) text.text = line
            val icon = if (playing) R.drawable.ic_play else R.drawable.ic_pause
            if (state.tag != icon) { state.setImageResource(icon); state.tag = icon }
        }

        /** SystemUI's status_bar_background / status_bar_text_color: #E4E4E8 / black by day, black / white at night. */
        private fun colors() {
            val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            setBackgroundColor(if (night) 0xFF000000.toInt() else 0xFFE4E4E8.toInt())
            val fg = if (night) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            text.setTextColor(fg)
            state.setColorFilter(fg)
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            colors()
        }
    }
}
