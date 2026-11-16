package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import app.mg4dash.R
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Apps
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs

/**
 * Side bar over the other apps, in place of the SAIC one: the navigation app runs full screen as a real app, not in a
 * card. On Android 9 only one app is active at a time; an app in a card freezes (car's navigation) as soon as MG4Dash
 * is touched. A system window that never takes focus, as the SAIC bar, leaves the app in front active.
 *
 * It lies exactly over the SAIC bar (its place measured on MG4Dash's screen, [measure]): apps keep laying out beside
 * it, and it takes its touches. Hidden with the SAIC bar, when the app in front is in immersive mode (Android Auto,
 * camera). MG4Dash's own full screen then hides the banner only ([Fullscreen]): the bar stays, home beside it.
 */
@SuppressLint("StaticFieldLeak")
object NavBar {
    private const val TAG = "NavBar"
    /** Same layer as the shortcuts strip (TYPE_BOOT_PROGRESS): above the SAIC bar; the menu, added later, above it. */
    private const val TYPE = 2021
    /** MainActivity started from the bar: it stays shown instead of handing over to the navigation. */
    const val EXTRA_STAY = "app.mg4dash.extra.STAY"

    private val main = Handler(Looper.getMainLooper())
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
        try { wm(v.context).removeViewImmediate(v) } catch (_: Throwable) {}
        bar = null; shownGeometry = null
        Log.i(TAG, "removed")
    }

    /**
     * As the SAIC bar (SystemUI's dock_container / dock_item, DockSwitchEnum): one column of buttons, in the same
     * order (home, navigation, music, phone, then the car's screens), each taking an equal share of the bar's length,
     * the glyph centered in it. SAIC draws a ~40 px glyph in a 130 px tile on its 142 px bar (dock_bar_width): the
     * glyph here is about 0.3 of the bar's width (MG4Dash's 24-unit icons have a 2-unit margin, hence 0.36).
     */
    private fun build(c: Context, vertical: Boolean, size: Int): LinearLayout {
        fun color(r: Int) = Themes.color(c, r)
        val root = LinearLayout(c).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setBackgroundColor(color(R.color.bg_top))
        }
        val icon = (size * 0.36f).toInt()
        val pressed = android.content.res.ColorStateList.valueOf(color(R.color.button_pressed))
        fun button(res: Int, desc: String, act: () -> Unit) {
            val cell = android.widget.FrameLayout(c).apply {
                isClickable = true
                contentDescription = desc
                background = android.graphics.drawable.RippleDrawable(pressed, null, android.graphics.drawable.ColorDrawable(0xFFFFFFFF.toInt()))
                setOnClickListener { act() }
            }
            cell.addView(ImageView(c).apply {
                setImageResource(res)
                setColorFilter(color(R.color.text_value))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, android.widget.FrameLayout.LayoutParams(icon, icon, Gravity.CENTER))
            root.addView(cell, if (vertical) LinearLayout.LayoutParams(-1, 0, 1f) else LinearLayout.LayoutParams(0, -1, 1f))
        }

        button(R.drawable.ic_home, c.getString(R.string.dock_home)) { openHome(c) }
        button(R.drawable.ic_navigation, c.getString(R.string.nav_bar_navigation)) { openNav(c) }
        button(R.drawable.ic_music, AUXIO_LABEL) { openAuxio(c) }
        button(R.drawable.ic_phone, c.getString(R.string.dock_phone)) { openPhone(c) }
        button(R.drawable.ic_snow, c.getString(R.string.dock_climate)) { openClimate(c) }
        button(R.drawable.ic_apps, c.getString(R.string.st_shortcuts_menu)) { ShortcutsPanel.GlobalStrip.openFully(c) }
        return root
    }

    private const val AUXIO_LABEL = "Auxio"

    /** Auxio's screen (its player, where it was left); without Auxio, the app of the player shown. */
    private fun openAuxio(c: Context) {
        val pkg = MediaHub.AUXIO_PKG.takeIf { c.packageManager.getLaunchIntentForPackage(it) != null }
            ?: MediaHub.now.value.packageName ?: return
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
        catch (e: Exception) { Log.w(TAG, "player $pkg: ${e.message}") }
    }

    /**
     * The car's own phone app, as the SAIC bar's Call button (DockBar: com.saicmotor.hmi.btcall's BtCallActivity),
     * never MG4Dash's phone page; com.saicmotor.btphone on firmwares that have it instead.
     */
    private fun openPhone(c: Context) {
        Apps.open(c, Apps.stock(c, Apps.BT_CALL, Apps.BT_PHONE), c.getString(R.string.dock_phone))
    }

    /**
     * The car's own climate page, never MG4Dash's climate page. The SAIC dock has no climate button: SystemUI draws
     * the page as its "hvac page" window, pulled down from the banner's climate area (a touch or a swipe down,
     * StatusBar.startOrCloseHvac), and also opened by its exported page service (PageManagerBinder.openHvac, the same
     * steps): MG4Dash goes through that service ([SaicHvacPage.open]). Where the page is not SystemUI's (A9
     * firmwares) or the service does not answer, the SAIC climate app (com.saicmotor.hvac, or com.saicmotor.hmi.hvac's
     * HvacActivity on old firmwares).
     */
    private fun openClimate(c: Context) {
        Thread {
            if (app.mg4dash.car.SaicHvacPage.open(c)) return@Thread
            main.post { Apps.open(c, Apps.stock(c, Apps.HVAC, Apps.HVAC_HMI), c.getString(R.string.dock_climate)) }
        }.start()
    }
}
