package com.dashieapp.Dashie.halite.billing

import android.util.Log
import com.dashieapp.Dashie.BuildConfig
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Redeem a promo code against `redeem-promo-code` (contract row 125).
 *
 * Transport copied from `CreditBalanceReader` (OkHttp, JWT + apikey) but **NOT** its
 * `{operation, data}` envelope — `redeem-promo-code` is a standalone function, not a
 * `database-operations` verb.
 *
 * ── 🔴 WHAT THIS CLASS MUST NOT DO: WRITE COPY ──
 *
 * The server returns both `reason` (machine) and `message` (human). **Only `message` is ever shown.**
 * `reason` exists for logs and for branching (e.g. offering Subscribe on `prior_trial`).
 *
 * That split is load-bearing, not stylistic: John ruled the copy **specific where it helps, blurred
 * ONLY on whether a code exists**, so `no_such_code` and `disabled` deliberately share one string.
 * A Kotlin-side message table would re-create exactly the distinction the blur removes — and it
 * would do it silently, because both strings look reasonable in isolation.
 *
 * ── A REFUSAL IS AN HTTP 200 ──
 *
 * `{redeemed:false, reason, message}` arrives with status **200**, not 4xx. Treating non-2xx as
 * "failed" and 2xx as "redeemed" would report every refusal as a success.
 */
object PromoCodeClient {
    private const val TAG = "PromoCode"

    /**
     * Characters in a code (John, 2026-09-13: five, not three). The dialog builds its boxes, input cap
     * and auto-submit from this. `lint:promo-shape` checks it against `FORMAT` and the server.
     */
    const val CODE_LENGTH = 5

    /**
     * The one definition of the format on this side. Mirrors `^[A-Z0-9]{5}$` in `_shared/promo-code.ts`
     * (`PROMO_CODE_ALPHABET`). Digits allowed since 2026-09-17 (John: "2FREE or HOME8"); all ten are
     * legal, and nothing folds `O`→`0` or `I`→`1` — `0FREE` and `OFREE` are two different codes.
     *
     * 🔴 This check runs BEFORE any request and ships in the APK, not in a deploy. Left at `[A-Z]`
     * while the server accepts digits, a device would refuse `2FREE` with nothing sent and nothing
     * logged anywhere. `lint:promo-shape` fails the build on exactly that drift; PromoCodeFormatTest
     * pins the class.
     */
    private val FORMAT = Regex("^[A-Z0-9]{5}$")

    /** `surface` is CHECK-constrained server-side; these two strings are the only legal values here. */
    const val SURFACE_SETTINGS = "settings_native"
    const val SURFACE_PAYWALL = "paywall_native"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /** What the UI renders. [message] is server-authored; never substitute a local string. */
    data class Outcome(
        val redeemed: Boolean,
        val reason: String,
        val message: String,
        val trialDays: Int? = null,
        val newExpiresAt: String? = null,
        /** The success heading — the code's own, or the server's default. Null only from an older function. */
        val successTitle: String? = null,
        /** The campaign's own sentence under the day line. Null when the code has none. */
        val successMessage: String? = null,
        /**
         * The account's entitlement AFTER the redemption, as the server's raw JSON object — handed
         * VERBATIM to `EntitlementApplier.apply`, never parsed here (row 196: a parsed subset would
         * be a second definition of the shape). Null from a function older than the field.
         */
        val entitlementJson: String? = null,
    )

    /** A string field, or null when absent, JSON null, or blank — `optString` alone returns "null" for JSON null. */
    private fun JSONObject.optText(key: String): String? =
        if (isNull(key)) null else optString(key).trim().ifEmpty { null }

    fun isWellFormed(code: String): Boolean = FORMAT.matches(code.uppercase())

    /**
     * POST the code. [onResult] is invoked on a background thread — callers marshal to the UI.
     *
     * ⚠️ Every failure path returns an Outcome with a message rather than throwing: this is wired to
     * a dialog with one button, and a silent failure there reads to the household as a dead button.
     */
    fun redeem(
        jwt: String,
        code: String,
        surface: String,
        deviceId: String?,
        stableDeviceId: String?,
        onResult: (Outcome) -> Unit,
    ) {
        val normalized = code.uppercase()
        if (jwt.isEmpty()) {
            Log.w(TAG, "DROP: redeem — no account JWT; refusing to call")
            onResult(Outcome(false, "no_jwt", "Sign in to use a promo code."))
            return
        }
        if (!isWellFormed(normalized)) {
            // Caught locally so an obviously malformed code does not spend a rate-limit slot.
            onResult(Outcome(false, "bad_format", "Promo codes are five letters or numbers."))
            return
        }

        val body = JSONObject()
            .put("code", normalized)
            .put("surface", surface)
        deviceId?.let { body.put("device_id", it) }
        stableDeviceId?.let { body.put("stable_device_id", it) }

        val request = Request.Builder()
            .url("${BuildConfig.SUPABASE_URL}/functions/v1/redeem-promo-code")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("Authorization", "Bearer $jwt")
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(TAG, "PROMO-REJECT: transport failure — ${e.message}")
                onResult(Outcome(false, "network", "Couldn't reach Dashie. Check the connection."))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    val raw = r.body?.string().orEmpty()
                    val json = try { JSONObject(raw) } catch (e: Exception) { null }

                    if (json == null) {
                        Log.w(TAG, "PROMO-REJECT: unparseable response (HTTP ${r.code})")
                        onResult(Outcome(false, "bad_response", "Something went wrong. Try again."))
                        return
                    }

                    // 401 / 400 carry {error} and no message — those are client bugs or an expired
                    // session, not something to word for the user beyond a nudge.
                    if (json.has("error") && !json.has("message")) {
                        val err = json.optString("error")
                        Log.w(TAG, "PROMO-REJECT: HTTP ${r.code} error=$err")
                        onResult(Outcome(
                            false, err,
                            if (err == "bad_surface") "Something went wrong. Try again."
                            else "Please sign in again."
                        ))
                        return
                    }

                    val redeemed = json.optBoolean("redeemed", false)
                    val reason = json.optString("reason", "unknown")
                    // 🔴 Server copy, rendered as-is. The fallback is only for a malformed payload.
                    val message = json.optString("message").ifEmpty {
                        if (redeemed) "Promo applied." else "That code can't be used."
                    }
                    if (!redeemed) Log.i(TAG, "PROMO-REJECT: reason=$reason (HTTP ${r.code})")
                    else Log.i(TAG, "promo redeemed: reason=$reason days=${json.optInt("trial_days", -1)}")

                    onResult(Outcome(
                        redeemed = redeemed,
                        reason = reason,
                        message = message,
                        trialDays = if (json.has("trial_days")) json.optInt("trial_days") else null,
                        newExpiresAt = json.optString("new_expires_at").ifEmpty { null },
                        // Server copy again, verbatim. `json.optString("…")` is spelled out so
                        // lint:promo-shape ③ sees both reads and gates them against the handler.
                        successTitle = if (json.has("success_title")) json.optText("success_title") else null,
                        successMessage = if (json.has("success_message")) json.optText("success_message") else null,
                        entitlementJson = json.optJSONObject("entitlement")?.toString(),
                    ))
                }
            }
        })
    }
}
