package com.wangzan101.mika.core.rules

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Find "who calls a given method" in compiled artifacts: read each .class constant pool, without executing code.
 * For repo rules that can only be told apart by type — in source, `.take(` doesn't reveal whether the receiver is a String or a List; after compilation they are two different methods.
 * Shared by the guard tests of core and app (each checks its own artifacts).
 */
object CompiledCalls {
    /** `String.take(Int)`, which takes the first N UTF-16 units of a string: it can cut an emoji in half, see [stringTakeCallers]. */
    private const val STRINGS = "kotlin/text/StringsKt"
    private const val TEXT_CUT = "com/wangzan101/mika/core/model/TextCutKt"
    private const val STRING_INT = "(Ljava/lang/String;I)"

    /** Classes in [classes] that call `take(Int)` on a String (inner classes and lambdas are attributed to the outer class, written as `package/path/ClassName`). */
    fun stringTakeCallers(classes: File): Set<String> = callers(classes, STRINGS, "take", STRING_INT)

    /** Classes in [classes] that call `takeWhole`; used to confirm this scan really read the compiled artifacts. */
    fun takeWholeCallers(classes: File): Set<String> = callers(classes, TEXT_CUT, "takeWhole", STRING_INT)

    /** The compiled artifact (directory or jar) that [type] lives in. */
    fun classesOf(type: Class<*>): File = File(type.protectionDomain.codeSource.location.toURI())

    /**
     * Classes in [classes] (directory or jar) that call [name] on [owner] with a method descriptor starting with [descriptorPrefix].
     * [owner] is a JVM internal name (`kotlin/text/StringsKt`).
     */
    fun callers(classes: File, owner: String, name: String, descriptorPrefix: String): Set<String> {
        val hits = sortedSetOf<String>()
        val visit = { path: String, input: InputStream ->
            if (calls(input, owner, name, descriptorPrefix)) hits += path.removeSuffix(".class").substringBefore('$')
        }
        if (classes.isDirectory) {
            classes.walkTopDown().filter { it.isFile && it.extension == "class" }.forEach { f ->
                f.inputStream().buffered().use { visit(f.relativeTo(classes).invariantSeparatorsPath, it) }
            }
        } else if (classes.isFile) {
            ZipFile(classes).use { zip ->
                zip.entries().asSequence().filter { it.name.endsWith(".class") }.forEach { e ->
                    zip.getInputStream(e).buffered().use { visit(e.name, it) }
                }
            }
        }
        return hits
    }

    /** Reads a .class constant pool to see whether it contains a reference to that method. */
    private fun calls(input: InputStream, owner: String, name: String, descriptorPrefix: String): Boolean {
        val data = DataInputStream(input)
        if (data.readInt() != 0xCAFEBABE.toInt()) return false
        data.readUnsignedShort()
        data.readUnsignedShort()
        val count = data.readUnsignedShort()
        val text = arrayOfNulls<String>(count)
        val classNames = IntArray(count)
        val nameTypes = arrayOfNulls<IntArray>(count)
        val methodRefs = ArrayList<IntArray>()
        fun skip(n: Int) = data.readFully(ByteArray(n))
        var i = 1
        while (i < count) {
            when (val tag = data.readUnsignedByte()) {
                1 -> { val bytes = ByteArray(data.readUnsignedShort()); data.readFully(bytes); text[i] = String(bytes, Charsets.UTF_8) }
                3, 4 -> skip(4)
                // long and double occupy two slots
                5, 6 -> { skip(8); i++ }
                7 -> classNames[i] = data.readUnsignedShort()
                8, 16, 19, 20 -> skip(2)
                9, 17, 18 -> skip(4)
                10, 11 -> methodRefs += intArrayOf(data.readUnsignedShort(), data.readUnsignedShort())
                12 -> nameTypes[i] = intArrayOf(data.readUnsignedShort(), data.readUnsignedShort())
                15 -> skip(3)
                else -> error("unknown constant pool tag $tag")
            }
            i++
        }
        return methodRefs.any { ref ->
            val nameType = nameTypes[ref[1]] ?: return@any false
            text[classNames[ref[0]]] == owner && text[nameType[0]] == name && text[nameType[1]].orEmpty().startsWith(descriptorPrefix)
        }
    }
}
