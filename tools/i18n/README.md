# Translation tools

These commands use only the Python 3.10+ standard library. They need neither a JDK nor an Android SDK and can be run from the repository root.

```sh
python3 tools/i18n/translations.py check
python3 tools/i18n/translations.py export --output translations.csv
python3 -m unittest discover -s tools/i18n -v
```

## Resource checks

`check` compares `string`, `plurals` and `string-array` entries in `strings*.xml` with the default English `values/` folder. It reports missing and extra keys by resource type, allows entries to move between files, and excludes default entries marked `translatable="false"`. It also detects malformed XML, duplicate resources, invalid plural quantities, a missing plural `other` item, array length differences and dropped format arguments.

The placeholder check is intentionally lightweight: it compares the **number** of substitutions in strings, array items and the plural `other` form. A literal percent written as `%%` is text rather than a substitution and is not counted. It does not require a particular argument order and does not compare every plural form. Languages may use different plural categories; for example, Arabic uses six categories and its `one` and `two` forms may omit a numeric argument. Array lengths must match, but plural category sets need not match English.

The Persian catalog has received an initial linguistic review. Review it in context on a device before release, especially security, privacy, payments and irreversible actions.

Language folders are discovered automatically, including legacy Android language codes and BCP 47 folders such as `values-b+zh+Hant`. Configuration overlays such as `values-night` and `values-zh-v31` are ignored. Arabic and Persian are among them and are written right-to-left. `check` prints the number of languages it actually discovers, so this file does not repeat that number.

Exit codes are **0** for success, **1** for reported translation differences and **2** for invalid resources or I/O errors. The `cli (Python)` job in [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) runs these tests and this check on Python 3.12.

This tool does **not** replace `app/src/test/.../StringResourcesTest.kt`. The JVM tests remain authoritative for exact placeholder sets where applicable, CLDR plural categories and app language registration. Folder discovery alone cannot prove that a language is registered by the app. Run the JVM tests after editing translations:

```sh
./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.mika.i18n.StringResourcesTest'
```

`check` uses the English `values/` as the baseline and compares strings, plurals and string arrays in each language's `strings*.xml`, reporting missing and extra keys by resource type. Entries may move between files; entries marked `translatable="false"` in English are excluded from the comparison. The tool also checks XML syntax, duplicate resources, invalid plural quantity words, missing `other`, array length differences and missing format arguments.

The placeholder check only does a **count comparison**: it covers plain strings, array items and the `other` item of plurals; a literal percent sign written in the text (`%%`) is not counted as a replacement argument; argument order is not required to match, and not every plural form is required to match item by item. Different languages may use different plural categories, for example Arabic has six categories, and the `one` and `two` forms may omit the numeric argument. Array lengths must match, but the set of plural categories is not required to match English.

The tool discovers language directories automatically, supporting legacy Android language codes as well as BCP 47 directories such as `values-b+zh+Hant`, and ignoring configuration-qualified directories such as `values-night` and `values-zh-v31`. Arabic and Persian are written right to left; how many languages are actually discovered is printed by `check`, so no fixed number is given here.

Return codes: **0** means pass, **1** means translation differences were found, **2** means invalid resources or a file read/write error. The existing `cli (Python)` job in [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) runs the tool tests and resource checks under Python 3.12.

This tool **cannot replace** `app/src/test/.../StringResourcesTest.kt`. The exact placeholder sets for applicable resources, CLDR plural rules and App language registration are still governed by the JVM tests; merely discovering a resource directory does not prove the language is registered in the App. After changing translations, you must also run the JVM test above.

## Reference CSV / translation reference table

`export` writes UTF-8 CSV with a BOM for spreadsheet applications. Its columns are:

- `key`, `type`: resource name and type.
- `item`: blank for a string, a quantity for a plural, or a zero-based array index.
- `source`: default English file relative to the resource directory.
- `context`: XML comments immediately before the English entry.
- One column per discovered resource folder: `values`, `values-zh`, `values-b+zh+Hant`, then the other languages, including `values-ar`.

Each plural quantity and array item gets its own row. Quantities used only by a translation are included; missing items remain blank rather than being filled with English. Inline XML, Android backslash escapes, placeholders, commas, newlines and right-to-left text are preserved as cell content. The parent directory of `--output` must exist, and an existing file is overwritten.

The CSV is for reading and translation review only, **not for automatic import**. Do not commit generated CSV files. Edit the XML resources, preserve their escaping and formatting arguments, then run both the Python checks and the JVM resource tests.
