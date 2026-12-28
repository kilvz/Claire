package com.wangzan101.mika.core.miniapp

/**
 *The contract of the small application component library (design draft §8.2) that comes with the APK: the version number corresponds to mika-ui.js and mika-ui.css under `https://lib.mika.local/<version>/`ersion>/`,
 *[TAGS] are all custom elements defined in this version. Mini app interfaces should only use these tags; check the example of the built-in skill miniapp-authoring by checking it。
 */
object ComponentLib {
    const val VERSION = 1

    val TAGS: Set<String> = setOf(
        "mika-list",
        "mika-form",
        "mika-stat",
        "mika-chart",
        "mika-checklist",
        "mika-calendar",
        "mika-empty",
        "mika-ask",
        "mika-run",
        "mika-source-badge",
    )
}
