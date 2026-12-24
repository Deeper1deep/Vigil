package com.deeper.vigil.security

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.notify.EntryNotification

/**
 * The launcher icon is a runtime choice, not a build default.
 *
 * A fresh install always shows the icon. Hiding it is only ever done because the owner asked for
 * it, and only when there is a lock code, so the phone cannot end up with no icon and no way in.
 * The dial code stays as the documented way back and does not depend on the alias at all.
 */
object LauncherControl {

    private const val ALIAS = "com.deeper.vigil.DevLauncher"

    fun apply(context: Context) {
        val settings = VigilSettings(context)
        val shouldHide = settings.hideLauncher && settings.hasLockCode
        setEnabled(context, !shouldHide)
        if (shouldHide) EntryNotification.show(context) else EntryNotification.hide(context)
    }

    /** Returns false when hiding was refused, so the caller can tell the owner why. */
    fun setHidden(context: Context, hidden: Boolean): Boolean {
        val settings = VigilSettings(context)
        if (hidden && !settings.hasLockCode) return false
        settings.hideLauncher = hidden
        setEnabled(context, !hidden)
        if (hidden) EntryNotification.show(context) else EntryNotification.hide(context)
        return true
    }

    fun isHidden(context: Context): Boolean {
        val manager = context.packageManager
        val component = ComponentName(context.packageName, ALIAS)
        return runCatching {
            manager.getComponentEnabledSetting(component) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }.getOrDefault(false)
    }

    private fun setEnabled(context: Context, enabled: Boolean) {
        val component = ComponentName(context.packageName, ALIAS)
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                component,
                state,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
}
