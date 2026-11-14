package app.mg4dash.map

import android.content.Context
import android.location.Location
import android.view.ViewGroup

/**
 * The App card's map, without a map: the OpenStreetMap map (osmdroid) is removed from this build, the card
 * only shows the app chosen for it (long press › Other app…). This stand-in keeps the map's place in the code
 * and draws nothing; the card shows a hint while no app is chosen.
 */
class MapCard(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") holder: ViewGroup) {
    /** One finger moves the map (unused: no map). */
    var oneFingerPan = false
    /** Double tap on the map (never called: no map to touch). */
    var onDoubleTap: (() -> Unit)? = null
    /** Heading-up following (no map: north up, never toggled). */
    val headingUp = false
    /** No map to show. */
    val available = false

    fun update(@Suppress("UNUSED_PARAMETER") location: Location) {}
    fun recenter(@Suppress("UNUSED_PARAMETER") location: Location?) {}
    fun onResume() {}
    fun onPause() {}
}
