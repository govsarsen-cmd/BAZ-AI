package com.bazassistant.app.commands

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import org.json.JSONArray
import java.text.Normalizer
import java.util.Locale
import kotlin.math.max

data class ResolvedApp(val label: String, val packageName: String)

sealed interface AppResolution {
    data class Found(val app: ResolvedApp) : AppResolution
    data class Ambiguous(val apps: List<ResolvedApp>) : AppResolution
    data object Unknown : AppResolution
}

/** Dynamic launcher-app index with spoken aliases and typo-tolerant matching. */
class AppResolver(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    private val prefs = appContext.getSharedPreferences("baz_app_resolver", Context.MODE_PRIVATE)
    @Volatile private var cachedApps: List<ResolvedApp>? = null
    @Volatile private var receiverRegistered = false

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = invalidateCache()
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        receiverRegistered = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                appContext.registerReceiver(packageReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appContext.registerReceiver(packageReceiver, filter)
            }
            true
        }.getOrDefault(false)
    }

    fun invalidateCache() { cachedApps = null }

    @Synchronized
    fun close() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { appContext.unregisterReceiver(packageReceiver) }
        cachedApps = null
    }

    fun installedLaunchableApps(): List<ResolvedApp> {
        cachedApps?.let { return it }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .mapNotNull { info -> toResolvedApp(info) }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
        cachedApps = apps
        return apps
    }

    fun resolve(query: String): ResolvedApp? =
        (resolveDetailed(query) as? AppResolution.Found)?.app

    fun resolveDetailed(query: String): AppResolution {
        if (query.length > MAX_QUERY_LENGTH) return AppResolution.Unknown
        val wanted = normalize(query)
        if (wanted.length > MAX_QUERY_LENGTH) return AppResolution.Unknown
        if (wanted.isBlank()) return AppResolution.Unknown
        val apps = installedLaunchableApps()
        val savedPackage = prefs.getString("alias:$wanted", null)
        if (savedPackage != null) {
            apps.firstOrNull { it.packageName == savedPackage }?.let { return AppResolution.Found(it) }
        }

        val common = commonAliases[wanted]
        val candidates = apps.map { app ->
            val names = listOf(app.label, app.packageName.substringAfterLast('.'))
                .flatMap { listOf(normalize(it), normalize(transliterate(it))) }
            val exact = wanted in names || (common != null && common in names)
            val score = if (exact) 1.0 else names.maxOfOrNull { max(similarity(wanted, it), similarity(transliterate(wanted), it)) } ?: 0.0
            app to score
        }.sortedByDescending { it.second }

        val top = candidates.firstOrNull() ?: return AppResolution.Unknown
        val threshold = if (wanted.length <= 4) 0.86 else 0.70
        if (top.second < threshold) return AppResolution.Unknown
        val close = candidates.filter { it.second >= threshold && top.second - it.second <= 0.075 }
            .map { it.first }.distinctBy { it.packageName }.take(3)
        return if (close.size > 1) AppResolution.Ambiguous(close) else AppResolution.Found(top.first)
    }

    fun resolveFromCommand(text: String): ResolvedApp? {
        if (text.length > MAX_QUERY_LENGTH) return null
        val normalized = normalize(text)
        val verbs = listOf("открой ", "запусти ", "покажи ", "открыть ", "зайди в ")
        val prefix = verbs.firstOrNull { normalized.startsWith(it) } ?: return null
        val query = normalized.removePrefix(prefix).removePrefix("приложение ").trim()
        return resolve(query)
    }

    fun rememberAlias(alias: String, app: ResolvedApp) {
        if (alias.length > MAX_QUERY_LENGTH) return
        val key = normalize(alias)
        if (key.isNotBlank()) prefs.edit().putString("alias:$key", app.packageName).apply()
    }

    fun rememberPendingAliasFor(app: ResolvedApp) {
        val pending = prefs.getString("pending_alias", null) ?: return
        rememberAlias(pending, app)
        prefs.edit().remove("pending_alias").remove("pending_candidates").apply()
    }

    fun setPendingAlias(alias: String, candidates: List<ResolvedApp> = emptyList()) {
        if (alias.length > MAX_QUERY_LENGTH) return
        val json = JSONArray().apply { candidates.take(3).forEach { put(it.packageName) } }
        prefs.edit().putString("pending_alias", normalize(alias))
            .putString("pending_candidates", json.toString()).apply()
    }

    /** Returns a response only when the user's reply resolves the pending app question. */
    fun consumePendingAnswer(raw: String): String? {
        if (raw.length > MAX_QUERY_LENGTH) return null
        val alias = prefs.getString("pending_alias", null) ?: return null
        val answer = normalize(raw)
        val candidatePackages = runCatching {
            val array = JSONArray(prefs.getString("pending_candidates", "[]"))
            (0 until array.length()).map { array.optString(it) }.toSet()
        }.getOrDefault(emptySet())

        val apps = installedLaunchableApps()
        val selected = if (candidatePackages.isNotEmpty()) {
            val candidates = apps.filter { it.packageName in candidatePackages }
            val ordinal = when (answer) {
                "первое", "первый", "первую" -> 0
                "второе", "второй", "вторую" -> 1
                "третье", "третий", "третью" -> 2
                else -> -1
            }
            if (ordinal >= 0) candidates.getOrNull(ordinal) else candidates.firstOrNull { (
                normalize(it.label) == answer ||
                normalize(transliterate(it.label)) == answer ||
                answer.contains(normalize(it.label))
            ) }
        } else {
            val cleaned = answer.removePrefix("это ").removePrefix("я имел в виду ").removePrefix("имел в виду ")
            (resolveDetailed(cleaned) as? AppResolution.Found)?.app
        } ?: return null

        rememberAlias(alias, selected)
        prefs.edit().remove("pending_alias").remove("pending_candidates").apply()
        return "Запомнил: «$alias» — это ${selected.label}. В следующий раз открою его по этому названию."
    }

    fun launch(app: ResolvedApp): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(app.packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { appContext.startActivity(intent); true }.getOrDefault(false)
    }

    private fun toResolvedApp(info: ResolveInfo): ResolvedApp? {
        val activity = info.activityInfo ?: return null
        val label = info.loadLabel(packageManager)?.toString()?.trim().orEmpty()
        if (label.isBlank()) return null
        return ResolvedApp(label, activity.packageName)
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N}]"), "")

    private fun transliterate(value: String): String {
        val map = linkedMapOf(
            "shch" to "щ", "sch" to "щ", "yo" to "ё", "zh" to "ж", "kh" to "х",
            "ts" to "ц", "ch" to "ч", "sh" to "ш", "yu" to "ю", "ya" to "я",
            "a" to "а", "b" to "б", "c" to "к", "d" to "д", "e" to "е", "f" to "ф",
            "g" to "г", "h" to "х", "i" to "и", "j" to "дж", "k" to "к", "l" to "л",
            "m" to "м", "n" to "н", "o" to "о", "p" to "п", "q" to "к", "r" to "р",
            "s" to "с", "t" to "т", "u" to "у", "v" to "в", "w" to "в", "x" to "кс",
            "y" to "й", "z" to "з"
        )
        var text = value.lowercase(Locale.ROOT)
        map.forEach { (latin, cyrillic) -> text = text.replace(latin, cyrillic) }
        return text
    }

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in a.indices) {
            current[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + cost)
            }
            for (j in previous.indices) previous[j] = current[j]
        }
        return 1.0 - previous[b.length].toDouble() / max(a.length, b.length)
    }

    companion object {
        private const val MAX_QUERY_LENGTH = 120

        private val commonAliases = mapOf(
            "телега" to "telegram", "телеграм" to "telegram", "телеграмм" to "telegram",
            "ютуб" to "youtube", "ютюб" to "youtube", "хром" to "chrome",
            "спотифай" to "spotify", "саундклауд" to "soundcloud"
        )
    }
}
