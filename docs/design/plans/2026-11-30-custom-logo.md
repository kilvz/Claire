# Custom logo (in-App and floating window) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The user selects a picture from the album in "Language and Appearance", and the Claire logo in the app and the floating capsule is replaced with it on the spot, which can be restored to the default; the about page keeps the original logo.

**Architecture:** Copy the background image (`ui/theme/SkinImage.kt`): image storage `files/logo/logo.webp`, `FeatureFlags` stores the version number and provides a change stream; a `rememberMikaLogoPainter()` reads the image according to the version number, if not, use `R.drawable.mika_launcher_art`, and use it for all places that need to be changed.

**Tech Stack:** Kotlin, Jetpack Compose, `ImageDecoder`, SharedPreferences (`FeatureFlags`), JUnit (`FeatureFlagsCapsuleTest.MemoryPrefs` for app unit testing).

**Spec:** `docs/design/specs/2026-11-30-custom-logo-design.md`

## Global Constraints

- Storage path `files/logo/logo.webp`, square, sides no longer than 512px, re-encoded (without EXIF), preserve transparency.
- Version number 0 represents the default logo; the preferred key name is `logo_version`.
- The about page (`about/ui/AboutScreen.kt`) will not be changed and will always have the original logo.
- Do not move desktop icons, notification icons, or App names.
- The new string must contain all 13 `strings_settings.xml`s (`StringResourcesTest` requires the same language keys, and Chinese characters cannot be left in non-Chinese and Japanese languages).

## Review Focus

1. Very large photos (tens of millions of pixels) → should not overflow the memory: reduce the size according to the target size when decoding (Task 1 uses a large photo of the original camera for the real machine step).
2. Vertical or horizontal image → Cut into a square shape in the center without deformation (Task 1 `squareCrop` test).
3. The version number is still there but the files are gone (such as cleaning, restoring backup) → return to the default logo, no blank will be displayed (Task 2 real machine steps: delete the files and re-enter).
4. When the suspended capsule is being displayed, change the picture or restore the default → the capsule is refreshed on the spot (Task 3 real machine step).
5. File that cannot be read → The prompt fails and the original logo does not move (Task 1 `import` fails and returns false, Task 3 Toast).

---

### Task 1: Storage - version number and import

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt` (Add next to skin; add key next to companion)
- Create: `app/src/main/java/com/wangzan101/mika/ui/theme/LogoImage.kt`
- Test: `app/src/test/java/com/wangzan101/mika/settings/FeatureFlagsLogoTest.kt`
- Test: `app/src/test/java/com/wangzan101/mika/ui/theme/LogoImageTest.kt`

**Interfaces:**
- Produces (`FeatureFlags`): `fun logoVersion(): Long`, `fun logoVersionChanges(): Flow<Long>` (`callbackFlow` + `distinctUntilChanged`, same as `skinChanges`), `fun setLogoVersion(version: Long)` (`commit()`).
- Produces (`object LogoImage`): `suspend fun import(context: Context, uri: Uri): Boolean`, `fun clear(context: Context)`, `fun load(context: Context, version: Long): ImageBitmap?` (if the version is 0 or the file cannot be read, null is returned; only one copy is cached in the process, according to the version number), `fun squareCrop(width: Int, height: Int): LogoCrop`, `data class LogoCrop(val left: Int, val top: Int, val side: Int)`, `const val SIDE = 512`.

- [ ] **Step 1: Write failed tests**

```kotlin
// FeatureFlagsLogoTest
@Test fun logoVersionDefaultsToZeroAndRoundTrips() {
    val flags = FeatureFlags(MemoryPrefs())
    assertEquals(0L, flags.logoVersion())
    flags.setLogoVersion(42L)
    assertEquals(42L, flags.logoVersion())
}
@Test fun logoVersionChangesEmitsNewVersion() = runBlocking {
    val flags = FeatureFlags(MemoryPrefs())
    val seen = async { flags.logoVersionChanges().take(2).toList() }
    yield(); flags.setLogoVersion(7L)
    assertEquals(listOf(0L, 7L), seen.await())
}

// LogoImageTest
@Test fun squareCropCentersLandscape() = assertEquals(LogoCrop(200, 0, 600), LogoImage.squareCrop(1000, 600))
@Test fun squareCropCentersPortrait() = assertEquals(LogoCrop(0, 200, 600), LogoImage.squareCrop(600, 1000))
@Test fun squareCropKeepsSquare() = assertEquals(LogoCrop(0, 0, 512), LogoImage.squareCrop(512, 512))
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*FeatureFlagsLogoTest' --tests '*LogoImageTest'`
Expected: Compilation failed (`logoVersion`, `LogoImage` are undefined)

- [ ] **Step 3: Implement the three methods of `FeatureFlags` and `LogoImage`**

