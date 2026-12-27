package app.junivpn

import android.content.SharedPreferences

/**
 * Built-in routing defaults and independent per-mode user snapshots.
 * User lists are full snapshots; an empty saved set is an intentional empty selection.
 */
internal object SplitTunnelApps {
    private const val MODE_BYPASS = "bypass_selected"
    private const val MODE_VPN = "vpn_selected"
    private const val KEY_LEGACY_PACKAGES = "split_tunnel_packages"
    private const val KEY_MIGRATION_DONE = "split_tunnel_packages_migrated_v1"
    private const val KEY_USER_BYPASS = "user_bypass_apps"
    private const val KEY_USER_VPN = "user_vpn_apps"
    private const val KEY_REVIEWED_BYPASS_REVISION = "reviewed_default_bypass_revision"
    private const val KEY_REVIEWED_VPN_REVISION = "reviewed_default_vpn_revision"

    const val DEFAULT_BYPASS_REVISION = 2
    const val DEFAULT_VPN_REVISION = 1

    // Russian services: defaults are applied only when the corresponding app is installed.
    val DEFAULT_BYPASS_APPS: Set<String> = setOf(
        // Yandex ecosystem
        "ru.yandex.searchplugin", "ru.yandex.yandexmaps", "ru.yandex.mail", "com.yandex.browser",
        "ru.yandex.disk", "ru.yandex.music", "ru.yandex.translate",
        "ru.yandex.weatherplugin", "ru.yandex.taxi", "ru.yandex.market",
        "ru.yandex.metro", "ru.yandex.traffic", "ru.yandex.zen",
        // Banks
        "ru.sberbankmobile", "ru.alfabank.mobile.android", "com.bank.domrf.v2",
        "com.idamob.tinkoff.android", "ru.vtb24.mobilebanking.android",
        "ru.rshb.dbo", "ru.gazprombank.android.mobilebank.app", "ru.sovcombank.app",
        "ru.sovcomcard.halva.v2", "ru.sovcomcard.halva.v1",
        // Russian services and platforms
        "com.logistic.sdek", "ru.auto.ara", "ru.hh.android", "ru.dns.shop.android",
        "ru.mail.mailapp", "com.vkontakte.android", "com.vk.im", "com.uma.musicvk",
        "com.vk.clips", "com.vk.vkvideo", "ru.ok.android", "ru.vk.store", "ru.rutube.app",
        // Russian banking, insurance and investment services
        "ru.raiffeisennews", "ru.alfadirect.app", "ru.alfastrah.app", "alfa.life.mapp",
        // Corporate workspace
        "com.mobilitylab.workspadx", "com.mobilitylab.workspadx.editor",
        // Retail, delivery and restaurants
        "ru.kfc.kfc_delivery", "com.avito.android", "ru.beru.android",
        "ru.megamarket.marketplace", "com.yandex.lavka", "ru.foodfox.client",
        "ru.smmd.superdelivery",
        "ru.instamart",
        "com.coolclever.app",
        "com.icemobile.lenta.prod",
        "ru.domopult.mosobleirc.android",
        "ru.fns.lkfl",
        "ru.mosparking.appnew",
        "ru.pikabu.android",
        "ru.rgs.lk",
        "com.octopod.russianpost.client.android",
        "ru.sbcs.store",
        "ru.winelab",
        "ru.myspar",
        "ru.myauchan.droid",
        "uk.com.yumapos.myasoibulki.customer",
        "ru.perekrestok.app",
        "com.teremok.keys",
        "ru.mobile.paprika",
        "ru.leroymerlin.mobile",
        "com.johnjolie",
        // Public services and government apps
        "ru.rostel", "ru.sigma.gisgkh", "ru.gosuslugi.auto", "ru.gosuslugi.goskey",
        "ru.gosuslugi.culture", "ru.gosuslugi.pos", "ru.gosuslugi.pos.executor",
        "ru.gosuslugi.migrant", "ru.gosuslugi.volunteer", "ru.gosuslugi.school",
        // Roads and fuel stations
        "ru.russianhighways.mobile", "ru.pichesky.rosneft",
        "ru.serebryakovas.lukoilmobileapp",
        // Sber ecosystem and mobile operators
        "pro.sber_zvuk", "com.zvooq.openplay", "ru.megafon.mlk",
        "ru.beeline.services", "ru.mts.mymts",
        // Yandex navigation, marketplace, food and grocery delivery
        "ru.yandex.yandexnavi", "com.yandex.searchapp", "ru.yandex.market.partner"
    )

