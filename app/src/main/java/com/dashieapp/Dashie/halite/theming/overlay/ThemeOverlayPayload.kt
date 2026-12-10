package com.dashieapp.Dashie.halite.theming.overlay

import android.util.Log
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayloadKeys as K
import org.json.JSONArray
import org.json.JSONObject

/**
 * The theme overlay's moving GIFs, as handed over by `DashieNative.setThemeOverlay(json)` (contract row
 * 184; plan `20261006_NATIVE_THEME_OVERLAY.md`). JS builds it in `theme-overlay-native-payload.js`.
 *
 * 🔴 Kotlin never parses CSS: every length arrives as numbers `{vw, vh, pct, px}`. Every key and enum is
 * read through the GENERATED [ThemeOverlayPayloadKeys], so a renamed key fails `lint:native-overlay-keys`
 * instead of reading as absent here.
 *
 * ALL OR NOTHING, like the JS side: anything unreadable refuses the whole payload with a
 * `DROP: native-overlay <family> <what>` WARN, `setThemeOverlay` returns false, and JS keeps drawing the
 * family in the DOM. A partial native draw would lose movers silently and split one rotation's timing.
 */
data class ThemeOverlayPayload(
    val family: String,
    val elements: Map<String, Element>,
    val sequence: List<Step>
) {
    /** A length is the SUM of its terms. `pct` is of the overlay box's own axis; `px` is a CSS px (one dp). */
    data class Length(val vw: Double = 0.0, val vh: Double = 0.0, val pct: Double = 0.0, val px: Double = 0.0)

    data class Range(val min: Double, val max: Double)

    /** [type] is one of [K.PositionType]; a variable axis carries a % range instead of a length. */
    data class Position(
        val type: String,
        val x: Length?, val y: Length?,
        val xRange: Range?, val yRange: Range?
    )

    /** [bezier] is non-null only for a cubic-bezier easing: x1, y1, x2, y2. */
    data class Movement(val type: String, val distance: Length?, val durationS: Double, val bezier: List<Float>?)

    data class Element(val id: String, val src: String, val width: Length, val position: Position, val movement: Movement)

    sealed class Step {
        data class Show(val elementId: String, val durationS: Double) : Step()
        data class Blank(val durationS: Double) : Step()
    }

    companion object {
        private const val TAG = "NativeThemeOverlay"

        /** Parse, or null after a DROP WARN naming the family and the key it choked on. */
        fun parse(json: String): ThemeOverlayPayload? {
            var family = "?"
            return try {
                val o = JSONObject(json)
                family = o.optString(K.FAMILY, "?")
                val v = o.optInt(K.VERSION, -1)
                if (v != K.PAYLOAD_VERSION) throw Bad("${K.VERSION}=$v, this build reads ${K.PAYLOAD_VERSION}")
                val elements = o.reqArray(K.ELEMENTS).objects().map(::element).associateBy { it.id }
                if (elements.isEmpty()) throw Bad("${K.ELEMENTS} is empty")
                val sequence = o.reqArray(K.SEQUENCE).objects().map { step(it, elements) }
                if (sequence.none { it is Step.Show }) throw Bad("${K.SEQUENCE} shows nothing")
                ThemeOverlayPayload(family, elements, sequence)
            } catch (e: Exception) {
                Log.w(TAG, "DROP: native-overlay $family refused — ${e.message}; JS keeps drawing it")
                null
            }
        }

        private class Bad(msg: String) : Exception(msg)

        private fun element(o: JSONObject): Element {
            val id = o.reqString(K.ID)
            return Element(
                id = id,
                src = at(id, K.SRC) { o.reqString(K.SRC) },
                width = at(id, K.WIDTH) { length(o.reqObject(K.WIDTH)) },
                position = at(id, K.POSITION) { position(o.reqObject(K.POSITION)) },
                movement = at(id, K.MOVEMENT) { movement(o.reqObject(K.MOVEMENT)) }
            )
        }

        /** Prefix a failure with the element and key, so a refusal says exactly what it choked on. */
        private inline fun <T> at(id: String, key: String, block: () -> T): T =
            try { block() } catch (e: Bad) { throw Bad("$id.$key: ${e.message}") }

        private fun position(o: JSONObject): Position {
            val type = o.reqString(K.TYPE)
            if (type !in K.PositionType.ALL) throw Bad("${K.TYPE} '$type' unknown")
            val varX = type == K.PositionType.VARIABLE_X || type == K.PositionType.VARIABLE_XY
            val varY = type == K.PositionType.VARIABLE_Y || type == K.PositionType.VARIABLE_XY
            return Position(
                type = type,
                x = if (varX) null else length(o.reqObject(K.X)),
                y = if (varY) null else length(o.reqObject(K.Y)),
                xRange = if (varX) range(o.reqArray(K.X_RANGE), K.X_RANGE) else null,
                yRange = if (varY) range(o.reqArray(K.Y_RANGE), K.Y_RANGE) else null
            )
        }

        private fun movement(o: JSONObject): Movement {
            val type = o.reqString(K.TYPE)
            if (type !in K.MovementType.ALL) throw Bad("${K.TYPE} '$type' unknown")
            if (type == K.MovementType.NONE) return Movement(type, null, 0.0, null)
            val duration = o.reqNumber(K.DURATION_S)
            if (duration <= 0) throw Bad("${K.DURATION_S}=$duration")
            val easing = o.reqObject(K.EASING)
            val bezier = when (val e = easing.reqString(K.TYPE)) {
                K.Easing.LINEAR -> null
                K.Easing.BEZIER -> easing.reqArray(K.BEZIER).let { a ->
                    if (a.length() != 4) throw Bad("${K.BEZIER} needs 4 numbers")
                    (0 until 4).map { a.getDouble(it).toFloat() }
                }
                else -> throw Bad("${K.EASING} '$e' unknown")
            }
            return Movement(type, length(o.reqObject(K.DISTANCE)), duration, bezier)
        }

        private fun step(o: JSONObject, elements: Map<String, Element>): Step =
            if (o.has(K.BLANK_S)) {
                Step.Blank(o.reqNumber(K.BLANK_S).also { if (it <= 0) throw Bad("${K.BLANK_S}=$it") })
            } else {
                val id = o.reqString(K.ELEMENT)
                if (id !in elements) throw Bad("${K.SEQUENCE} names '$id', which is not in ${K.ELEMENTS}")
                Step.Show(id, o.reqNumber(K.DURATION_S).also { if (it <= 0) throw Bad("$id ${K.DURATION_S}=$it") })
            }

        /** Unknown keys are ignored (the contract's forward-compat rule); an empty length is refused. */
        private fun length(o: JSONObject): Length {
            val keys = listOf(K.VW, K.VH, K.PCT, K.PX)
            if (keys.none { o.has(it) }) throw Bad("length has none of $keys")
            fun n(k: String) = if (o.has(k)) o.reqNumber(k) else 0.0
            return Length(vw = n(K.VW), vh = n(K.VH), pct = n(K.PCT), px = n(K.PX))
        }

        private fun range(a: JSONArray, key: String): Range {
            if (a.length() != 2) throw Bad("$key needs 2 numbers")
            val r = Range(a.getDouble(0), a.getDouble(1))
            if (r.min > r.max) throw Bad("$key [${r.min}, ${r.max}] is reversed")
            return r
        }

        private fun JSONObject.reqString(k: String): String =
            optString(k, "").takeIf { has(k) && it.isNotEmpty() } ?: throw Bad("'$k' missing")
        private fun JSONObject.reqObject(k: String): JSONObject = optJSONObject(k) ?: throw Bad("'$k' missing")
        private fun JSONObject.reqArray(k: String): JSONArray = optJSONArray(k) ?: throw Bad("'$k' missing")
        private fun JSONObject.reqNumber(k: String): Double =
            (opt(k) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: throw Bad("'$k' is not a number")
        private fun JSONArray.objects(): List<JSONObject> =
            (0 until length()).map { optJSONObject(it) ?: throw Bad("entry $it is not an object") }
    }
}
