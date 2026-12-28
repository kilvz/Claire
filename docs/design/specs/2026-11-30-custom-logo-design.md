# Customize the logo (Step 1: App and floating window)

## Intention

Now Claire’s logo is hard-coded. Let users change to their favorite pictures, from simple to complex: this step only involves in-app and floating capsules; desktop icons and app names will be discussed later.

## Goals / What not to do

- Target: The user selects a picture from the photo album in the settings, and the places where the Claire logo and floating capsules are used in the App are replaced with this picture on the spot; the default can be restored.
- Not to do: Desktop icons (Android does not allow changing to any image during runtime. In the future, you can choose between "preset styles" and "fixed shortcuts"), notification bar small icons (the system requires a monochrome silhouette), and App names. The title already exists. In "Personality › Title", the interface text following the title is a follow-up work.
- DON'T DO: Manually drag the cropped interface.

## Practice

There is no other suitable way to copy the "background image" (`ui/theme/SkinImage.kt`):

- **Entrance**: Settings › "Language and Appearance", add a set of "Logo" under the background image. Before changing, there is one line to "select a picture"; after changing, "change to another picture" and "restore default" with a small preview.
- **Picture Selection and Storage**: Select a picture (`PickVisualMedia.ImageOnly`) from the system album, cut it into a square in the center, reduce it to 512px, re-encode it and save it as `files/logo/logo.webp` (without EXIF). If the picture cannot be read, it will prompt failure, and the original one will not move.
- **Version and refresh**: `FeatureFlags` saves a logo version number (0 = default) and provides a change stream; if the import is successful, the new version will be restored to the default setting of 0 and the file will be deleted. The interface re-reads the picture according to the version number, and the suspended capsule is refreshed on the spot in the same process.
- **Follow the changes**: logo components in `ui/components/Logo.kt` (capsules, capsule cards, sidebars, and personal assistant pages all use it), empty dialogue nebula center (`chat/ui/AppNebula.kt`), and welcome page (`setup/ui/WelcomeScreen.kt`). Use it if you have a custom picture, but not the original picture `app/src/main/res/drawable-nodpi/mika_launcher_art.png`.
- **Keep original logo**: About page (`about/ui/AboutScreen.kt`), always use the original logo according to user requirements.

## test

Just write down a few things that prove it is available: read new pictures after importing, and return to the original pictures after restoring to default. Take a look at the real machine to see if the suspension capsule has been replaced.

## Left to implementation

The specific preview style, string wording (in each language), and the method of caching decoded images (refer to `SkinImage`'s in-process single cache).
