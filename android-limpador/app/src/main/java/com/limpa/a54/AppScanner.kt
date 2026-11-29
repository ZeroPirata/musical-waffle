package com.limpa.a54

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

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

    /** Guarda a última lista de apps para o gráfico aparecer completo assim que o app abre. */
    fun saveCache(f: File, apps: List<AppInfo>) {
        try {
            DataOutputStream(f.outputStream().buffered()).use { o ->
                o.writeInt(1); o.writeInt(apps.size)
                for (a in apps) {
                    o.writeUTF(a.pkg); o.writeUTF(a.label); o.writeLong(a.appBytes); o.writeLong(a.dataBytes)
                    o.writeLong(a.cacheBytes); o.writeBoolean(a.system); o.writeLong(a.lastUsed)
                }
            }
        } catch (_: Exception) {}
    }

    fun loadCache(f: File): List<AppInfo>? = try {
        if (!f.exists()) null else DataInputStream(f.inputStream().buffered()).use { i ->
            if (i.readInt() != 1) return null
            List(i.readInt()) { AppInfo(i.readUTF(), i.readUTF(), i.readLong(), i.readLong(), i.readLong(), i.readBoolean(), i.readLong()) }
        }
    } catch (_: Exception) { null }
}
