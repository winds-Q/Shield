package org.windsandroidapp.project.vpn

import android.content.Context
import android.content.pm.PackageManager
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe UID -> (packageName, appName) resolver with well-known Android system UID mapping
 * and in-memory caching.
 */
class AppResolver(context: Context) {

    private val packageManager = context.applicationContext.packageManager
    private val appCache = ConcurrentHashMap<Int, Pair<String, String>>()

    fun resolve(uid: Int): Pair<String, String> {
        if (uid < 0) return Pair("unknown", "未知应用")
        appCache[uid]?.let { return it }

        val resolved = when (uid) {
            0 -> Pair("root", "系统核心 (root)")
            1000 -> Pair("android", "Android 系统")
            1001 -> Pair("com.android.phone", "电话与移动网络")
            1010 -> Pair("wifi", "Wi-Fi 系统服务")
            1013 -> Pair("media", "媒体服务")
            1051 -> Pair("dns", "Android DNS 解析服务")
            1073 -> Pair("network_stack", "Android 网络堆栈")
            2000 -> Pair("shell", "ADB / Shell")
            else -> {
                val packages = packageManager.getPackagesForUid(uid)
                if (packages.isNullOrEmpty()) {
                    Pair("uid:$uid", "系统进程 ($uid)")
                } else {
                    val packageName = packages[0]
                    val appName = try {
                        val appInfo = packageManager.getApplicationInfo(packageName, 0)
                        packageManager.getApplicationLabel(appInfo).toString()
                    } catch (_: PackageManager.NameNotFoundException) {
                        packageName
                    }
                    Pair(packageName, appName)
                }
            }
        }
        appCache[uid] = resolved
        return resolved
    }

    fun clearCache() {
        appCache.clear()
    }
}
