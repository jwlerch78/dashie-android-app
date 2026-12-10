package com.dashieapp.Dashie.halite.screensaver

import android.content.Context
import android.util.Log
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * D-353 (John 2026-10-20, "Yes - let's fix this and have everything match."): the weather card's "H:84° L:69°" read
 * `forecast.first()`, but both parse paths skip TODAY, so it showed TOMORROW's. The same view draws the screensaver card
 * AND the dashboard weather widget (daily + hourly). Today is now carried separately; `forecast` still starts at tomorrow.
 *
 * Fixtures make today and tomorrow DIFFERENT (84/69 vs 70/55) so a test that only asserts "shows a H/L" cannot pass on
 * the old read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherTodayHighLowTest {

    private lateinit var ctx: Context
    private lateinit var provider: WeatherDataProvider

    private fun day(offset: Int): String {
        val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        provider = WeatherDataProvider(HalitePreferences(ctx))
        ShadowLog.clear()
    }

    private fun openMeteoJson(includeToday: Boolean = true): String {
        val offsets = if (includeToday) listOf(0, 1, 2) else listOf(1, 2)
        val highs = mapOf(0 to 84.0, 1 to 70.0, 2 to 72.0)
        val lows = mapOf(0 to 69.0, 1 to 55.0, 2 to 56.0)
        return JSONObject().apply {
            put("current_weather", JSONObject().put("temperature", 81.0).put("weathercode", 0).put("windspeed", 3.0))
            put("daily", JSONObject().apply {
                put("time", JSONArray(offsets.map { day(it) }))
                put("temperature_2m_max", JSONArray(offsets.map { highs[it] }))
                put("temperature_2m_min", JSONArray(offsets.map { lows[it] }))
                put("weathercode", JSONArray(offsets.map { 0 }))
            })
        }.toString()
    }

    private fun haDailyJson(includeToday: Boolean = true): String {
        val days = mutableListOf<JSONObject>()
        if (includeToday) days += JSONObject().put("datetime", "${day(0)}T00:00:00-04:00").put("temperature", 84.0).put("templow", 69.0)
        days += JSONObject().put("datetime", "${day(1)}T00:00:00-04:00").put("temperature", 70.0).put("templow", 55.0)
        days += JSONObject().put("datetime", "${day(2)}T00:00:00-04:00").put("temperature", 72.0).put("templow", 56.0)
        return JSONObject().put("service_response",
            JSONObject().put("weather.forecast_home", JSONObject().put("forecast", JSONArray(days)))).toString()
    }

    private fun oldLine(d: WeatherDataProvider.WeatherData) =
        d.forecast.first().let { "H:${Math.round(it.tempHigh)}° L:${Math.round(it.tempLow)}°" }

    // ── Open-Meteo path ──

    @Test
    fun openMeteo_capturesToday_andForecastStillStartsTomorrow() {
        val d = provider.parseOpenMeteoJson(openMeteoJson(), "F")!!
        assertEquals(84.0, d.todayHigh!!, 0.0)
        assertEquals(69.0, d.todayLow!!, 0.0)
        assertEquals("forecast must still start at tomorrow", 70.0, d.forecast.first().tempHigh, 0.0)
        assertEquals(2, d.forecast.size)
        val line = WeatherClockOverlayView.todayHighLowText(d)
        assertEquals("H:84° L:69°", line)
        // The defect leg: the old read gives tomorrow's, and the card must not show it.
        assertNotEquals(oldLine(d), line)
    }

    @Test
    fun openMeteo_withoutToday_givesNoHighLow() {
        val d = provider.parseOpenMeteoJson(openMeteoJson(includeToday = false), "F")!!
        assertNull(d.todayHigh)
        assertNull(WeatherClockOverlayView.todayHighLowText(d))
    }

    // ── HA path ──

    @Test
    fun ha_capturesToday_andForecastStillStartsTomorrow() {
        val p = provider.parseHaDailyServiceResponse(haDailyJson())
        assertEquals(84.0, p.todayHigh!!, 0.0)
        assertEquals(69.0, p.todayLow!!, 0.0)
        assertEquals(70.0, p.forecast.first().tempHigh, 0.0)
        assertEquals(2, p.forecast.size)
    }

    @Test
    fun ha_withoutToday_givesNull_andMergeTakesOpenMeteosToday() {
        val p = provider.parseHaDailyServiceResponse(haDailyJson(includeToday = false))
        assertNull(p.todayHigh)
        val ha = WeatherDataProvider.WeatherData("sunny", 80.0, "°F", null, null, null, p.forecast,
            todayHigh = p.todayHigh, todayLow = p.todayLow)
        val om = provider.parseOpenMeteoJson(openMeteoJson(), "F")!!
        val merged = provider.mergeHaWithOpenMeteo(ha, om)
        assertEquals("H:84° L:69°", WeatherClockOverlayView.todayHighLowText(merged))
    }

    @Test
    fun merge_prefersHasPair_neverMixesSources() {
        val ha = WeatherDataProvider.WeatherData("sunny", 80.0, "°F", null, null, null, emptyList(),
            todayHigh = 90.0, todayLow = 75.0)
        val omOnlyHigh = WeatherDataProvider.WeatherData("sunny", 80.0, "°F", null, null, null, emptyList(),
            todayHigh = 84.0, todayLow = 69.0)
        assertEquals("H:90° L:75°", WeatherClockOverlayView.todayHighLowText(provider.mergeHaWithOpenMeteo(ha, omOnlyHigh)))
        val haHalf = ha.copy(todayLow = null)
        assertEquals("H:84° L:69°", WeatherClockOverlayView.todayHighLowText(provider.mergeHaWithOpenMeteo(haHalf, omOnlyHigh)))
    }

    // ── Cache ──

    @Test
    fun cache_roundTripsToday() {
        val d = provider.parseOpenMeteoJson(openMeteoJson(), "F")!!
        val back = provider.deserializeWeather(provider.serializeWeather(d))
        assertEquals(84.0, back.todayHigh!!, 0.0)
        assertEquals(69.0, back.todayLow!!, 0.0)
    }

    @Test
    fun oldCacheBlob_rendersNoLine_andLogsTheDrop() {
        // A blob as a pre-D-353 build wrote it: no todayHigh/todayLow keys.
        val blob = provider.serializeWeather(provider.parseOpenMeteoJson(openMeteoJson(), "F")!!).apply {
            remove("todayHigh"); remove("todayLow")
        }
        val old = provider.deserializeWeather(blob)
        assertNull(old.todayHigh)

        val view = WeatherClockOverlayView(ctx)
        view.updateWeather(old)
        val hiLo = WeatherClockOverlayView::class.java.getDeclaredField("highLowText")
            .apply { isAccessible = true }.get(view) as TextView
        assertEquals("no fallback to forecast.first() (tomorrow's)", "", hiLo.text.toString())
        assertTrue("DROP warn logged", ShadowLog.getLogsForTag("WeatherOverlay")
            .any { it.type == Log.WARN && it.msg.contains("DROP: WEATHER_HILO") })

        // And the same view shows today's once a fresh fetch lands.
        view.updateWeather(provider.parseOpenMeteoJson(openMeteoJson(), "F")!!)
        assertEquals("H:84° L:69°", hiLo.text.toString())
    }
}
