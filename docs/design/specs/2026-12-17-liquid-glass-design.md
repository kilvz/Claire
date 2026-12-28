# Liquid Glass Design

## Goals and Rationale

Unify the glass in the UI into a single "liquid" language: cards/panels/controls/floating elements all use frosted glass rendered by the same engine, and hero surfaces (status cards, dialogs, update capsules) use true refraction + dispersion. The user has already confirmed the "liquid" direction in the high-fidelity demo (three candidates: solid / frosted / liquid; liquid was chosen).

Today's three glass implementations each do their own thing, with inconsistent visuals:

1. `GlassBar` / `GlassSurface` in `Surfaces.kt` — self-drawn `GraphicsLayer` background + `BlurEffect(30px)`;
2. `Modifier.glass()` in `chat/ui/DrawerGlass.kt` — the Haze library, blur 22dp + specular highlight rim + press spring (best-looking);
3. `about/ui/UpdateGlassSurface.kt` — `RuntimeShader` true refraction (only the two capsules on the update page).

## Scope

- Build a unified glass engine and material tokens, converging the three implementations above onto a single API.
- Glassify the shared components (cards, groups, status cards, buttons, segmented controls, capsules, input bars, floating buttons) so the whole app consistently becomes "liquid".
- Hero surfaces (status cards, dialogs) use refraction; everything else uses blur.

## Non-goals

- Do not change existing tokens for font size, spacing, line height, or corner radius.
- Do not add a new default wallpaper; glass only blurs "the existing background image / content scrolled behind the glass", and page background colors stay as they are (can be revisited later).
- Do not change the 29 feature modules page by page; it takes effect at once through shared components.
- Do not break the solid-color fallback on devices below Android 12.

## Implementation

### Engine: Haze as the primary, RuntimeShader refraction as the secondary

- **Use Haze as the main blur engine** (existing dependency `dev.chrisbanes.haze:haze:1.2.2`): `HazeState` + `hazeSource` (marks the background) + `hazeEffect` (marks the glass). Claire's `LocalGlassHaze` lets any component obtain the same glass state nearby, **with no need to pass a backdrop card by card** — this is the key to glassifying the whole app without touching 300+ call sites.
- **Use `RuntimeShader` for refraction (hero)**: reuse `UpdateGlassSurface`'s AGSL refraction + dispersion + saturation, feeding it a background captured by a local `GraphicsLayer`; effective on Android 13+, otherwise falls back to Haze blur.

### Unified material tokens

Add `GlassMaterial` (blur / tint / refraction / dispersion / saturation / rim / specular) and presets:

- `Bar` (input bar / bottom bar / floating button): blur 22, tint dark 0.55 / light white 0.78;
- `Surface` (small glass block): one step more transparent;
- `Panel` (cards / groups): blur 24, tint 0.62, to keep text readable;
- `Hero` (status cards / dialogs): blur 12 + refraction 1.35 + dispersion 0.18 + saturation 1.45.

The specular highlight rim is unified into one rule: light = white highlight on the top edge + dark hairline on the bottom edge; dark = a ring of white hairline gradient. Presses uniformly use a spring (dampingRatio 0.5 / stiffness 600).

### Fallback chain

- Android < 12: solid card background (current behavior);
- Android 12+: Haze blur;
- Android 13+ with a material that has refraction: refraction + blur.

## Verification

- After migration, `:app:assembleDebug` passes and existing Compose tests do not regress (the solid-color fallback path for glass uses solid colors in the test environment).
- On-device screenshots: the settings page, home page, and chat page match the "liquid" look from the demo in both dark and light modes.
