package com.wangzan101.mika.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Encrypted files are registered via two manual tables ([BackupEngine.ENCRYPTED_FILES] etc., [BackupPrefs.encryptedKeys]).
 * If a new encrypted store is added without registration, it will be exported as ciphertext and the new Keystore cannot decrypt it after switching devices.
 *
 * This scans all `KeystoreKeyCipher(...)` calls in the app main code and resolves the alias (literals, the `const val` pointed to in this file or via `ClassName.CONSTANT`,
 * the default alias when no argument is passed), and verifies each one is registered or has its reason for exclusion documented in [NOT_BACKED_UP].
 * Unresolvable calls also count as failures: the alias must be visible to this test.
 *
 * Ciphertext values in preferences are registered only in [BackupPrefs.encryptedKeys]: this also verifies every store that writes SharedPreferences with a cipher has a key in the table,
 * the table has no stale keys without writers, and the system backup rules (two xml files, three sections) are consistent with [BackupEngine.SECRET_FILES].
 */
class BackupAliasRegistryTest {

    /** Aliases intentionally excluded from backup -> reason. */
    private val NOT_BACKED_UP = mapOf(
        "mika-call-recordings" to "call-recordings/ 是排除目录（体积大，只服务本机）",
    )

    private val srcRoot = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
    private val sources: List<File> = srcRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private val callRegex = Regex("""(?<!fun )\bKeystoreKeyCipher\(\s*([^()]*?)\s*\)""")
    private val defaultRegex = Regex("""fun\s+KeystoreKeyCipher\(\s*alias:\s*String\s*=\s*"([^"]+)"""")

    private fun constIn(file: File, name: String): String? =
        Regex("""const\s+val\s+$name\s*=\s*"([^"]+)"""").find(file.readText())?.groupValues?.get(1)

    private fun resolve(file: File, arg: String): String? {
        Regex("^\"([^\"]+)\"$").find(arg)?.let { return it.groupValues[1] }
        if (arg.isEmpty()) {
            return sources.firstNotNullOfOrNull { defaultRegex.find(it.readText())?.groupValues?.get(1) }
        }
        val parts = arg.split('.')
        val name = parts.last()
        if (!Regex("^[A-Z_][A-Z0-9_]*$").matches(name)) return null
        return if (parts.size == 1) {
            constIn(file, name)
        } else {
            val owner = parts[parts.size - 2]
            sources.filter { it.nameWithoutExtension == owner }.firstNotNullOfOrNull { constIn(it, name) }
        }
    }

    @Test fun everyKeystoreAliasIsRegisteredForBackupOrExplicitlyLeftOut() {
        val registered = BackupEngine.FILE_ALIASES + BackupPrefs.encryptedKeys.values.flatten().map { it.alias }
        val unresolved = mutableListOf<String>()
        val used = mutableMapOf<String, String>()
        // The backup engine builds ciphers itself from the aliases in the table; this does not count as a new encrypted store
        sources.filter { it.parentFile.name != "backup" }.forEach { file ->
            callRegex.findAll(file.readText()).forEach { m ->
                val arg = m.groupValues[1]
                val alias = resolve(file, arg)
                if (alias == null) unresolved += "${file.name}: KeystoreKeyCipher($arg)" else used[alias] = file.name
            }
        }
        assertTrue("found no KeystoreKeyCipher calls; the scan is broken", used.size > 10)
        assertTrue("cannot resolve the alias of: $unresolved — use a string literal or a const val", unresolved.isEmpty())
        val missing = used.filterKeys { it !in registered && it !in NOT_BACKED_UP }
        assertTrue(
            "Keystore aliases not registered in BackupEngine.ENCRYPTED_FILES / BackupPrefs.encryptedKeys " +
                "(they would be exported as ciphertext): $missing",
            missing.isEmpty(),
        )
    }

    private val mainSources = sources.filter { it.parentFile.name != "backup" }

    private fun registeredPrefKeys(): List<String> = BackupPrefs.encryptedKeys.values.flatten().map {
        when (it) {
            is BackupPrefs.EncryptedPrefKey.Exact -> it.key
            is BackupPrefs.EncryptedPrefKey.Prefix -> it.prefix
        }
    }

    /** Registration keys that appear as string literals in the file (whole key `"k"`, prefix `"k...`). */
    private fun mentionsRegisteredKey(text: String): Boolean =
        BackupPrefs.encryptedKeys.values.flatten().any {
            when (it) {
                is BackupPrefs.EncryptedPrefKey.Exact -> text.contains("\"${it.key}\"")
                is BackupPrefs.EncryptedPrefKey.Prefix -> text.contains("\"${it.prefix}")
            }
        }

    /**
     * Every store that both encrypts with cipher and writes to SharedPreferences must register the keys it writes in [BackupPrefs.encryptedKeys].
     * For key names passed in by the caller (e.g. MediaServiceKeys), check every file that constructs it.
     */
    @Test fun everyStoreThatEncryptsIntoSharedPreferencesHasItsKeysRegistered() {
        val writers = mainSources.filter { f ->
            val text = f.readText()
            text.contains(".encrypt(") && text.contains("putString(")
        }
        assertTrue("found no encrypting SharedPreferences writers; the scan is broken", writers.size >= 5)
        val missing = mutableListOf<String>()
        writers.forEach { writer ->
            if (mentionsRegisteredKey(writer.readText())) return@forEach
            val classes = Regex("""\bclass\s+(\w+)""").findAll(writer.readText()).map { it.groupValues[1] }.toSet()
            val callers = mainSources.filter { it != writer && classes.any { c -> Regex("""\b$c\(""").containsMatchIn(it.readText()) } }
            if (callers.isEmpty()) missing += writer.name
            callers.filterNot { mentionsRegisteredKey(it.readText()) }.forEach { missing += "${it.name} (via ${writer.name})" }
        }
        assertTrue(
            "These stores write encrypted values into SharedPreferences but none of their keys is registered in " +
                "BackupPrefs.encryptedKeys, so a backup would carry ciphertext the new install cannot read: $missing. " +
                "Add the prefs file and key (Exact/Prefix; Shape.JSON_MAP when the value is a JSON object of ciphertexts).",
            missing.isEmpty(),
        )
    }

    /** Every key in the table still has a writer (appears as a string literal in main code outside backup/); when removing storage, remove the registration too. */
    @Test fun everyRegisteredPrefKeyStillHasAWriter() {
        val text = mainSources.joinToString("\n") { it.readText() }
        val stale = registeredPrefKeys().filterNot { text.contains("\"$it") }
        assertTrue("BackupPrefs.encryptedKeys lists keys no store writes any more; remove them: $stale", stale.isEmpty())
    }

    private val resDir = listOf(File("src/main/res/xml"), File("app/src/main/res/xml")).first { it.isDirectory }

    private fun excludes(file: String, section: String?): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(resDir, file))
        val root = section?.let { doc.getElementsByTagName(it).item(0) as Element } ?: doc.documentElement
        val nodes = root.getElementsByTagName("exclude")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .map { "${it.getAttribute("domain")}:${it.getAttribute("path")}" }
    }

