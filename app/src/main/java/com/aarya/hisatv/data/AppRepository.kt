package com.aarya.hisatv.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build

data class TvApp(val label: String, val component: ComponentName, val icon: Drawable)

object AppRepository {

    /** All launcher-visible apps (TV + regular), excluding Bruno TV itself. */
    fun loadTvApps(context: Context): List<TvApp> {
        val pm = context.packageManager
        val queries = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        )
        val seen = HashSet<String>()
        val apps = ArrayList<TvApp>()
        for (query in queries) {
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(query, 0)
            }
            for (info in resolved) {
                val activity = info.activityInfo ?: continue
                if (activity.packageName == context.packageName) continue
                val component = ComponentName(activity.packageName, activity.name)
                if (!seen.add(component.flattenToShortString())) continue
                val label = info.loadLabel(pm)?.toString()
                    ?.takeIf { it.isNotBlank() } ?: activity.packageName
                val icon = activity.loadBanner(pm) ?: info.loadIcon(pm)
                apps += TvApp(label, component, icon)
            }
        }
        return apps.sortedBy { it.label.lowercase() }
    }

    fun launch(context: Context, app: TvApp) {
        val intent = Intent(Intent.ACTION_MAIN)
            .setComponent(app.component)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.packageManager.getLaunchIntentForPackage(app.component.packageName)
                    ?.let(context::startActivity)
            }
        }
    }
}
