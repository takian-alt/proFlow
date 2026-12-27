package com.neuroflow.app.feature.hyperfocus.util

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * Which app the Home button opens. On Android 10-16+, `RoleManager.ROLE_HOME` is the authoritative
 * system source of truth; `resolveActivity` is used as a fallback on older APIs or when RoleManager
 * is unavailable.
 */
object HomeRoleUtil {

    /** Null when the query fails or nothing resolves — an unknown answer is never "we are the home". */
    fun defaultHomePackage(context: Context): String? = runCatching {
        context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
    }.getOrNull()

    fun holdsHomeRole(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleHeld = runCatching {
                val roleManager = context.getSystemService(RoleManager::class.java)
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    roleManager.isRoleHeld(RoleManager.ROLE_HOME)
                } else {
                    null
                }
            }.getOrNull()
            if (roleHeld != null) return roleHeld
        }
        return isHomeRoleHeld(defaultHomePackage(context), context.packageName)
    }

    /**
     * Builds the system Home role prompt intent on Android 10-16+ when available and not yet held,
     * falling back to `Settings.ACTION_HOME_SETTINGS` otherwise.
     */
    fun createHomeRoleIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleIntent = runCatching {
                val roleManager = context.getSystemService(RoleManager::class.java)
                if (roleManager != null &&
                    roleManager.isRoleAvailable(RoleManager.ROLE_HOME) &&
                    !roleManager.isRoleHeld(RoleManager.ROLE_HOME)
                ) {
                    roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME)
                } else {
                    null
                }
            }.getOrNull()
            if (roleIntent != null) return roleIntent
        }
        return Intent(Settings.ACTION_HOME_SETTINGS)
    }

    fun openHomeSettingsSafely(context: Context): Boolean {
        val candidates = listOf(
            Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        for (intent in candidates) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }
}

/** Kept apart from the PackageManager call so the decision is testable on the JVM. */
fun isHomeRoleHeld(defaultHomePackage: String?, selfPackage: String): Boolean =
    defaultHomePackage == selfPackage
