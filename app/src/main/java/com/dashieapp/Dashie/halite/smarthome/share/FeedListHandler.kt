package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import org.json.JSONObject
import java.net.InetAddress

/**
 * `POST /feeds` (contract row 210): the SAME request, verifier and gate as `/logins`, signed over route `/feeds`, so a
 * `/logins` signature is refused here as `bad_signature` and vice versa. A refused requester learns nothing, not even
 * how many cameras the house has. The answer is [FeedList]: camera parts, never a login.
 */
class FeedListHandler(
    private val verifier: ShareRequestVerifier,
    private val rules: () -> List<JSONObject>,
    private val store: CredentialStore,
    private val transport: () -> String,
) {
    fun handle(peer: InetAddress, body: String): LoginShareHandler.Response {
        val req = LoginShareHandler.parse(body) ?: return LoginShareHandler.refused(400, ShareRequestVerifier.Reason.MALFORMED)
        return when (val o = verifier.verify(peer, req, RequestSignature.FEEDS)) {
            is ShareRequestVerifier.Outcome.Refuse -> LoginShareHandler.refused(403, o.reason)
            is ShareRequestVerifier.Outcome.Send -> {
                val list = FeedList.build(rules(), store.list(), transport())
                Log.i(TAG, "SMARTHOME_FEEDS_SENT cameras=${list.getJSONArray("cameras").length()} " +
                    "omitted=${list.getJSONArray("omitted").length()} to=${o.key.deviceId}")
                LoginShareHandler.Response(200, list)
            }
        }
    }

    companion object { private const val TAG = "SmartHomeShare" }
}
