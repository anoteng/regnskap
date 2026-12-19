package eu.privatregnskap.app

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides whether to show "what's new" once after an update. A fresh install
 * shows nothing; the text is the Play text, bundled as the asset nb-NO.txt.
 */
@Singleton
class WhatsNewManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs = context.getSharedPreferences("whats_new_prefs", Context.MODE_PRIVATE)
    private val KEY = "last_seen_version_code"

    /** The text to show now, or null when there is nothing new for this user */
    fun pendingText(): String? {
        val current = BuildConfig.VERSION_CODE
        val seen = prefs.getInt(KEY, -1)
        if (seen >= current) return null
        if (seen == -1 && isFreshInstall()) {
            markSeen()
            return null
        }
        return runCatching {
            context.assets.open("nb-NO.txt").bufferedReader().use { it.readText() }.trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: run {
            markSeen()
            null
        }
    }

    fun markSeen() {
        prefs.edit().putInt(KEY, BuildConfig.VERSION_CODE).apply()
    }

    private fun isFreshInstall(): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.firstInstallTime == info.lastUpdateTime
    }.getOrDefault(false)
}
