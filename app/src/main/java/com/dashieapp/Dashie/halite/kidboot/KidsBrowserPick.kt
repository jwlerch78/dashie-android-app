package com.dashieapp.Dashie.halite.kidboot

/**
 * D-512 (b): which app a PIN-gated link from Dashie Kids opens in. Measured on vc474 (10-25): a plain ACTION_VIEW raised
 * the system "Open with" chooser with Dashie Kids itself listed first, beside Dashie (Staging), Dashie Kids and Dashie
 * (Local), on the app reviewer's own path (Parents -> Privacy policy). IR (O 141852d93): open a browser, never one of
 * ours. "Ours" is a NAMESPACE, not our own package: a family tablet that also has the dashboard would still offer
 * "Dashie", which keeps its browser filter by design (O c25060f1d).
 *
 * Order: the system default browser if it is not ours -> the only remaining candidate -> a chooser with ours excluded ->
 * nothing (no browser outside Dashie). Pure, so the order is under test without a PackageManager.
 */
object KidsBrowserPick {
    sealed class Pick {
        data class Package(val pkg: String) : Pick()
        /** Several browsers that are not ours, and none is the default: the parent picks. Ours are excluded by the caller. */
        data class Chooser(val browsers: List<String>) : Pick()
        object None : Pick()
    }

    private val OUR_NAMESPACES = listOf("com.dashieapp.", "org.getchickadee.")

    fun isOurs(pkg: String): Boolean = OUR_NAMESPACES.any { pkg.startsWith(it) }

    /**
     * @param candidates packages that can open the https link (PackageManager.queryIntentActivities)
     * @param defaultPkg PackageManager.resolveActivity(MATCH_DEFAULT_ONLY)'s package: "android" when there is no default
     */
    fun pick(candidates: List<String>, defaultPkg: String?): Pick {
        val theirs = candidates.filterNot(::isOurs).distinct()
        return when {
            theirs.isEmpty() -> Pick.None
            defaultPkg != null && defaultPkg in theirs -> Pick.Package(defaultPkg)
            theirs.size == 1 -> Pick.Package(theirs[0])
            else -> Pick.Chooser(theirs)
        }
    }
}
