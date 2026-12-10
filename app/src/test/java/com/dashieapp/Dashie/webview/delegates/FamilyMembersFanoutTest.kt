package com.dashieapp.Dashie.webview.delegates

import com.dashieapp.Dashie.halite.settings.data.FamilyMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Frozen-counts **site 4**: the music profile manager's family list (board need 120).
 *
 * Sites 1-3 were swept in vc198 (`MainControlCenterFactory.applyBridgeCallbacks`). This one was
 * deferred three times because it was not the same defect twice over, and a re-apply bolted onto
 * the old shape would have made it worse:
 *
 *  · **A — recreation.** `settingsDataDelegate` is a per-bridge instance, and the music wiring ran
 *    only from `initializeMusicPlayer()` (registry init), which the nightly WebView recreation
 *    does not re-reach. After 06:00 the wiring pointed at a dead delegate.
 *  · **B — the clobber, which has nothing to do with recreation.** The music consumer CHAINED onto
 *    `onFamilyMembersLoaded`, a slot the Family settings page re-ASSIGNS on every page open
 *    (`FamilySettings.wireFamilyBridgeCallbacks`). Opening Settings → Family dropped the chain for
 *    the rest of the process — silently.
 *  · **C — the trap in the obvious fix.** Re-applying a *chain* on each recreation double-invokes;
 *    that is the non-idempotency that forced a WeakReference guard on site 3's `addStateListener`.
 *
 * The fix removes the chain rather than guarding it: the music consumer owns
 * `onFamilyMembersUpdated`, a persistent slot nothing else assigns, so re-wiring is a plain
 * idempotent assignment and can safely live in `HaliteComponentWiring.wireAll()`.
 *
 * Robolectric only because `org.json` is an Android stub on the JVM classpath — no device
 * behaviour here.
 *
 * **Rule 9 — each leg was shown RED by restoring the shipped code before being trusted; the
 * injections are recorded in A-status s184.**
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FamilyMembersFanoutTest {

    private fun payload(vararg ids: String) =
        ids.joinToString(",", "[", "]") { """{"id":"$it","full_name":"$it"}""" }

    /** Exactly what `FamilySettings.wireFamilyBridgeCallbacks()` does to the settings slot. */
    private fun JsBridgeSettingsDataDelegate.simulateFamilyPageOpen(sink: MutableList<String>) {
        onFamilyMembersLoaded = { members -> members.forEach { sink.add(it.id) } }
    }

    /** Exactly what `MediaComponentInit.loadFamilyMembersForMusicProfile()` does. */
    private fun JsBridgeSettingsDataDelegate.wireMusicProfile(sink: MutableList<List<FamilyMember>>) {
        onFamilyMembersUpdated = { members -> sink.add(members) }
    }

    // ── B: the clobber ──────────────────────────────────────────────
    /**
     * 🔴 The defect that did NOT need a recreation. RED on the shipped code: with the music
     * consumer chained onto `onFamilyMembersLoaded`, the Family page's assignment replaces the
     * chain and the music sink stays empty forever after.
     */
    @Test
    fun musicProfileSurvivesTheFamilyPageTakingOverItsSlot() {
        val delegate = JsBridgeSettingsDataDelegate()
        val music = mutableListOf<List<FamilyMember>>()
        val settings = mutableListOf<String>()

        delegate.wireMusicProfile(music)
        delegate.simulateFamilyPageOpen(settings)   // the clobber

        delegate.onFamilyMembersLoaded(payload("a", "b"))

        assertEquals("the Settings page still gets its members", listOf("a", "b"), settings)
        assertEquals("the music profile must NOT have been clobbered", 1, music.size)
        assertEquals(listOf("a", "b"), music.single().map { it.id })
    }

    /** The reverse order must hold too — a page open before the music wiring. */
    @Test
    fun theTwoConsumersAreIndependentInEitherOrder() {
        val delegate = JsBridgeSettingsDataDelegate()
        val music = mutableListOf<List<FamilyMember>>()
        val settings = mutableListOf<String>()

        delegate.simulateFamilyPageOpen(settings)
        delegate.wireMusicProfile(music)

        delegate.onFamilyMembersLoaded(payload("a"))

        assertEquals(listOf("a"), settings)
        assertEquals(1, music.size)
    }

    // ── C: idempotency ──────────────────────────────────────────────
    /**
     * 🔴 The trap in the obvious fix. `wireAll()` re-runs on every bridge, and at boot it runs
     * after registry init, so the wiring WILL be applied more than once against one delegate.
     * A chaining implementation passes every other test in this file and fails this one by
     * invoking the music consumer twice per update, forever.
     */
    @Test
    fun reWiringTheSameDelegateDeliversExactlyOnce() {
        val delegate = JsBridgeSettingsDataDelegate()
        val music = mutableListOf<List<FamilyMember>>()

        delegate.wireMusicProfile(music)
        delegate.wireMusicProfile(music)
        delegate.wireMusicProfile(music)

        delegate.onFamilyMembersLoaded(payload("a"))

        assertEquals("re-wiring must be idempotent, not additive", 1, music.size)
    }

    // ── A: recreation ───────────────────────────────────────────────
    /**
     * The property that makes re-wiring MANDATORY rather than optional: a new bridge means a new
     * delegate, and nothing carries over. This is what froze the list at 06:00.
     */
    @Test
    fun aNewBridgeGenerationCarriesNoneOfThePreviousWiring() {
        val old = JsBridgeSettingsDataDelegate()
        val music = mutableListOf<List<FamilyMember>>()
        old.wireMusicProfile(music)

        val fresh = JsBridgeSettingsDataDelegate()   // what a recreated bridge builds
        assertNull("a fresh delegate must not inherit the old consumer", fresh.onFamilyMembersUpdated)

        fresh.onFamilyMembersLoaded(payload("a"))
        assertTrue("the old wiring is dead — this is the frozen-counts defect", music.isEmpty())

        fresh.wireMusicProfile(music)                // what wireAll() now does
        fresh.onFamilyMembersLoaded(payload("a"))
        assertEquals("after re-wiring the music profile updates again", 1, music.size)
    }

    /** The persistent Control Center slot (site 2) must keep working alongside the new one. */
    @Test
    fun theCountSlotStillFiresForEveryConsumer() {
        val delegate = JsBridgeSettingsDataDelegate()
        var count = -1
        val music = mutableListOf<List<FamilyMember>>()
        delegate.onFamilyCountUpdated = { count = it }
        delegate.wireMusicProfile(music)

        delegate.onFamilyMembersLoaded(payload("a", "b", "c"))

        assertEquals(3, count)
        assertEquals(1, music.size)
    }
}
