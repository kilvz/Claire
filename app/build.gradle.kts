plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // The plugin manifest/registry uses kotlinx.serialization (already a libs dependency, core uses it too)
    alias(libs.plugins.kotlin.serialization)
}

// Build number on the About screen: the short hash of the current commit; "dev" when git is unavailable (e.g. building from a source package)
val gitHash: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: "dev"

android {
    namespace = "com.wangzan101.mika"
    compileSdk = 36

    defaultConfig {
        // Claire installs alongside Mika (Kilv 2026-11-23): its own
        // applicationId, so both can live on one phone. The Kotlin
        // source package stays com.wangzan101.mika (class names only;
        // install identity is the applicationId). Provider authorities
        // use ${applicationId} and runtime code reads
        // context.packageName, so they follow automatically.
        applicationId = "com.kilv.claire"
        minSdk = 29
        targetSdk = 35
        versionCode = 87
        versionName = "2.13.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        // Beta badge after the version number on the About screen; set to false for a stable release
        buildConfigField("boolean", "BETA", "false")
        buildConfigField("boolean", "ADB_LOGS", "false")
    }

    // The sandbox binaries only ship for arm64 (jniLibs/arm64-v8a); the APK stays ABI-agnostic so other devices install normally and show "This device does not support the sandbox".
    // Sandbox binaries execute directly from nativeLibraryDir, so they must be extracted to disk on install
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Offline recognition (the sherpa-onnx AAR) only uses arm64-v8a; the other architectures in the AAR are left out of the APK, and other devices show "This device does not support offline recognition".
            // Exclude by file-name prefix (sherpa/onnxruntime libraries added in later versions are excluded too); do not exclude whole directories, so other libraries such as ML Kit keep those architectures
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { abi -> listOf("lib/$abi/libsherpa-onnx*.so", "lib/$abi/libonnxruntime*.so") }
        }
    }

    // Published builds (perf, release) also get a per-architecture variant: besides the universal APK,
    // a smaller APK carrying only the arm64-v8a native libraries.
    // Both share code, resources, version number and signing and differ only in the other architectures
    // under lib/; each is a complete APK, not a split set installed together.
    // Outputs: app-universal-<type>.apk, app-arm64-v8a-<type>.apk. The split applies to every build type,
    // so it is enabled only when this build is meant to produce perf/release packages; building debug
    // alone still outputs app-debug.apk.
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { Regex("(?i)(perf|release)").containsMatchIn(it) }
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }
    // 自带的运行环境(assets/runtime/rootfs.tar.xz,tools/sandbox/build-runtime.py 生成)已是 xz,不再压一遍
    // 组件库的开发页 assets/miniapp-lib/1/test.html 留在源码里(在那个目录起本地服务器就能打开),不进 APK;
    // 写了这一项就不再套 aapt 的缺省规则,前面几条照抄缺省(隐藏文件、版本库目录、备份文件)
    androidResources {
        noCompress += "xz"
        ignoreAssetsPatterns += listOf(
            "!.svn", "!.git", "!.ds_store", "!*.scc", ".*", "<dir>_*", "!CVS", "!thumbs.db", "!picasa.ini", "!*~",
            "!test.html",
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Evaluation task set (repo-root eval/tasks) is packed into the test APK's assets; the on-device evaluation runner reads the tasks from there
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("eval/tasks"))

    // Permanent release signing (Kilv 2026-11-23): 1.2.0 failed to install
    // over 1.1.0 because both were debug-signed and GitHub runners generate
    // a FRESH debug key on every run, so the signatures never matched. The
    // release key lives in GitHub Actions secrets (see
    // .github/workflows/release.yml) with a local backup under
    // ~/workspace/keystores/; it never enters the repo. Without the env
    // vars (local builds) this config stays empty and the release build
    // type keeps its default (debug) signing.
    signingConfigs {
        create("release") {
            val keystoreFile = System.getenv("KEYSTORE_FILE")
            if (keystoreFile != null) {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // The published APK is the release build, signed with the
        // permanent key above when the CI secrets are present.
        getByName("release") {
            if (System.getenv("KEYSTORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // Installs side by side during on-device acceptance testing, keeping the release build and user data; the default build identity is unchanged.
        if (providers.gradleProperty("devInstall").isPresent) getByName("debug") {
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "Mika Dev")
        }
        // Build for checking UI smoothness: like the release build it is not debuggable (debug builds skip
        // ahead-of-time compilation and the UI feels several times slower, so impressions don't count),
        // signed with the local debug key so it installs over the debug build and keeps its data; profiling tools can sample it. ./gradlew :app:assemblePerf
        create("perf") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            matchingFallbacks += "release"
            // Comparing swipe feel on a real device also uses the optimized build, still installing over the .dev test build and keeping its data.
            if (providers.gradleProperty("devInstall").isPresent) {
                applicationIdSuffix = ".dev"
                resValue("string", "app_name", "Mika Dev")
            }
        }
        // Local log-inspection build: installs side by side, allows adb run-as, records detailed traces from the first launch.
        create("logs") {
            initWith(getByName("perf"))
            applicationIdSuffix = ".logs"
            versionNameSuffix = "-logs"
            isDebuggable = true
            isProfileable = false
            resValue("string", "app_name", "Mika Logs")
            buildConfigField("boolean", "ADB_LOGS", "true")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    // 存量问题冻结在 lint-baseline.xml,CI 只拦新增;重新生成:./gradlew :app:updateLintBaseline
    lint {
        baseline = file("lint-baseline.xml")
        lintConfig = file("lint.xml")
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.protobuf.lite)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.window)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.xz)
    // Sherpa-ONNX model downloads are .tar.bz2 archives unpacked in-app.
    implementation(libs.commons.compress)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    // Both recognition models ship inside the APK; first use does not depend on a Play services download.
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.chinese)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    // The WeChat binding QR code is encoded on-device only; no online image service is called.
    implementation(libs.zxing.core)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // Offline speech recognition: sherpa-onnx 2.0.3 (statically linked onnxruntime), not on Maven, kept in app/libs; see app/libs/README.md for checksums
    implementation(files("libs/sherpa-onnx-2.0.3-static.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // Sandbox path contract (core's testFixtures): AndroidSandbox runs the same set on the JVM and on a real device
    testImplementation(testFixtures(project(":core")))
    androidTestImplementation(testFixtures(project(":core")))

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // The Compose BOM's old transitive version calls the removed InputManager.getInstance on Android 17.
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.junit)
}

// JVM unit tests only run on debug: release/perf/logs share debug's code, so building and running each is repetition (and a bare :app:test runs out of memory)
androidComponents {
    beforeVariants { variant -> if (variant.buildType != "debug") variant.enableUnitTest = false }
}

// 发布包签名:assembleRelease 出包后接着用发布密钥签,并带上从旧证书(早期版本用的本机调试证书)换到发布密钥的
// 证明 signing/mika.lineage,装着旧版的手机能直接覆盖升级。密钥和密码只放在本机 ~/.gradle/gradle.properties
// (mikaReleaseStoreFile / mikaReleaseStorePassword / mikaReleaseKeyAlias / mikaOldStoreFile),缺了就跳过,
// 产物仍只是 *-unsigned.apk。签好的包:outputs/apk/release/Mika-v<版本>.apk、Mika-v<版本>-arm64.apk。说明见 docs/dev/release.md
val releaseSigning: Map<String, String?> =
    listOf("mikaReleaseStoreFile", "mikaReleaseStorePassword", "mikaReleaseKeyAlias", "mikaOldStoreFile")
        .associateWith { providers.gradleProperty(it).orNull }
val signReleaseApks by tasks.registering {
    description = "Signs the release APKs with the release key and the rotation lineage from the old certificate."
    onlyIf { releaseSigning.values.all { it != null } }
    val version = android.defaultConfig.versionName
    val dir = layout.buildDirectory.dir("outputs/apk/release")
    val lineage = file("signing/mika.lineage")
    val apksigner = android.sdkDirectory.resolve("build-tools/${android.buildToolsVersion}/apksigner")
    doLast {
        val out = dir.get().asFile
        mapOf("universal" to "Mika-v$version.apk", "arm64-v8a" to "Mika-v$version-arm64.apk").forEach { (abi, name) ->
            val signed = out.resolve(name)
            val process = ProcessBuilder(
                apksigner.path, "sign",
                // 第一个签名者是旧证书:v1/v2 签名和换钥证明都要它
                "--ks", releaseSigning.getValue("mikaOldStoreFile"), "--ks-pass", "pass:android",
                "--ks-key-alias", "androiddebugkey", "--key-pass", "pass:android",
                "--next-signer", "--ks", releaseSigning.getValue("mikaReleaseStoreFile"),
                "--ks-pass", "env:MIKA_RELEASE_STORE_PASSWORD", "--ks-key-alias", releaseSigning.getValue("mikaReleaseKeyAlias"),
                "--lineage", lineage.path,
                // 默认只在 Android 13+ 换用新密钥;minSdk 29 的手机都认 v3 换钥,统一从 Android 9 起用新密钥
                "--rotation-min-sdk-version", "28",
                "--out", signed.path, out.resolve("app-$abi-release-unsigned.apk").path,
            ).inheritIO()
            process.environment()["MIKA_RELEASE_STORE_PASSWORD"] = releaseSigning.getValue("mikaReleaseStorePassword")
            check(process.start().waitFor() == 0) { "apksigner failed for $name" }
            out.resolve("$name.idsig").delete()
        }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(signReleaseApks) }

// LicensesTest 读仓库的 licenses/THIRD_PARTY_NOTICES.md:让它参与测试的增量判断
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("licenses/THIRD_PARTY_NOTICES.md")).withPropertyName("thirdPartyNotices")
}
