package dev.simpilot

internal data class LicenseEntry(
    val id: String,
    val title: String,
    val version: String,
    val license: String,
    val asset: String,
    val copyright: String,
    val project: String? = null,
) {
    val isApp
        get() = id == "project"

    fun matches(query: String) =
        listOf(title, license, id, version).any { it.contains(query.trim(), ignoreCase = true) }
}

internal val licenseEntries =
    listOf(
        LicenseEntry(
            "project",
            "SIM Pilot",
            BuildConfig.VERSION_NAME,
            "Proprietary",
            "SIM-Pilot-LICENSE.txt",
            "Copyright © 2026 ryuya0124 · All rights reserved",
        ),
        LicenseEntry(
            "app.netmonster:core",
            "NetMonster Core",
            "1.4.0",
            "Apache-2.0",
            "netmonster-core-LICENSE.txt",
            "Copyright 2019 Michal Mroček",
            "https://github.com/mroczis/netmonster-core",
        ),
        LicenseEntry(
            "dev.rikka.shizuku:api · dev.rikka.shizuku:provider",
            "Shizuku API / Provider",
            "13.1.5",
            "MIT",
            "shizuku-LICENSE.txt",
            "Copyright © 2021 RikkaW",
            "https://github.com/RikkaApps/Shizuku-API",
        ),
        LicenseEntry(
            "androidx",
            "AndroidX / Jetpack Compose",
            "",
            "Apache-2.0",
            "netmonster-core-LICENSE.txt",
            "The Android Open Source Project contributors",
            "https://developer.android.com/jetpack/androidx",
        ),
    )
