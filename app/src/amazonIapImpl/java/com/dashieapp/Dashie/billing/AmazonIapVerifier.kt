package com.dashieapp.Dashie.billing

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
 * Posts an Amazon receipt to `amazon-iap-verify`, which is the ONLY thing that can turn a
 * purchase into an entitlement. The device never grants anything itself.
 *
 * ## The mapping this file exists to get right
 *
 * The server distinguishes three failure shapes and so does this client, because
 * collapsing them is a customer-facing defect rather than a tidiness issue:
 *
 *   400 / 409  → [AmazonIapResult.Refused] — a REASON the customer must read: an active
 *                Stripe subscription on this account, or an Amazon account already linked
 *                to a different Dashie account (server amendment ①). Retrying will not help,
 *                and the server's own `message` is the text to show — it names the support
 *                path, and inventing a friendlier one here would lose that.
 *   503        → [AmazonIapResult.Retryable] — "we do not know yet" (RVS throttled, down,
 *                or our own secret is wrong). ⚠️ Showing "declined" here would tell a
 *                customer who HAS paid that they have not, and the purchase is already
 *                complete on Amazon's side, so the error is unrecoverable from their view.
 *   network    → [AmazonIapResult.Retryable] — same reasoning; the receipt is safe and
 *                will be re-delivered by getPurchaseUpdates because we did not fulfil it.
 *
 * ⚠️ THE JWT IS READ PER CALL, never captured. The Supabase JWT rotates (the same reason
 * the HA-token reads in this codebase take a lambda rather than a string), and a verifier
 * holding a token from purchase-flow-start would fail exactly on the slow purchases — the
 * ones where the customer took a while in Amazon's UI.
 */
object AmazonIapVerifier {

    private const val TAG = "AmazonIapVerifier"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private const val GENERIC_RETRY =
        "We could not confirm that purchase yet. It will be restored automatically — no need to buy again."

    /**
     * @param jwtProvider read live at call time; empty means "not signed in", which the
     *   server would answer 401 for anyway — we just say something useful sooner.
     */
    fun verify(
        jwtProvider: () -> String,
        receiptId: String,
        amazonUserId: String,
        onResult: (AmazonIapResult) -> Unit,
    ) {
        val jwt = jwtProvider()
        if (jwt.isEmpty()) {
            Log.w(TAG, "DROP: verify called with no JWT — the purchase cannot be attached to an account")
            onResult(AmazonIapResult.Retryable("Please sign in to Dashie, then reopen this screen — your purchase is safe."))
            return
        }

        val body = JSONObject()
            .put("receipt_id", receiptId)
            .put("amazon_user_id", amazonUserId)
            .toString()
            .toRequestBody("application/json".toMediaType())

        val req = Request.Builder()
            .url("${BuildConfig.SUPABASE_URL}/functions/v1/amazon-iap-verify")
            .header("Authorization", "Bearer $jwt")
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .post(body)
            .build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(TAG, "DROP: verify request failed (${e.message}) — receipt left UNFULFILLED so Amazon re-delivers it")
                onResult(AmazonIapResult.Retryable(GENERIC_RETRY))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    val text = r.body?.string().orEmpty()
                    val json = runCatching { JSONObject(text) }.getOrNull()
                    val serverMessage = json?.optString("message").takeUnless { it.isNullOrBlank() }

                    when {
                        r.code == 200 && json?.optBoolean("granted") == true -> {
                            val renewal = json.optString("renewal_at").takeUnless { it.isBlank() || it == "null" }
                            // 🔴 ROW 196 — carry the entitlement payload through VERBATIM.
                            // `subscription_status` is the presence probe: the server adds the
                            // whole payload or none of it, and its absence means an OLD SERVER
                            // (prod before row 126's deploy), not a malformed one. Passing the raw
                            // body means the device owns no field list and there is nothing here
                            // to drift from contract #108.
                            val entitlement = if (json.has("subscription_status")) text else null
                            if (entitlement == null) {
                                Log.w(TAG, "DROP: verify granted but carried NO entitlement payload " +
                                    "— this server predates row 196, so the device cannot refresh " +
                                    "its subscription prefs from this purchase and will keep " +
                                    "showing its old status (row 196)")
                            }
                            Log.i(TAG, "entitlement granted (renewal=$renewal, " +
                                "payload=${if (entitlement != null) "present" else "ABSENT"})")
                            onResult(AmazonIapResult.Granted(renewal, entitlement))
                        }
                        // 200 with granted:false is the revoke path — the receipt is real but
                        // the subscription is over. Not an error, and not a grant.
                        r.code == 200 -> {
                            Log.i(TAG, "verify says not entitled: ${json?.optString("reason")}")
                            onResult(AmazonIapResult.Refused(
                                serverMessage ?: "That Amazon subscription is no longer active."))
                        }
                        r.code == 400 || r.code == 409 -> {
                            Log.w(TAG, "DROP: verify refused (${r.code}) ${json?.optString("error")}")
                            onResult(AmazonIapResult.Refused(
                                serverMessage ?: "That purchase could not be applied to this Dashie account."))
                        }
                        r.code == 401 -> {
                            Log.w(TAG, "DROP: verify unauthorized — JWT rejected")
                            onResult(AmazonIapResult.Retryable(
                                "Please sign in to Dashie again — your purchase is safe and will be restored."))
                        }
                        else -> {
                            // 404 / 503 / anything else: we do not KNOW. Never a decline.
                            Log.w(TAG, "verify inconclusive (${r.code}) — leaving the receipt unfulfilled")
                            onResult(AmazonIapResult.Retryable(serverMessage ?: GENERIC_RETRY))
                        }
                    }
                }
            }
        })
    }
}
