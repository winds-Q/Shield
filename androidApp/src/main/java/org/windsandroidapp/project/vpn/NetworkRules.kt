package org.windsandroidapp.project.vpn

/** Built-in list of well-known advertising / analytics / attribution / crash-reporting domains. */
object TrackerList {

    private val DOMAINS: Map<String, String> = buildMap {
        fun add(category: String, vararg domains: String) = domains.forEach { put(it, category) }

        add("广告",
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
            "admob.com", "adcolony.com", "applovin.com", "ironsrc.com", "mopub.com",
            "pangolin-sdk-toutiao.com", "pglstatp-toutiao.com", "mobads.baidu.com", "gdt.qq.com",
            "api.ad.xiaomi.com", "ad.xiaomi.com", "sdkconfig.ad.xiaomi.com", "adsfs.oppomobile.com",
            "ads.heytapmobi.com", "adsmogo.com", "inmobi.com", "vungle.com", "chartboost.com")
        add("统计分析",
            "google-analytics.com", "googletagmanager.com", "googletagservices.com", "app-measurement.com",
            "umeng.com", "umengcloud.com", "cnzz.com", "talkingdata.com", "hm.baidu.com", "mixpanel.com",
            "amplitude.com", "segment.io", "flurry.com", "data.mistat.xiaomi.com", "tracking.miui.com",
            "sensorsdata.cn", "growingio.com")
        add("归因追踪", "adjust.com", "appsflyer.com", "branch.io", "kochava.com", "singular.net")
        add("崩溃上报", "crashlytics.com", "firebaselogging.googleapis.com", "bugly.qq.com", "sentry.io",
            "bugsnag.com")
    }

    val size: Int get() = DOMAINS.size

    /** Returns the category (e.g. "广告") when [domain] or one of its parent domains is listed. */
    fun categoryOf(domain: String?): String? {
        val d = normalize(domain) ?: return null
        var candidate = d
        while (true) {
            DOMAINS[candidate]?.let { return it }
            val dot = candidate.indexOf('.')
            if (dot < 0) return null
            candidate = candidate.substring(dot + 1)
            if (!candidate.contains('.')) return DOMAINS[candidate]
        }
    }

    internal fun normalize(domain: String?): String? =
        domain?.trim()?.trimEnd('.')?.lowercase()?.takeIf { it.isNotEmpty() }
}

enum class BlockReason(val code: String, val label: String) {
    APP("APP", "该应用已被禁止联网"),
    DOMAIN("DOMAIN", "命中自定义域名黑名单"),
    TRACKER("TRACKER", "命中内置广告/追踪域名库");

    companion object {
        fun fromCode(code: String): BlockReason? = entries.firstOrNull { it.code == code }
    }
}

/** Runtime firewall rules shared between the UI (which edits them) and the VPN service (which enforces them). */
object NetworkRules {
    @Volatile var blockedPackages: Set<String> = emptySet()
    @Volatile var blockedDomains: Set<String> = emptySet()
    @Volatile var blockTrackers: Boolean = false

    fun isPackageBlocked(packageName: String): Boolean = packageName in blockedPackages

    /** Returns why [domain] must be blocked, or null if it is allowed. */
    fun domainBlockReason(domain: String?): BlockReason? {
        val d = TrackerList.normalize(domain) ?: return null
        if (blockedDomains.any { matches(d, it) }) return BlockReason.DOMAIN
        if (blockTrackers && TrackerList.categoryOf(d) != null) return BlockReason.TRACKER
        return null
    }

    fun blockReason(packageName: String, domain: String?): BlockReason? =
        if (isPackageBlocked(packageName)) BlockReason.APP else domainBlockReason(domain)

    internal fun matches(domain: String, rule: String): Boolean {
        val r = TrackerList.normalize(rule) ?: return false
        return domain == r || domain.endsWith(".$r")
    }
}
