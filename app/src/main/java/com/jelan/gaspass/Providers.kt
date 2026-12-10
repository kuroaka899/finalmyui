package com.jelan.gaspass

/** Daftar layanan skip link yang ditampilkan di layar utama. */
data class SupportedProvider(val name: String, val domains: List<String>)

object Providers {
    val all: List<SupportedProvider> = listOf(
        SupportedProvider("LootLabs", listOf("lootlabs.gg", "links.lootlabs.gg")),
        SupportedProvider("Lootlink", listOf("loot-link.com", "loot-links.com", "lootlink.*")),
        SupportedProvider("Lootdest", listOf("lootdest.org", "lootdest.*")),
        SupportedProvider("Work.ink", listOf("work.ink", "workink.net")),
        SupportedProvider("Lockr", listOf("lockr.so", "lockr.net")),
        SupportedProvider("AdMaven", listOf("free-content.pro", "free-content.net", "admaven.com", "admaven.co")),
        SupportedProvider("SFL", listOf("sfl.gl", "sfl.ink", "sfl.io", "sfl.xyz")),
        SupportedProvider("Movelink", listOf("movelink.id", "movelink.my.id", "movelink.site", "movelink.xyz", "movelink.co")),
        SupportedProvider("Safelink", listOf("safelink.id", "safelink.my.id", "safelinku.com", "safelinkblogger.com")),
        SupportedProvider("Ouo", listOf("ouo.io", "ouo.press")),
        SupportedProvider("ShrinkMe", listOf("shrinkme.io", "shrinkearn.com", "shrinke.me")),
        SupportedProvider("Linkvertise", listOf("linkvertise.com", "link-to.net", "link-hub.net", "link-target.net")),
        SupportedProvider("Shorte.st", listOf("sh.st", "gestyy.com", "corneey.com", "shorte.st")),
        SupportedProvider("Adf.ly", listOf("adf.ly", "j.gs", "q.gs", "u.bb")),
        SupportedProvider("Cuty", listOf("cuty.io", "cutty.app")),
        SupportedProvider("Exe.io", listOf("exe.io", "exey.io")),
        SupportedProvider("FC.lc", listOf("fc.lc", "fc-lc.xyz")),
        SupportedProvider("GPLinks", listOf("gplinks.co")),
        SupportedProvider("Sub4Unlock", listOf("sub4unlock.com", "sub2unlock.com", "sub2unlock.net", "subs4unlock.com")),
        SupportedProvider("Bit.ly", listOf("bit.ly")),
        SupportedProvider("TinyURL", listOf("tinyurl.com")),
        SupportedProvider("MBoost", listOf("mboost.me")),
        SupportedProvider("Move2Link", listOf("move2link.com", "move2link.id")),
        SupportedProvider("Link2Unlock", listOf("link2unlock.com")),
        SupportedProvider("Platoboost", listOf("platoboost.com", "platoboost.net")),
        SupportedProvider("Rekonise", listOf("rekonise.com")),
        SupportedProvider("Earnlinks", listOf("earnlinks.in", "earnlinks.com"))
    )
}
