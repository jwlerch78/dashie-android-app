package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import android.util.Log
import com.dashieapp.Dashie.halite.widgets.NativeWidgetVisibilityGate

/**
 * NO-OP side of the trial-UI seam: the Dashie Kids flavors only (D-516, O 10-26 ruling (d)). The chip's tap fires the
 * SUBSCRIBE broadcast, so it sells too. See this set's TrialExpiredOverlayManager for why the impl is not compiled into
 * Kids at all. API identical to src/trialUiImpl's on purpose; never names a layout resource.
 */
class TrialCountdownChipManager(
    @Suppress("UNUSED_PARAMETER") activity: Activity,
    @Suppress("UNUSED_PARAMETER") visibilityGate: NativeWidgetVisibilityGate? = null
) {
    init { Log.w(TAG, "DROP: KIDSAPP trial chip built in Dashie Kids - this flavor has no trial UI, nothing shows") }

    fun refresh() { Log.w(TAG, "DROP: KIDSAPP trial chip refresh in Dashie Kids - nothing shows") }

    private companion object { const val TAG = "TrialCountdownChip" }
}
