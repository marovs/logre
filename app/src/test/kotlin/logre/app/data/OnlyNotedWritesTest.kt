package logre.app.data

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals

/** A write that goes around [NotedWrites] would be lost in silence if the server refused it. */
class OnlyNotedWritesTest {
    /** Transactions aren't here, because they fail without a connection instead of waiting in a queue. */
    private val writes =
        setOf(
            "FirebaseFirestore.batch",
            "FirebaseFirestore.runBatch",
            "DocumentReference.set",
            "DocumentReference.update",
            "DocumentReference.delete",
            "CollectionReference.add",
        )

    @Test
    fun `only noted writes reach the queue`() {
        val found = appClasses().filterValues { calls -> calls.any { it in writes } }.keys
        val allowed = NotedWrites::class.java.name.replace('.', '/')
        assertEquals(setOf(allowed), found.map { it.substringBefore('$') }.toSet())
    }

    private fun appClasses(): Map<String, Set<String>> {
        val source = checkNotNull(NotedWrites::class.java.protectionDomain?.codeSource)
        val place = File(source.location.toURI())
        if (place.isDirectory) {
            return place
                .walk()
                .filter { it.extension == "class" }
                .associate { it.toRelativeString(place).removeSuffix(".class") to it.inputStream().use(::calls) }
        }
        return ZipFile(place).use { jar ->
            jar
                .entries()
                .asSequence()
                .filter { it.name.endsWith(".class") }
                .associate { it.name.removeSuffix(".class") to jar.getInputStream(it).use(::calls) }
        }
    }

    /** The methods a class refers to, such as `DocumentReference.set`, from its constant pool. */
    private fun calls(input: InputStream): Set<String> {
        val data = DataInputStream(input.buffered())
        data.skipNBytes(8)
        val size = data.readUnsignedShort()
        val texts = mutableMapOf<Int, String>()
        val pairs = mutableMapOf<Int, Pair<Int, Int>>()
        val methods = mutableListOf<Int>()
        var index = 1
        while (index < size) {
            val tag = data.readUnsignedByte()
            when (tag) {
                1 -> texts[index] = data.readUTF()
                7, 8, 16, 19, 20 -> pairs[index] = data.readUnsignedShort() to 0
                9, 10, 11, 12, 17, 18 -> {
                    pairs[index] = data.readUnsignedShort() to data.readUnsignedShort()
                    if (tag == 10 || tag == 11) methods += index
                }
                3, 4 -> data.skipNBytes(4)
                5, 6 -> data.skipNBytes(8)
                15 -> data.skipNBytes(3)
                else -> error("Unknown constant $tag")
            }
            index += if (tag == 5 || tag == 6) 2 else 1
        }
        return methods
            .map { method ->
                val (owner, nameAndType) = pairs.getValue(method)
                val name = texts.getValue(pairs.getValue(nameAndType).first)
                texts.getValue(pairs.getValue(owner).first).substringAfterLast('/') + "." + name
            }.toSet()
    }
}
