package com.freaky.assistant

import android.content.Context
import android.content.Intent

/**
 * Payment and bank apps refuse to run while an app like Freaky has Accessibility access. So when
 * one of them comes to the front, Freaky really switches Device control off. Only the user can
 * switch it on again; Freaky shows a card for that when it is opened next.
 */
object FreakyPayments {
    private val known = setOf(
        "com.google.android.apps.nbu.paisa.user", "com.google.android.apps.walletnfcrel", "com.phonepe.app", "net.one97.paytm",
        "in.org.npci.upiapp", "com.naviapp", "com.dreamplug.androidapp", "com.fampay.in", "com.mobikwik_new", "com.freecharge.android",
        "money.super.payments", "com.epifi.paisa", "com.paypal.android.p2pmobile", "com.sbi.lotusintouch", "com.sbi.upi",
        "com.csam.icici.bank.imobile", "com.snapwork.hdfc", "com.axis.mobile", "com.msf.kbank.mobile"
    )
    private val bankName = Regex("""\b(?:bank|banking|netbanking|upi|bhim)\b""", RegexOption.IGNORE_CASE)
    private val notABank = Regex("""\b(?:power|blood|food|word|question|memory)\s*bank\b""", RegexOption.IGNORE_CASE)

    @Volatile private var apps: Set<String> = known

    private fun prefs(c: Context) = c.getSharedPreferences("freaky_payments", Context.MODE_PRIVATE)
    fun isAutomatic(c: Context) = prefs(c).getBoolean("auto", true)
    fun setAutomatic(c: Context, on: Boolean) = prefs(c).edit().putBoolean("auto", on).apply()

    internal fun looksLikePayment(packageName: String, label: String) =
        packageName in known || bankName.containsMatchIn(label) && !notABank.containsMatchIn(label)

    /** Reads which installed apps count. Not for the main thread. */
    fun refresh(c: Context, installed: List<FreakyApp> = FreakyAppManager(c).getInstalledApps()): Set<String> {
        val p = prefs(c)
        val found = installed.filter { looksLikePayment(it.packageName, it.name) }.map { it.packageName }.toSet()
        val mine = p.getStringSet("added", emptySet()).orEmpty()
        apps = known + found + mine - p.getStringSet("removed", emptySet()).orEmpty()
        return apps
    }

    fun setPayment(c: Context, packageName: String, on: Boolean) {
        val p = prefs(c)
        fun change(key: String, add: Boolean) {
            val old = p.getStringSet(key, emptySet()).orEmpty()
            p.edit().putStringSet(key, if (add) old + packageName else old - packageName).apply()
        }
        change("added", on)
        change("removed", !on)
        apps = if (on) apps + packageName else apps - packageName
    }

    fun isPayment(packageName: String?) = packageName != null && packageName in apps

    /** Switches Device control off for [packageName]. Returns true when it did. */
    fun stepAside(c: Context, packageName: String?): Boolean {
        if (!isPayment(packageName) || !isAutomatic(c)) return false
        val service = FreakyAccessibilityService.instance ?: return false
        val name = runCatching { c.packageManager.getApplicationInfo(packageName!!, 0).loadLabel(c.packageManager).toString() }.getOrDefault("a payment app")
        prefs(c).edit().putString("off_for", name).putBoolean("off_by_user", false).apply()
        service.switchOffQuietly()
        return true
    }

    fun switchedOffByUser(c: Context) = prefs(c).edit().remove("off_for").putBoolean("off_by_user", true).apply()
    fun offFor(c: Context): String? = prefs(c).getString("off_for", null)
    fun isOffByUser(c: Context) = prefs(c).getBoolean("off_by_user", false)

    /** "Turn on" was tapped: once the user has done it, Freaky comes back to the front. */
    fun waitForReturn(c: Context) = prefs(c).edit().putLong("return_until", System.currentTimeMillis() + 180_000L).apply()

    fun controlIsOn(c: Context) {
        val back = prefs(c).getLong("return_until", 0L) > System.currentTimeMillis()
        prefs(c).edit().remove("off_for").remove("off_by_user").remove("return_until").apply()
        Thread { runCatching { refresh(c) } }.start()
        if (back) runCatching {
            c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    fun openedMessage(c: Context): String? = offFor(c)?.let {
        "$it is open. I switched Device control off so it works, and I don't act inside payment apps."
    }
}
