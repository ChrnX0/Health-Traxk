package club.touchtech.openmemeband.ui

import java.io.File
import java.lang.reflect.Modifier
import java.util.jar.JarFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.commons.AnalyzerAdapter

/**
 * What a page keeps with `rememberSaveable` is found again by where it stands, and the hash code of each `key(…)` around it is part of that.
 * An enum has another hash code each time the app starts. Compose goes by its place among the others when it is the key itself, not when it
 * is inside of one, so under such a key all is lost once Android ends the app in the background: the day, the open window, the half written
 * note. Turning the phone shows nothing of it, nor does a test that opens the app again, for the process is the same.
 *
 * This sees the type that the code gives for a key: not what is in a list, nor what is only known as `Any`.
 */
class SameKeyNextTimeTest {
    @Test
    fun `a key around what is kept is the same the next time the app starts`() {
        val keys = classes().flatMap(::keys).filter { it.around }.toList()
        assertTrue("found only ${keys.size}", keys.size >= 10)
        val wrong = keys.flatMap { key -> key.types.mapNotNull { type -> changes(type)?.let { "${key.where}: $it" } } }
        assertEquals("give key(…) a name, a number or a date", emptyList<String>(), wrong)
    }

    /** [around] says whether anything stands under it that could keep something. */
    private class Key(val where: String, val types: List<String>, var around: Boolean = false)

    /** What of a [type] is another in each process, if anything is. */
    private fun changes(type: String): String? = changes(Class.forName(type.replace('/', '.'), false, javaClass.classLoader), inside = false)

    private fun changes(type: Class<*>, inside: Boolean): String? = when {
        type.isPrimitive || type.name.startsWith("java.") && !type.isArray -> null
        type.isEnum -> "the enum ${type.simpleName}".takeIf { inside }
        type.isSealed -> type.permittedSubclasses.firstNotNullOfOrNull { changes(it, inside) }
        type.declaredMethods.none { it.name == "hashCode" && it.parameterCount == 0 } -> "${type.name}, which has no hash code of its own"
        else -> type.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
            .firstNotNullOfOrNull { changes(it.type, inside = true) }?.let { "${type.simpleName} has $it" }
    }

    /** Every `key(…)` in a class, with the types of what it is given. */
    private fun keys(code: ByteArray): List<Key> {
        val found = ArrayList<Key>()
        var owner = ""
        var file = ""
        ClassReader(code).accept(object : ClassVisitor(Opcodes.ASM9) {
            override fun visit(version: Int, access: Int, name: String, signature: String?, superName: String?, interfaces: Array<String>?) {
                owner = name
            }

            override fun visitSource(source: String?, debug: String?) {
                file = source ?: owner
            }

            override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<String>?): MethodVisitor {
                var line = 0
                val open = ArrayList<Key>()
                // key(a, b, c) joins a with b, and the two with c, before it begins.
                val joined = ArrayList<String>()
                return object : AnalyzerAdapter(Opcodes.ASM9, owner, access, name, descriptor, null) {
                    override fun visitLineNumber(at: Int, start: Label) {
                        line = at
                        super.visitLineNumber(at, start)
                    }

                    /** The type of what was given last but [before]. */
                    private fun given(before: Int = 0): List<String> = listOfNotNull(stack.orEmpty().let { it.getOrNull(it.lastIndex - before) } as? String).filter { it != JOINED }

                    override fun visitMethodInsn(opcode: Int, of: String, called: String, takes: String, isInterface: Boolean) {
                        when {
                            of == COMPOSER && called == "joinKey" -> joined += given(1) + given()
                            of == COMPOSER && called == "startMovableGroup" -> {
                                open += Key("$file:$line", joined + given()).also(found::add)
                                joined.clear()
                            }
                            of == COMPOSER && called == "endMovableGroup" -> open.removeLast()
                            called == "SaveableStateProvider" -> found += Key("$file:$line", given(3), around = true)
                            // What Compose has of its own keeps nothing, but for this.
                            COMPOSER in takes && (!of.startsWith(RUNTIME) || of.startsWith("${RUNTIME}saveable/")) -> open.forEach { it.around = true }
                        }
                        super.visitMethodInsn(opcode, of, called, takes, isInterface)
                        if (of == COMPOSER && called == "joinKey") stack?.let { it[it.lastIndex] = JOINED }
                    }
                }
            }
        }, ClassReader.EXPAND_FRAMES)
        return found
    }

    private fun classes(): Sequence<ByteArray> {
        val from = File(Class.forName("club.touchtech.openmemeband.ui.AppShellKt").protectionDomain.codeSource.location.toURI())
        if (from.isDirectory) return from.walk().filter { it.extension == "class" }.map { it.readBytes() }
        val jar = JarFile(from)
        return jar.entries().asSequence().filter { it.name.endsWith(".class") }.map { entry -> jar.getInputStream(entry).use { it.readBytes() } }
    }

    private companion object {
        const val RUNTIME = "androidx/compose/runtime/"
        const val COMPOSER = "${RUNTIME}Composer"

        /** What `key(a, b)` makes of the two, each of which is looked at by itself. */
        const val JOINED = "joined"
    }
}