`import`: When decoding `ImageDecoder`, use `setTargetSize` to shrink the short side to no more than `SIDE` (software splitter), then press `squareCrop` to cut out a square, `WEBP_LOSSY` (≥ Android 11, otherwise `WEBP`) quality 90, write a temporary file and rename it; `setLogoVersion(System.currentTimeMillis())` after success. If the exception returns false, the original file will not be moved. `clear`: Set version to 0, delete files, clear cache.

- [ ] **Step 4: Run the test to confirm it passed**

Run: Same as Step 2
Expected: PASS

- [ ] **Step 5: Submit**

```bash
git add app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt app/src/main/java/com/wangzan101/mika/ui/theme/LogoImage.kt app/src/test/java/com/wangzan101/mika/settings/FeatureFlagsLogoTest.kt app/src/test/java/com/wangzan101/mika/ui/theme/LogoImageTest.kt
git commit -m "Customize logo: save image and version number"
```

### Task 2: Display - use variable logos everywhere

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/ui/components/Logo.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/AppNebula.kt:93`
- Modify: `app/src/main/java/com/wangzan101/mika/setup/ui/WelcomeScreen.kt:54`
- No change: `app/src/main/java/com/wangzan101/mika/about/ui/AboutScreen.kt`

**Interfaces:**
- Consumes: `FeatureFlags.logoVersionChanges()`, `LogoImage.load(...)` of Task 1.
- Produces: `@Composable fun rememberMikaLogoPainter(): Painter` (in `Logo.kt`). The `MikaLogo` signature remains unchanged.

- [ ] **Step 1: Add `rememberMikaLogoPainter()` to `Logo.kt`, use it instead for `MikaLogo`**

According to the version number `produceState` in the IO thread `LogoImage.load`, if you get it, it will be `BitmapPainter`, otherwise `painterResource(R.drawable.mika_launcher_art)`.

- [ ] **Step 2: Replace `painterResource(R.drawable.mika_launcher_art)` of `AppNebula.kt` and `WelcomeScreen.kt` with `rememberMikaLogoPainter()`**

- [ ] **Step 3: Compile**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Submit**

```bash
git add app/src/main/java/com/wangzan101/mika/ui/components/Logo.kt app/src/main/java/com/wangzan101/mika/chat/ui/AppNebula.kt app/src/main/java/com/wangzan101/mika/setup/ui/WelcomeScreen.kt
git commit -m "Customize the logo: Change it with the floating capsule in the App"
```

### Task 3: Set up entrance and real machine verification

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/LanguageScreen.kt` (after the background image group)
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsFocusKey.kt` (plus `LOGO`)
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsSearchIndex.kt` (add one more as `BACKGROUND_SKIN`)
- Modify: 13 `app/src/main/res/values*/strings_settings.xml`

**Interfaces:**
- Consumes: `LogoImage.import/clear`, `FeatureFlags.logoVersionChanges()` for Task 1; `MikaLogo` for Task 2.

- [ ] **Step 1: Add string (original Chinese text; literal translation in English and other languages, traditional Chinese corresponds to simplified Chinese)**

| Key | Simplified |
|---|---|
| `logo_group` | Logo |
| `logo_pick` | Select one from the album |
| `logo_change` | Change one |
| `logo_reset` | Restore default logo |
| `logo_failed` | This picture cannot be read |
| `logo_about` | The logo in the suspended capsule and app will be replaced by this picture, and the desktop icon will remain unchanged. |

- [ ] **Step 2: Add "Logo" group to `LanguageScreen`**

One line: `logo_pick` has not been changed, `logo_change` has been changed, and the end of the line is `MikaLogo(28.dp)` preview; when changing, add a line of `logo_reset` to adjust `LogoImage.clear`; group `FooterNote(logo_about)`. Use `PickVisualMedia.ImageOnly` to select images, and Toast `logo_failed` when `import` returns false. Group plus `focusHighlightTarget(SettingsFocusKey.LOGO)`.

- [ ] **Step 3: Run string and setting related tests**

Run: `./gradlew :app:testDebugUnitTest --tests '*StringResourcesTest' --tests '*Settings*'`
Expected: PASS

- [ ] **Step 4: Real device verification**

Install on the test machine: Select a large image of the original camera (vertical image) → change the settings preview, sidebar, empty dialogue nebula, and floating capsule to a new centered square image; restore the default when the capsule is open → change it back on the spot; the about page always retains the original logo; `adb shell run-as` deletes `files/logo/logo.webp` and re-enters → displays the default logo.

- [ ] **Step 5: Submit**

```bash
git add app/src/main/java/com/wangzan101/mika/settings/ui app/src/main/res
git commit -m "Customize logo: select image in language and appearance, restore to default"
```
