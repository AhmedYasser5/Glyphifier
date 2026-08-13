package dev.glyphifier.app.rules

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

data class AppInfo(val packageName: String, val label: String)

/**
 * Lists launchable apps for the rule editor's app picker.
 *
 * Queries by MAIN/LAUNCHER intent rather than `getInstalledApplications`, so the manifest only
 * needs a `<queries>` declaration and not `QUERY_ALL_PACKAGES` — which Play restricts to a
 * narrow set of use cases this is not one of.
 */
object AppCatalog {

    fun launchableApps(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            pm.queryIntentActivities(intent, 0)
                .asSequence()
                .mapNotNull { it.activityInfo?.applicationInfo }
                .distinctBy { it.packageName }
                .map { AppInfo(it.packageName, pm.getApplicationLabel(it).toString()) }
                .sortedBy { it.label.lowercase() }
                .toList()
        } catch (e: Exception) {
            Log.e(TAG, "Could not list apps", e)
            emptyList()
        }
    }

    /** Human-readable name for a package, falling back to the id for uninstalled apps. */
    fun labelFor(context: Context, packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        packageName
    }

    private const val TAG = "Glyphifier"
}