    val DEFAULT_VPN_APPS: Set<String> = setOf(
        "ai.suno.android",                 // Suno legacy package
        "com.suno.android",                // Suno
        "com.openai.chatgpt",              // ChatGPT
        "com.google.android.apps.bard",    // Gemini
        "com.lovense.wear",                // Lovense Remote
        "com.google.android.youtube",      // YouTube
        "org.telegram.messenger",          // Telegram
        "com.instagram.android",
        "com.snapchat.android",
        "com.whatsapp",           // Instagram
        "com.oculus.twilight",             // Meta Horizon
        "com.bshg.homeconnect.android.release"     // Bosch Home Connect
    )

    fun userKeyFor(mode: String): String = when (mode) {
        MODE_BYPASS -> KEY_USER_BYPASS
        MODE_VPN -> KEY_USER_VPN
        else -> error("Unsupported split-tunneling mode: $mode")
    }

    private fun defaultAppsFor(mode: String): Set<String> = when (mode) {
        MODE_BYPASS -> DEFAULT_BYPASS_APPS
        MODE_VPN -> DEFAULT_VPN_APPS
        else -> emptySet()
    }

    @Synchronized
    fun getSelection(preferences: SharedPreferences, mode: String): Set<String> {
        val userKey = userKeyFor(mode)
        if (preferences.contains(userKey)) {
            return preferences.getStringSet(userKey, emptySet())?.toSet() ?: emptySet()
        }

        // The legacy shared list represented the last active mode. Migrate it once,
        // only into the mode first opened after upgrade; keep the old key for rollback.
        if (!preferences.getBoolean(KEY_MIGRATION_DONE, false)) {
            val legacy = preferences.getStringSet(KEY_LEGACY_PACKAGES, null)
            if (legacy != null) {
                preferences.edit()
                    .putStringSet(userKey, legacy.toSet())
                    .putBoolean(KEY_MIGRATION_DONE, true)
                    .apply()
                return legacy.toSet()
            }
            preferences.edit().putBoolean(KEY_MIGRATION_DONE, true).apply()
        }
        return defaultAppsFor(mode)
    }

    fun saveSelection(preferences: SharedPreferences, mode: String, selected: Set<String>) {
        val userKey = userKeyFor(mode)
        val isFirstUserSnapshot = !preferences.contains(userKey)
        val editor = preferences.edit().putStringSet(userKey, selected.toSet())
        // The initial defaults were already visible in the picker; don't prompt the user
        // to re-add apps they deliberately unchecked during their first customization.
        if (isFirstUserSnapshot) {
            editor.putInt(reviewedRevisionKeyFor(mode), revisionFor(mode))
        }
        editor.apply()
    }

    fun pendingDefaultAdditions(preferences: SharedPreferences, mode: String): Set<String> {
        val userKey = userKeyFor(mode)
        if (!preferences.contains(userKey)) return emptySet()
        val revision = revisionFor(mode)
        val reviewedKey = reviewedRevisionKeyFor(mode)
        if (preferences.getInt(reviewedKey, 0) >= revision) return emptySet()
        val userApps = preferences.getStringSet(userKey, emptySet())?.toSet() ?: emptySet()
        val additions = defaultAppsFor(mode) - userApps
        if (additions.isEmpty()) {
            preferences.edit().putInt(reviewedKey, revision).apply()
        }
        return additions
    }

    fun reviewDefaultAdditions(preferences: SharedPreferences, mode: String, accept: Boolean) {
        val userKey = userKeyFor(mode)
        val userApps = preferences.getStringSet(userKey, emptySet())?.toSet() ?: emptySet()
        val updated = if (accept) userApps + defaultAppsFor(mode) else userApps
        preferences.edit()
            .putStringSet(userKey, updated)
            .putInt(reviewedRevisionKeyFor(mode), revisionFor(mode))
            .apply()
    }

    private fun reviewedRevisionKeyFor(mode: String): String = when (mode) {
        MODE_BYPASS -> KEY_REVIEWED_BYPASS_REVISION
        MODE_VPN -> KEY_REVIEWED_VPN_REVISION
        else -> error("Unsupported split-tunneling mode: $mode")
    }

    private fun revisionFor(mode: String): Int = when (mode) {
        MODE_BYPASS -> DEFAULT_BYPASS_REVISION
        MODE_VPN -> DEFAULT_VPN_REVISION
        else -> 0
    }
}
