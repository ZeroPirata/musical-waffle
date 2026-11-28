package com.limpa.a54

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process

class AppInfo(
    val pkg: String,
    val label: String,
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val system: Boolean,
    val lastUsed: Long,
) {
    /** dataBytes já inclui o cache */
    val total: Long get() = appBytes + dataBytes
}

object AppScanner {
    fun hasUsageAccess(ctx: Context): Boolean {
        val aom = ctx.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = aom.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED ||
            (mode == AppOpsManager.MODE_DEFAULT &&
                ctx.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED)
    }

    @Suppress("DEPRECATION")
    fun load(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val ssm = ctx.getSystemService(StorageStatsManager::class.java)
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val usage = try {
            usm.queryAndAggregateUsageStats(now - 730L * 24 * 3600 * 1000, now)
        } catch (e: Exception) { emptyMap() }
        val user = Process.myUserHandle()
        val out = ArrayList<AppInfo>()
        for (ai in pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)) {
            try {
                val st = ssm.queryStatsForPackage(ai.storageUuid, ai.packageName, user)
                out.add(
                    AppInfo(
                        ai.packageName,
                        pm.getApplicationLabel(ai).toString(),
                        st.appBytes, st.dataBytes, st.cacheBytes,
                        (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                        usage[ai.packageName]?.lastTimeUsed ?: 0L,
                    )
                )
            } catch (_: Exception) {
            }
        }
        return out.sortedByDescending { it.total }
    }
}
