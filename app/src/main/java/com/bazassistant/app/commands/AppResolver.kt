package com.bazassistant.app.commands

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import java.text.Normalizer
import java.util.Locale

data class ResolvedApp(val label: String, val packageName: String)

/**
 * Finds launchable apps through Android's launcher intent query.
 * Results are discovered dynamically; no hard-coded package allowlist is needed.
 */
class AppResolver(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    @Volatile private var cachedApps: List<ResolvedApp>? = null

    fun invalidateCache() {
        cachedApps = null
    }

    fun installedLaunchableApps(): List<ResolvedApp> {
        cachedApps?.let { return it }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val flags = PackageManager.MATCH_ALL
        val apps = packageManager.queryIntentActivities(intent, flags)
            .mapNotNull { info -> toResolvedApp(info) }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
        cachedApps = apps
        return apps
    }

    fun resolve(query: String): ResolvedApp? {
        val wanted = normalize(query)
        if (wanted.isBlank()) return null
        val apps = installedLaunchableApps()
        val aliases = aliases(wanted)
        apps.firstOrNull { normalize(it.label) in aliases || normalize(it.packageName) in aliases }?.let { return it }
        apps.firstOrNull {
            val label = normalize(it.label)
            label == wanted || normalize(it.packageName).substringAfterLast('.') == wanted
        }?.let { return it }

        val ranked = apps.map { app ->
            val label = normalize(app.label)
            val packageTail = normalize(app.packageName.substringAfterLast('.'))
            val score = maxOf(similarity(wanted, label), similarity(wanted, packageTail))
            app to score
        }.sortedByDescending { it.second }
        return ranked.firstOrNull()?.takeIf { it.second >= threshold(wanted) }?.first
    }

    fun resolveFromCommand(text: String): ResolvedApp? {
        val normalized = normalize(text)
        val verbs = listOf("открой ", "запусти ", "покажи ", "открыть ")
        val prefix = verbs.firstOrNull { normalized.startsWith(it) } ?: return null
        val query = normalized.removePrefix(prefix).removePrefix("приложение ").trim()
        return resolve(query)
    }

    fun launch(app: ResolvedApp): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(app.packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun toResolvedApp(info: ResolveInfo): ResolvedApp? {
        val activity = info.activityInfo ?: return null
        val label = info.loadLabel(packageManager)?.toString()?.trim().orEmpty()
        if (label.isBlank()) return null
        return ResolvedApp(label, activity.packageName)
    }

    private fun aliases(value: String): Set<String> {
        val common = mapOf(
            "телега" to "telegram", "телеграм" to "telegram", "телеграмм" to "telegram",
            "ютуб" to "youtube", "ютюб" to "youtube", "хром" to "chrome",
            "спотифай" to "spotify", "саундклауд" to "soundcloud"
        )
        return setOf(value, common[value] ?: value)
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}]"), "")

    private fun threshold(value: String): Double = if (value.length <= 4) 0.88 else 0.72

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a in b || b in a) {
            val shorter = minOf(a.length, b.length)
            val longer = maxOf(a.length, b.length)
            return if (shorter >= 4) 0.90 else shorter.toDouble() / longer
        }
        val previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in a.indices) {
            current[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + cost)
            }
            val swap = previous
            for (k in current.indices) swap[k] = current[k]
            current = IntArray(b.length + 1)
            // previous now contains this row
            if (i == a.lastIndex) return 1.0 - previous[b.length].toDouble() / maxOf(a.length, b.length)
        }
        return 0.0
    }
}
