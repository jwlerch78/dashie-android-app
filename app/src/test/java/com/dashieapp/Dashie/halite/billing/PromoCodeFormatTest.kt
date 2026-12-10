package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * **Promo codes are exactly FIVE characters on this side** — five, not three (John, 2026-09-13: "make
 * our promo codes 5 letters instead of 3"), and **letters OR DIGITS** since 2026-09-17 (John: "…accept
 * #s in additon to letters. So we can do things like 2FREE or HOME8 as codes").
 * Plans: `.reference/build-plans/20260913_PROMO_FIVE_LETTERS.md`, `.reference/threads/PROMO-DIGITS-BRIEF.md`.
 *
 * Kotlin validates locally before spending a rate-limit slot, so drift here fails in the quiet
 * direction: a real code is refused on the device and no server log records it (row 129). That is why
 * the CHARACTER CLASS is pinned here and not only the length — and it matters more than the length did,
 * because Kotlin ships in the APK rather than in a deploy, so a device on an older APK refuses a digit
 * code the server would accept. The server's copy of the rule is `_shared/promo-code.ts`
 * (`PROMO_CODE_ALPHABET`); `lint:promo-shape` compares the two.
 *
 * Hard cut (John, D2): a 3-letter code is refused like any other wrong length, not grandfathered.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PromoCodeFormatTest {

    @Test
    fun fiveLettersInAnyCasingAreWellFormed() {
        assertEquals(true, PromoCodeClient.isWellFormed("ABCDE"))
        assertEquals(true, PromoCodeClient.isWellFormed("abcde"))
    }

    @Test
    fun fourAndSixLettersAreRefused() {
        assertEquals("4 letters", false, PromoCodeClient.isWellFormed("ABCD"))
        assertEquals("6 letters", false, PromoCodeClient.isWellFormed("ABCDEF"))
    }

    @Test
    fun theOldThreeLetterLengthIsRefused() {
        assertEquals(false, PromoCodeClient.isWellFormed("POP"))
    }

    @Test
    fun punctuationIsRefusedAtFive() {
        // 🔀 2026-09-17: this test used to assert "ABCD1" was REFUSED, because the class was letters
        // only. Digits are now legal; punctuation still is not.
        assertEquals(false, PromoCodeClient.isWellFormed("AB-DE"))
        assertEquals(false, PromoCodeClient.isWellFormed("AB DE"))
        assertEquals(false, PromoCodeClient.isWellFormed("AB_DE"))
        assertEquals(false, PromoCodeClient.isWellFormed(""))
    }

    // ── Digits (John, 2026-09-17) ───────────────────────────────────────────────────────────────

    @Test
    fun digitCodesAreWellFormed() {
        assertEquals("John's own example", true, PromoCodeClient.isWellFormed("2FREE"))
        assertEquals("trailing digit", true, PromoCodeClient.isWellFormed("HOME8"))
        assertEquals(true, PromoCodeClient.isWellFormed("ABCD1"))
        assertEquals(true, PromoCodeClient.isWellFormed("FR33Z"))
        // All ten digits are legal. John said he will avoid 1 and 0 when he names a campaign, which is
        // a choice at naming time, not a rule the software enforces.
        assertEquals(true, PromoCodeClient.isWellFormed("12345"))
        assertEquals(true, PromoCodeClient.isWellFormed("10ABC"))
    }

    @Test
    fun digitCodesAreUppercasedNotRejected() {
        assertEquals(true, PromoCodeClient.isWellFormed("2free"))
        assertEquals(true, PromoCodeClient.isWellFormed("home8"))
    }

    @Test
    fun digitCodesObeyTheSameLength() {
        assertEquals("4 with a digit", false, PromoCodeClient.isWellFormed("2FRE"))
        assertEquals("6 with a digit", false, PromoCodeClient.isWellFormed("2FREEE"))
    }

    @Test
    fun letterOnlyCodesStillWork() {
        // CODEA is a real staging code with redemptions (read-only check, 2026-09-17). Widening the
        // class must not invalidate anything that was already valid.
        assertEquals(true, PromoCodeClient.isWellFormed("CODEA"))
        assertEquals(true, PromoCodeClient.isWellFormed("PARTY"))
    }

    @Test
    fun zeroAndOhAreDistinctAndNeitherIsFolded() {
        // Folding O→0 would merge two codes an admin can create separately, and redeem the wrong
        // campaign with nothing to show it happened. Both are valid, and they stay different strings.
        assertEquals(true, PromoCodeClient.isWellFormed("0FREE"))
        assertEquals(true, PromoCodeClient.isWellFormed("OFREE"))
        assertEquals(true, PromoCodeClient.isWellFormed("1DEAL"))
        assertEquals(true, PromoCodeClient.isWellFormed("IDEAL"))
        assertTrue("0FREE" != "OFREE".uppercase())
    }

    /** The dialog builds one box per letter from CODE_LENGTH, not from hard-coded views. */
    @Test
    fun theDialogInflatesOneBoxPerLetter() {
        val (_, container) = inflateDialog()
        val boxes = PromoCodeDialog.inflateLetterBoxes(LayoutInflater.from(container.context), container)
        assertEquals(PromoCodeClient.CODE_LENGTH, boxes.size)
        assertEquals(PromoCodeClient.CODE_LENGTH, container.childCount)
        assertEquals("the last box has no trailing gap", 0,
            (boxes.last().layoutParams as LinearLayout.LayoutParams).marginEnd)
    }

    /**
     * Five boxes must fit inside the dialog's content width (O's condition 4). At the old sizes
     * (48dp boxes, 10dp gaps, 280dp dialog) five boxes were 280dp in a 232dp content area.
     */
    @Test
    fun fiveBoxesFitInsideTheDialog() {
        val (root, container) = inflateDialog()
        val boxes = PromoCodeDialog.inflateLetterBoxes(LayoutInflater.from(container.context), container)
        val row = boxes.sumOf { box ->
            val lp = box.layoutParams as LinearLayout.LayoutParams
            lp.width + lp.marginStart + lp.marginEnd
        }
        val content = root.layoutParams.width - root.paddingLeft - root.paddingRight
        assertTrue("box row ${row}px is wider than the dialog content ${content}px", row <= content)
    }

    /** Inflated into a parent so the root keeps its fixed layout_width. */
    private fun inflateDialog(): Pair<View, LinearLayout> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val root = LayoutInflater.from(activity)
            .inflate(R.layout.dialog_promo_code, FrameLayout(activity), false)
        return root to root.findViewById(R.id.codeContainer)
    }
}
