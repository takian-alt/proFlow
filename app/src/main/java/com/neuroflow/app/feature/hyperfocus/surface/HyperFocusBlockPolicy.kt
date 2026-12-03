package com.neuroflow.app.feature.hyperfocus.surface

import com.neuroflow.app.feature.hyperfocus.data.HyperFocusPreferences

enum class HyperFocusAppPreset(val title: String, val subtitle: String) {
    BLOCK_DISTRACTIONS("Block Distractions", "Blocks social, video, games & shopping"),
    STRICT_UTILITIES("Strict Focus", "Keeps core utilities only"),
    ALLOW_ALL("Allow All", "Unblocks every app")
}

enum class HyperFocusFilterTab(val label: String) {
    ALL("All"),
    BLOCKED("Blocked"),
    ALLOWED("Allowed")
}

/**
 * Unified binary Allow vs. Block policy for HyperFocus.
 *
 * Replaces the ambiguous "Essential" vs. "Allowed" UI split with a single mental model:
 * every user app is either Allowed (stays reachable during HyperFocus) or Blocked (gated).
 * Under the hood, all Allowed apps are stored in `essentialPackages` with `allowedPackages = emptySet()`,
 * keeping `FocusSurfaceModel.resolvedAllowlist`, Accessibility blocking, and Device Owner suspension
 * 100% consistent while remaining backward-compatible with legacy preferences.
 */
object HyperFocusBlockPolicy {

    private val DISTRACTION_PACKAGE_KEYWORDS = listOf(
        "instagram", "tiktok", "musically", "snapchat", "facebook", "fb.katana", "fb.orca",
        "twitter", "x.android", "reddit", "threads", "barcelona", "pinterest", "tumblr",
        "discord", "telegram", "whatsapp", "viber", "wechat", "line.android", "kik",
        "youtube", "netflix", "twitch", "hulu", "disney", "avod", "primevideo", "hbomax",
        "crunchyroll", "vimeo", "dailymotion", "hotstar", "jiocinema", "peacock",
        "amazon.mShop", "ebay", "shein", "temu", "aliexpress", "flipkart", "myntra", "etsy",
        "supercell", "roblox", "minecraft", "mojang", "riotgames", "activision", "pubg",
        "garena", "mihoyo", "niantic", "zynga", "gameloft", "epicgames", "king.candy",
        "chess", "ea.gp", "ea.game", "ubisoft", "nintendo", "playrix", "miniclip",
        "chrome", "firefox", "opera", "brave", "duckduckgo", "ucbrowser", "sbrowser",
        "news", "buzzfeed", "9gag", "imgur", "quora", "medium"
    )

    private val DISTRACTION_LABEL_REGEX = Regex(
        """(?i)\b(instagram|tiktok|snapchat|facebook|messenger|twitter|reddit|threads|pinterest|discord|telegram|whatsapp|youtube|netflix|twitch|hulu|disney|prime video|games?|clash|roblox|minecraft|pubg|spotify|chrome|browser|shopping|amazon|shein|temu|ebay|news|reels|shorts)\b"""
    )

    private val CORE_UTILITY_KEYWORDS = listOf(
        "dialer", "phone", "telecom", "contacts", "messaging", "mms", "sms",
        "deskclock", "clock", "alarm", "camera", "calculator", "calendar",
        "maps", "documentsui", "files", "myfiles", "keep", "notes", "recorder"
    )

    private val CORE_UTILITY_LABEL_REGEX = Regex(
        """(?i)\b(phone|dialer|contacts|messages?|clock|alarm|camera|calculator|calendar|maps|files?|notes?|settings?)\b"""
    )

    /**
     * Merges legacy `essentialPackages` and `allowedPackages` into a single Allowed set.
     */
    fun unifiedAllowedPackages(prefs: HyperFocusPreferences): Set<String> =
        prefs.essentialPackages + prefs.allowedPackages

    fun isLikelyDistraction(packageName: String, label: String): Boolean {
        val pkgLower = packageName.lowercase()
        if (DISTRACTION_PACKAGE_KEYWORDS.any { pkgLower.contains(it) }) return true
        return DISTRACTION_LABEL_REGEX.containsMatchIn(label)
    }

    fun isCoreUtility(packageName: String, label: String): Boolean {
        if (packageName in FocusSurfaceModel.DEFAULT_ESSENTIAL_SEED) return true
        val pkgLower = packageName.lowercase()
        if (CORE_UTILITY_KEYWORDS.any { pkgLower.contains(it) }) return true
        return CORE_UTILITY_LABEL_REGEX.containsMatchIn(label)
    }

    /**
     * Computes the new Allowed set for a 1-tap preset across `(packageName, label)` pairs.
     */
    fun applyPreset(
        preset: HyperFocusAppPreset,
        editableApps: List<Pair<String, String>>
    ): Set<String> {
        if (editableApps.isEmpty()) return emptySet()
        return when (preset) {
            HyperFocusAppPreset.ALLOW_ALL ->
                editableApps.map { it.first }.toSet()

            HyperFocusAppPreset.BLOCK_DISTRACTIONS -> {
                val allowed = editableApps
                    .filterNot { (pkg, label) -> isLikelyDistraction(pkg, label) }
                    .map { it.first }
                    .toSet()
                // If every installed app looked distracting, still keep core utilities or at least 1 utility if present
                if (allowed.isNotEmpty()) allowed
                else editableApps.filter { (pkg, label) -> isCoreUtility(pkg, label) }.map { it.first }.toSet()
            }

            HyperFocusAppPreset.STRICT_UTILITIES -> {
                editableApps
                    .filter { (pkg, label) -> isCoreUtility(pkg, label) && !isLikelyDistraction(pkg, label) }
                    .map { it.first }
                    .toSet()
            }
        }
    }

    fun toggleBlocked(
        currentAllowed: Set<String>,
        packageName: String,
        blocked: Boolean
    ): Set<String> = if (blocked) currentAllowed - packageName else currentAllowed + packageName

    fun countBlocked(editablePackages: Set<String>, allowedPackages: Set<String>): Int =
        (editablePackages - allowedPackages).size

    /**
     * Derives a safe timed HyperFocus shield duration (minutes) from the active focus timer state.
     */
    fun resolveFocusShieldMinutes(
        remainingSeconds: Long,
        fallbackMinutes: Int
    ): Int {
        val fromRemaining = if (remainingSeconds > 0L) {
            ((remainingSeconds + 59L) / 60L).toInt()
        } else {
            fallbackMinutes
        }
        return fromRemaining.coerceIn(5, 180)
    }
}
