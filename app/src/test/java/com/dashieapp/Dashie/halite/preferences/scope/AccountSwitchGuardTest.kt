package com.dashieapp.Dashie.halite.preferences.scope

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.SupabaseTokenExtractor
import com.dashieapp.Dashie.halite.preferences.AccountPreferences
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.SettingsSyncNotifier
import com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyRegistrar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * D-281: an account change that skipped the native sign-out still gets the sign-out sweep, through the real writer
 * (SupabaseTokenExtractor.cache). Found on the Fire 10-16: jwlerch → veeva left jwlerch's device key active and its
 * account-scoped prefs in place.
 * Mutations: drop the guard call in cache() ⇒ the switch leg reddens; sweep with no notifier ⇒ the refusal leg
 * reddens; drop KEEP_CACHED ⇒ the unusable-id leg reddens; drop the bracket ⇒ the no-upload leg reddens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountSwitchGuardTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val conn = ConnectionPreferences(ctx)
    private val origParts = AccountSwitchGuard.parts
    private val origSweep = AccountSwitchGuard.sweep
    private val origCall = DeviceKeyRegistrar.call
    private val dispatched = mutableListOf<String>()
    private val notifier = SettingsSyncNotifier(ctx) { dispatched += it }
    private var sweeps = 0
    private var kidResets = 0
    private var jwtAtSweep: String? = null

    @Before fun setUp() {
        AccountSwitchGuard.parts = { AccountSwitchGuard.Parts(ctx, notifier) { kidResets++ } }
        AccountSwitchGuard.sweep = { _, _ -> sweeps++; jwtAtSweep = conn.supabaseJwt }
        DeviceKeyRegistrar.call = { _, _, _, _ -> null }
        conn.supabaseJwt = "jwt-A"
        conn.supabaseUserId = A
    }

    @After fun tearDown() {
        AccountSwitchGuard.parts = origParts
        AccountSwitchGuard.sweep = origSweep
        DeviceKeyRegistrar.call = origCall
    }

    private fun adopt(userId: String, jwt: String = "jwt-B") =
        SupabaseTokenExtractor.cache(conn, SupabaseTokenExtractor.TokenResult(jwt, 0L, userId, "b@example.com"))

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    @Test fun a_different_account_is_swept_first_with_the_old_jwt_then_adopted() {
        adopt(B)
        assertEquals(1, sweeps)
        assertEquals("the key revoke must authenticate as the OLD account", "jwt-A", jwtAtSweep)
        assertEquals(1, kidResets)
        assertEquals(B, conn.supabaseUserId)
        assertEquals("jwt-B", conn.supabaseJwt)
        val account = AccountPreferences(ctx)
        assertTrue("the page is signed in as B: the native identity must say so", account.isLinked)
        assertEquals(B, account.authUserId)
        assertEquals("b@example.com", account.email)
    }

    @Test fun control_a_refresh_of_the_same_account_does_not_sweep() {
        adopt(A, jwt = "jwt-A2")
        assertEquals(0, sweeps)
        assertEquals("jwt-A2", conn.supabaseJwt)
        // The no-sweep outcome must be a POSITIVE line, or on a device it reads the same as "the guard never ran" (X).
        val adopts = org.robolectric.shadows.ShadowLog.getLogsForTag("AccountSwitchGuard")
            .filter { it.msg.startsWith("ACCOUNT_ADOPT via=extractAndCache same=${A.take(8)}") }
        assertEquals(1, adopts.size)
    }

    @Test fun control_nothing_cached_adopts_without_a_sweep() {
        conn.supabaseUserId = ""
        adopt(B)
        assertEquals(0, sweeps)
        assertEquals(B, conn.supabaseUserId)
    }

    /** The arm that matters most: a sweep fired on garbage is worse than one that doesn't fire, and a blank written
     *  over A would make the NEXT real switch invisible (cached blank ⇒ no sweep). */
    @Test fun an_unusable_incoming_id_never_sweeps_and_keeps_the_cached_one() {
        for (bad in listOf("", "   ", "undefined", "null", "not-a-uuid", "$A-extra")) {
            adopt(bad)
            assertEquals("no sweep for '$bad'", 0, sweeps)
            assertEquals("cached id kept for '$bad'", A, conn.supabaseUserId)
        }
        adopt(B)
        assertEquals("the next REAL switch is still seen", 1, sweeps)
    }

    @Test fun no_notifier_refuses_rather_than_sweeping_unbracketed() {
        AccountSwitchGuard.parts = { null }
        assertEquals(AccountSwitchGuard.Decision.REFUSED, AccountSwitchGuard.beforeAdopting(conn, B, "test"))
        assertEquals(0, sweeps)
        assertEquals(0, kidResets)
    }

    /** The REAL sweep, bracketed by the resolved notifier: B's cloud must not receive A's cleared synced keys.
     *  CONTROL first: the same clear with no bracket DOES dispatch, so an empty list below is the bracket working. */
    @Test fun the_real_sweep_uploads_nothing_into_the_new_account() {
        AccountSwitchGuard.sweep = origSweep
        notifier.start()
        // A KEYED synced key the sweep removes one by one. A whole-file store would not do: its clear() reaches the
        // listener as a null key, which never dispatches, so the leg passed with the bracket removed (mutant M4, 10-16).
        val lite = ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)
        lite.edit().putString("ai_personality_id", "a-persona").commit()
        settle()
        assertTrue("control: an unbracketed synced write dispatches, got $dispatched", "aiVoice" in dispatched)

        dispatched.clear()
        adopt(B)
        settle()
        assertFalse("control: the sweep really ran (A's key removed)", lite.contains("ai_personality_id"))
        assertEquals("A's cleared keys must not upload into B", emptyList<String>(), dispatched)
    }

    companion object {
        const val A = "d315c3bf-3700-4000-8000-000000000001"
        const val B = "bc5b28f5-4759-4032-9418-000000000002"
    }
}