    /** The three sections of the system backup rules (cloud backup from Android 12, device transfer, Android 11 and below) share one list; only cloud backup additionally excludes runs/ (size limit). */
    @Test fun systemBackupRulesAgreeAndExcludeEverySecretFile() {
        val cloud = excludes("data_extraction_rules.xml", "cloud-backup")
        val transfer = excludes("data_extraction_rules.xml", "device-transfer")
        val legacy = excludes("backup_rules.xml", null)
        val cloudOnly = setOf("file:runs/", "external:runs/")
        assertEquals("device-transfer must match cloud-backup apart from runs/", cloud.filterNot { it in cloudOnly }, transfer)
        assertEquals("backup_rules.xml must match cloud-backup", cloud.toSet(), legacy.toSet())
        val secrets = BackupEngine.SECRET_FILES.keys + BackupEngine.PROVIDER_KEYS_PATH + BackupEngine.PROVIDER_HEADERS_PATH + "projects/env/"
        val notExcluded = secrets.filter { "file:$it" !in cloud }
        assertTrue(
            "Keystore-encrypted files must stay out of Android system backup (the new phone cannot decrypt them); " +
                "add <exclude domain=\"file\"> for $notExcluded to data_extraction_rules.xml (both sections) and backup_rules.xml",
            notExcluded.isEmpty(),
        )
    }
}
