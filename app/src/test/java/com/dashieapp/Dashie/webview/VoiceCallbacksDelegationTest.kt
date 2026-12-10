package com.dashieapp.Dashie.webview

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `DashieJSBridge.VoiceCallbacks` is consumed through Kotlin interface delegation
 * (`MainActivity: VoiceCallbacks by JsBridgeVoiceCallbacks(...)`). These tests assert the one
 * property that matters at that seam: **the implementor's value reaches the delegating host.**
 * `getVoiceCapabilities` (row 68) is the most costly member to lose quietly — it feeds
 * `user_devices.settings.aiVoice.voiceCapabilities`, so a silent `""` would leave the console
 * card's hide-rule reading an empty field, the exact "authored but unreached" outcome Thread B
 * refused to build on.
 *
 * 🔻 **What this does NOT guard, stated because I checked rather than assumed.**
 * `DashieJSBridge` carries two notes (on `onShowVoiceNotice` and `onShowHaCommandResult`) saying
 * a member with a default body *"is NOT forwarded by the Callbacks object's `by`-delegation, so
 * it would run the empty default instead of JsBridgeVoiceCallbacks' override"* — recorded as a
 * standing rule in memory `kotlin_jsbridge_delegation_gotcha`. **I fault-injected exactly that
 * (gave `getVoiceCapabilities` a `= ""` default body) and these tests still PASSED**: with this
 * Kotlin version and this shape — a default body on the interface, overridden by the delegate
 * class, consumed via `by` — the override wins.
 *
 * ⇒ So this file is a forwarding assertion, **not** a guard against that gotcha, and I am not
 * labelling it as one. The rule still stands and the members here stay ABSTRACT: abstract is
 * free, it is the file's convention, and a comment I could not reproduce is a weaker reason to
 * abandon a safe convention than to keep it. But if someone later relies on that note to explain
 * a live defect, know that the simple reproduction does not fire — the real one must need a
 * shape neither the note nor this test names.
 */
class VoiceCallbacksDelegationTest {

    private class Fake : DashieJSBridge.VoiceCallbacks {
        override fun onShowVoiceNotice(message: String, detail: String) {}
        override fun onShowHaCommandResult(message: String, command: String) {}
        override fun getVoiceCapabilities(): String = SENTINEL
    }

    /** Exactly how MainActivity consumes it. */
    private class Host(inner: DashieJSBridge.VoiceCallbacks) : DashieJSBridge.VoiceCallbacks by inner

    @Test
    fun `getVoiceCapabilities survives by-delegation`() {
        assertEquals(
            "the implementor's value must reach the delegating host",
            SENTINEL, Host(Fake()).getVoiceCapabilities()
        )
    }

    /** The two members the notes were written for — same forwarding property. */
    @Test
    fun `the previously-bitten members still forward`() {
        var noticed = false
        var carded = false
        val impl = object : DashieJSBridge.VoiceCallbacks {
            override fun onShowVoiceNotice(message: String, detail: String) { noticed = true }
            override fun onShowHaCommandResult(message: String, command: String) { carded = true }
            override fun getVoiceCapabilities(): String = SENTINEL
        }
        val host = Host(impl)
        host.onShowVoiceNotice("m", "d")
        host.onShowHaCommandResult("m", "c")
        assertEquals(true, noticed)
        assertEquals(true, carded)
    }

    private companion object { const val SENTINEL = "{\"stackUp\":true}" }
}
