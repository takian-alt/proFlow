package com.neuroflow.app.feature.hyperfocus.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Enumerates the HOME candidates and picks this app out of them. `queryIntentActivities` is not
 * filtered by the current default, which is what makes the real launcher findable even while a
 * persistent-preferred rule (or the user's own default choice) points HOME at us.
 */
@Singleton
class RealHomeResolver @Inject constructor(
    @ApplicationContext private val context: Context
) {
    @Volatile
    private var cachedCandidates: List<ComponentName> = emptyList()

    @Volatile
    private var cachedAtElapsedMs: Long = 0L

    fun candidates(): List<ComponentName> {
        val now = SystemClock.elapsedRealtime()
        val warm = cachedCandidates
        if (warm.isNotEmpty() && (now - cachedAtElapsedMs) < CANDIDATE_CACHE_TTL_MS) {
            return warm
        }
        return queryFreshCandidates()
    }

    fun queryFreshCandidates(): List<ComponentName> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val flags = PackageManager.MATCH_ALL
        val queried = context.packageManager.queryIntentActivities(home, flags)
            .ifEmpty { context.packageManager.queryIntentActivities(home, 0) }
        val resolved = queried
            .mapNotNull { info ->
                val activityInfo = info.activityInfo ?: return@mapNotNull null
                if (!activityInfo.exported || !activityInfo.enabled) return@mapNotNull null
                val component = ComponentName(activityInfo.packageName, activityInfo.name)
                if (isSystemFallbackHomeKey(componentKey(component))) return@mapNotNull null
                component
            }
            .distinctBy { it.packageName }
        cachedCandidates = resolved
        cachedAtElapsedMs = SystemClock.elapsedRealtime()
        return resolved
    }

    fun handoff(storedKey: String?, forceRefresh: Boolean = false): ComponentName? {
        val list = if (forceRefresh) queryFreshCandidates() else candidates()
        return pickHandoff(list, storedKey, context.packageName)
    }

    fun invalidateCache() {
        cachedAtElapsedMs = 0L
    }

    companion object {
        private const val CANDIDATE_CACHE_TTL_MS = 30_000L
    }
}
