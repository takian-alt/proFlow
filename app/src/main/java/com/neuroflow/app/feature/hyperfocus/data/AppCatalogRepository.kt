package com.neuroflow.app.feature.hyperfocus.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppCatalogRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val launcherApps: LauncherApps
) {
    data class AppEntry(
        val packageName: String,
        val label: String,
        val component: ComponentName,
        val user: UserHandle
    )

    @Volatile
    private var cachedEntries: List<AppEntry> = emptyList()

    @Volatile
    private var cachedAtElapsedMs: Long = 0L

    fun cachedLaunchableApps(): List<AppEntry> = cachedEntries

    suspend fun launchableApps(): List<AppEntry> = launchableApps(forceRefresh = false)

    suspend fun launchableApps(forceRefresh: Boolean): List<AppEntry> = withContext(Dispatchers.IO) {
        val now = SystemClock.elapsedRealtime()
        val existing = cachedEntries
        if (!forceRefresh && existing.isNotEmpty() && (now - cachedAtElapsedMs) < CATALOG_CACHE_TTL_MS) {
            return@withContext existing
        }
        val users = resolveUserProfiles()
        // One paused work profile must not empty the catalog: getActivityList throws there.
        val rows = users.flatMap { user ->
            runCatching { launcherApps.getActivityList(null, user) }.getOrDefault(emptyList())
                .map { info ->
                    val pkg = info.componentName.packageName
                    val label = info.label.toString()
                    InstalledApp(pkg, label, info.componentName.className) to
                        AppEntry(pkg, label, info.componentName, user)
                }
        }
        val firstByPackage = mutableMapOf<String, AppEntry>()
        rows.forEach { (_, entry) -> firstByPackage.putIfAbsent(entry.packageName, entry) }
        val filtered = AppCatalogFilter.keep(rows.map { it.first }).mapNotNull { firstByPackage[it.packageName] }
        cachedEntries = filtered
        cachedAtElapsedMs = SystemClock.elapsedRealtime()
        filtered
    }

    /**
     * Fast targeted label resolution for a small set of packages (e.g. home essentials),
     * avoiding a full-device enumeration so tiles render real names on the very first frame.
     */
    suspend fun labelsFor(packages: Collection<String>): Map<String, String> = withContext(Dispatchers.IO) {
        if (packages.isEmpty()) return@withContext emptyMap()
        val cachedMap = cachedEntries.associate { it.packageName to it.label }
        val result = LinkedHashMap<String, String>(packages.size)
        val missing = mutableListOf<String>()
        for (pkg in packages) {
            val hit = cachedMap[pkg]
            if (hit != null) {
                result[pkg] = hit
            } else {
                missing += pkg
            }
        }
        if (missing.isEmpty()) return@withContext result

        val users = resolveUserProfiles()
        for (pkg in missing) {
            var resolved: String? = null
            for (user in users) {
                val label = runCatching {
                    launcherApps.getActivityList(pkg, user).firstOrNull()?.label?.toString()
                }.getOrNull()?.takeIf { it.isNotBlank() }
                if (label != null) {
                    resolved = label
                    break
                }
            }
            if (resolved == null) {
                resolved = runCatching {
                    val info = context.packageManager.getApplicationInfo(pkg, 0)
                    context.packageManager.getApplicationLabel(info).toString()
                }.getOrNull()?.takeIf { it.isNotBlank() }
            }
            if (resolved != null) {
                result[pkg] = resolved
            }
        }
        result
    }

    /**
     * Queries only the requested package across user profiles (1-2ms instead of enumerating every
     * app on the device) and launches its fresh UserHandle + ComponentName.
     */
    suspend fun launch(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val users = resolveUserProfiles()
        for (user in users) {
            val activity = runCatching {
                launcherApps.getActivityList(packageName, user).firstOrNull()
            }.getOrNull()
            if (activity != null) {
                val launched = runCatching {
                    launcherApps.startMainActivity(activity.componentName, user, null, null)
                }.onFailure {
                    Log.w("AppCatalog", "startMainActivity failed for $packageName", it)
                }.isSuccess
                if (launched) return@withContext true
            }
        }
        // Fallback for system apps whose launcher activity isn't returned by LauncherApps
        runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
                ?: return@withContext false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            Log.w("AppCatalog", "fallback launch failed for $packageName", it)
        }.isSuccess
    }

    /** Personal profile only, so a work-profile package logs its package name in the audit row. */
    suspend fun labelFor(packageName: String): String = withContext(Dispatchers.IO) {
        runCatching {
            launcherApps.getActivityList(packageName, Process.myUserHandle())
                .firstOrNull()?.label?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageName
    }

    private fun resolveUserProfiles(): List<UserHandle> =
        runCatching {
            context.getSystemService(UserManager::class.java)?.userProfiles
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(Process.myUserHandle())

    companion object {
        private const val CATALOG_CACHE_TTL_MS = 15_000L
    }
}
