package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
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
 * Side bar over the other apps, in place of the SAIC one: the navigation app runs full screen as a real app, not in a
 * card. On Android 9 only one app is active at a time; an app in a card freezes (car's navigation) as soon as MG4Dash
 * is touched. A system window that never takes focus, as the SAIC bar, leaves the app in front active.
 *
 * It lies exactly over the SAIC bar (its place measured on MG4Dash's screen, [measure]): apps keep laying out beside
 * it, and it takes its touches. Hidden with the SAIC bar, when the app in front is in immersive mode (Android Auto,
 * camera, MG4Dash's own screens in full screen).
 */
@SuppressLint("StaticFieldLeak")
object NavBar {
    private const val TAG = "NavBar"
    /** Same layer as the shortcuts strip (TYPE_BOOT_PROGRESS): above the SAIC bar; the menu, added later, above it. */
    private const val TYPE = 2021
    /** MainActivity started from the bar: it stays shown instead of handing over to the navigation. */
    const val EXTRA_STAY = "app.mg4dash.extra.STAY"

    private val main = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private var bar: LinearLayout? = null
    private var shownGeometry: String? = null
    /** The SAIC bar is hidden (immersive app in front): so is this one. */
    private var barHidden = false

    // ── Navigation app ──────────────────────────────────────────────────────

    /** The navigation app: the one chosen for the App card. */
    fun navApp(context: Context): ComponentName? =
        Prefs(context).mapApp?.let { ComponentName.unflattenFromString(it) }

    /** Navigation in front: started (or brought back) full screen on the main display. */
    fun openNav(context: Context): Boolean {
        val cn = navApp(context) ?: run { Toasts.show(context, R.string.nav_bar_no_app, long = true); return false }
        return try {
            context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
            Log.i(TAG, "navigation in front: ${cn.flattenToShortString()}"); true
        } catch (e: Exception) { Log.w(TAG, "navigation ${cn.flattenToShortString()}: ${e.message}"); false }
    }

    /** MG4Dash's home screen, kept in front (no hand-over to the navigation). */
    fun openHome(context: Context) {
        try {
            context.startActivity(Intent(context, app.mg4dash.MainActivity::class.java).putExtra(EXTRA_STAY, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) { Log.w(TAG, "home: ${e.message}") }
    }

    /** At the car's start and on the Home key: navigation in front, when chosen. */
    fun wantsNavInFront(context: Context): Boolean = Prefs(context).let { it.navFront && it.mapApp != null }

    /** Handed over once per start of MG4Dash: a rebuild of home (theme…) must not bring the navigation back. */
    private var startHandled = false

    /** Home created: at the car's start (HOME intent), the navigation is brought in front, after home has shown. */
    fun onHomeCreated(activity: android.app.Activity) {
        if (startHandled) return
        startHandled = true
        val i = activity.intent ?: return
        if (!i.hasCategory(Intent.CATEGORY_HOME) || i.getBooleanExtra(EXTRA_STAY, false) || !wantsNavInFront(activity)) return
        val c = activity.applicationContext
        main.postDelayed({ Log.i(TAG, "car start: navigation in front"); openNav(c) }, 1500)
    }

    /** Home key (HOME intent on home): the navigation in front, unless the bar asked for home. */
    fun onHomeIntent(activity: android.app.Activity, i: Intent?): Boolean {
        if (i == null || !i.hasCategory(Intent.CATEGORY_HOME) || i.getBooleanExtra(EXTRA_STAY, false) || !wantsNavInFront(activity)) return false
        Log.i(TAG, "Home key: navigation in front")
        return openNav(activity)
    }

    // ── Place of the SAIC bar ───────────────────────────────────────────────

    /**
     * Called on MG4Dash's screen: its stable insets give the SAIC bars' place even while hidden by the full screen.
     * The side one (left, right or bottom) and the banner's height above it are kept: "side,size,top".
     */
    fun measure(activity: android.app.Activity) {
        val ins = activity.window.decorView.rootWindowInsets ?: return
        val l = ins.stableInsetLeft; val r = ins.stableInsetRight; val bt = ins.stableInsetBottom
        val g = when {
            l > 0 -> "left,$l,${ins.stableInsetTop}"
            r > 0 -> "right,$r,${ins.stableInsetTop}"
            bt > 0 -> "bottom,$bt,${ins.stableInsetTop}"
            else -> return
        }
        val prefs = Prefs(activity)
        if (prefs.saicBarGeometry != g) {
            prefs.saicBarGeometry = g
            Log.i(TAG, "SAIC bar: $g")
            update(activity)
        }
    }

    // ── The bar ─────────────────────────────────────────────────────────────

    /** At start and when the setting changes. */
    fun update(context: Context) {
        main.post {
            val c = context.applicationContext
            val g = Prefs(c).saicBarGeometry
            if (Prefs(c).navBar && g != null) { if (g != shownGeometry) { remove(); add(c, g) } } else remove()
        }
    }

    private fun wm(c: Context) = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun add(c: Context, geometry: String) {
        val parts = geometry.split(',')
        val side = parts[0]; val size = parts[1].toInt(); val top = parts.getOrNull(2)?.toIntOrNull() ?: 0
        val vertical = side != "bottom"
        val themed = Themes.themed(c)
        val v = build(themed, vertical, size)
        val lp = WindowManager.LayoutParams(
            if (vertical) size else WindowManager.LayoutParams.MATCH_PARENT,
            if (vertical) WindowManager.LayoutParams.MATCH_PARENT else size, TYPE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = when (side) { "left" -> Gravity.START or Gravity.TOP; "right" -> Gravity.END or Gravity.TOP; else -> Gravity.BOTTOM or Gravity.START }
            // Under the SAIC banner, as the SAIC bar
            if (vertical) { y = top; height = realHeight(c) - top }
            windowAnimations = 0; title = "MG4Dash side bar"
        }
        try {
            wm(c).addView(v, lp)
            bar = v; shownGeometry = geometry; barHidden = false
            // The SAIC bar hidden or back (immersive app in front): this one follows
            @Suppress("DEPRECATION")
            v.setOnSystemUiVisibilityChangeListener { vis -> setHidden(vis and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION != 0) }
            Log.i(TAG, "added over the SAIC bar ($geometry)")
        } catch (e: Throwable) { Log.w(TAG, "add: ${e.message}") }
    }

    private fun realHeight(c: Context): Int {
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") wm(c).defaultDisplay.getRealMetrics(m)
        return m.heightPixels
    }

    private fun setHidden(hidden: Boolean) {
        val v = bar ?: return
        if (hidden == barHidden) return
        barHidden = hidden
        v.visibility = if (hidden) View.GONE else View.VISIBLE
        // Gone, its window must also let the touches through to the app under it
        (v.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
            lp.flags = if (hidden) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            try { wm(v.context).updateViewLayout(v, lp) } catch (_: Throwable) {}
        }
        Log.i(TAG, if (hidden) "hidden (SAIC bar hidden)" else "shown")
    }

    private fun remove() {
        val v = bar ?: return
        job?.cancel(); job = null
        try { wm(v.context).removeViewImmediate(v) } catch (_: Throwable) {}
        bar = null; shownGeometry = null
        Log.i(TAG, "removed")
    }

    private fun build(c: Context, vertical: Boolean, size: Int): LinearLayout {
        val d = c.resources.displayMetrics.density
        fun dp(x: Int) = (x * d).toInt()
        fun color(r: Int) = Themes.color(c, r)
        val root = LinearLayout(c).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(color(R.color.bg_top))
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        val icon = (size * 0.5f).toInt().coerceIn(dp(28), dp(48))
        fun button(res: Int, desc: Int, tint: Int = R.color.text_value, act: () -> Unit) = ImageView(c).apply {
            setImageResource(res)
            setColorFilter(color(tint))
            contentDescription = c.getString(desc)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(10)
            setPadding(pad, pad, pad, pad)
            isClickable = true
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(color(R.color.button_pressed)), null, null)
            setOnClickListener { act() }
            root.addView(this, LinearLayout.LayoutParams(icon + 2 * pad, icon + 2 * pad))
        }
        fun space() = root.addView(View(c), LinearLayout.LayoutParams(0, 0, 1f).apply { if (vertical) { width = 1 } else { height = 1 } })

        button(R.drawable.ic_home, R.string.dock_home) { openHome(c) }
        button(R.drawable.ic_navigation, R.string.nav_bar_navigation, R.color.accent_action) { openNav(c) }
        space()
        // The player: title (touch: opens its app), previous / play-pause / next
        val title = TextView(c).apply {
            setTextColor(color(R.color.text_value))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            maxLines = if (vertical) 4 else 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(2), dp(4), dp(2), dp(4))
            setOnClickListener { openPlayer(c) }
        }
        root.addView(title, if (vertical) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(dp(260), -2))
        button(R.drawable.ic_prev, R.string.nav_bar_previous) { MediaHub.previous() }
        val play = button(R.drawable.ic_play, R.string.nav_bar_play_pause, R.color.accent_action) { MediaHub.playPause() }
        button(R.drawable.ic_next, R.string.nav_bar_next) { MediaHub.next() }
        space()
        button(R.drawable.ic_snow, R.string.dock_climate, R.color.accent_cold) { openClimate(c) }
        button(R.drawable.ic_apps, R.string.st_shortcuts_menu) { ShortcutsPanel.GlobalStrip.openFully(c) }

        val s = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main).also { scope = it }
        job?.cancel()
        job = s.launch {
            MediaHub.now.collect { n ->
                title.text = if (n.available) n.title.ifBlank { n.source } else ""
                play.setImageResource(if (n.playing) R.drawable.ic_pause else R.drawable.ic_play)
            }
        }
        return root
    }

    private fun openPlayer(c: Context) {
        val pkg = MediaHub.now.value.packageName ?: return
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Log.w(TAG, "player $pkg: ${e.message}") }
    }

    private fun openClimate(c: Context) {
        try {
            c.startActivity(Intent(c, app.mg4dash.pages.ClimateActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) { Log.w(TAG, "climate: ${e.message}") }
    }
}
