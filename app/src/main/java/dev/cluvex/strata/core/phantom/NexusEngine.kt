package dev.cluvex.strata.core.phantom

import java.io.File

enum class LinkKind { USES, USED_BY, UNRESOLVED }

data class Link(val name: String, val kind: LinkKind)

/** Textual reference analysis: a heuristic, not a compiler. */
object DependencyScanner {
    private val textTypes = setOf("kt", "java", "js", "ts", "html", "css", "json", "xml", "py", "smali", "md", "gradle", "kts")
    private val patterns = listOf(
        Regex("""(?m)^\s*import\s+([\w.]+)"""),
        Regex("""(?:src|href)\s*=\s*["']([^"'#?:]+)["']"""),
        Regex("""(?:require\(|from\s+|url\()\s*["']([^"']+)["']"""),
    )

    private fun readable(f: File) = f.isFile && f.canRead() && f.length() < 512 * 1024 && f.extension.lowercase() in textTypes

    private fun references(f: File): Set<String> = f.readText().let { text ->
        patterns.flatMap { p -> p.findAll(text).map { it.groupValues[1] }.toList() }.toSet()
    }

    private fun key(ref: String): String {
        val last = ref.substringAfterLast('/')
        val ext = last.substringAfterLast('.', "")
        return if (ref.contains('/') || ext.lowercase() in textTypes) last.substringBeforeLast('.') else ext.ifEmpty { last }
    }

    fun scan(target: File, checkpoint: () -> Unit): List<Link> {
        require(readable(target)) { "O grafo aceita arquivos de código ou texto de até 512 KB" }
        val folder = requireNotNull(target.parentFile) { "Sem pasta de origem" }
        val others = folder.walkTopDown().maxDepth(4).filter { readable(it) && it != target }.take(300).toList()
        val names = others.map { it.nameWithoutExtension }.toSet()
        val uses = references(target).map {
            Link(it, if (key(it) in names) LinkKind.USES else LinkKind.UNRESOLVED)
        }
        val usedBy = others.filter { other ->
            checkpoint()
            references(other).any { key(it) == target.nameWithoutExtension }
        }.map { Link(it.name, LinkKind.USED_BY) }
        return (usedBy + uses.sortedBy { it.kind }).take(24)
    }
}

data class NalCommand(val line: Int, val verb: String, val args: List<String>)

/** NAL: one command per line over the selected file. Edits go to a phantom copy first. */
object Nal {
    private val arity = mapOf(
        "inspect" to 0, "deps" to 0, "snapshot" to 0, "phantom" to 0,
        "replace" to 2, "append" to 1, "diff" to 0, "apply" to 0, "discard" to 0,
    )
    private val token = Regex("\"([^\"]*)\"|(\\S+)")

    fun parse(script: String): List<NalCommand> {
        var hasPhantom = false
        val commands = script.lines().mapIndexedNotNull { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@mapIndexedNotNull null
            val parts = token.findAll(line).map { it.groups[1]?.value ?: it.value }.toList()
            val verb = parts.first()
            val n = index + 1
            val expected = requireNotNull(arity[verb]) { "Linha $n: comando desconhecido '$verb'" }
            require(parts.size - 1 == expected) { "Linha $n: '$verb' espera $expected argumento(s)" }
            if (verb == "phantom") hasPhantom = true
            if (verb in setOf("replace", "append", "diff", "apply", "discard")) {
                require(hasPhantom) { "Linha $n: use 'phantom' antes de '$verb'" }
            }
            if (verb == "replace") require(parts[1].isNotEmpty()) { "Linha $n: texto procurado vazio" }
            if (verb == "apply" || verb == "discard") hasPhantom = false
            NalCommand(n, verb, parts.drop(1))
        }
        require(commands.isNotEmpty()) { "Script vazio" }
        return commands
    }

    fun run(commands: List<NalCommand>, target: File, root: File, checkpoint: () -> Unit): String {
        val log = StringBuilder()
        var original = ""
        var draft = ""
        var baseHash = ""
        fun hash() = PhantomEngine.scan(target, checkpoint).sha256
        for (c in commands) {
            checkpoint()
            val result = when (c.verb) {
                "inspect" -> PhantomEngine.scan(target, checkpoint).let { "${it.type}, ${it.size} bytes\n${it.sha256}" }
                "deps" -> DependencyScanner.scan(target, checkpoint).joinToString("\n") { "${it.kind}: ${it.name}" }
                "snapshot" -> {
                    PhantomEngine.saveTwin(PhantomEngine.twinFile(root, target.path), PhantomEngine.scan(target, checkpoint))
                    "gêmeo salvo"
                }
                "phantom" -> {
                    require(target.length() <= 1024 * 1024) { "Edição limitada a 1 MB" }
                    baseHash = hash()
                    val bytes = target.readBytes()
                    original = bytes.decodeToString()
                    require(original.encodeToByteArray().contentEquals(bytes)) { "Só arquivos de texto UTF-8 podem ser editados" }
                    draft = original
                    "cópia fantasma criada na memória"
                }
                "replace" -> {
                    val count = draft.split(c.args[0]).size - 1
                    draft = draft.replace(c.args[0], c.args[1])
                    "$count ocorrência(s) substituída(s)"
                }
                "append" -> {
                    draft += "\n" + c.args[0]
                    "linha acrescentada"
                }
                "diff" -> diff(original, draft)
                "apply" -> {
                    check(hash() == baseHash) { "O original mudou; nada foi gravado" }
                    val backup = File(root, "phantom/backup/${baseHash}_${target.name}")
                    backup.parentFile?.mkdirs()
                    target.copyTo(backup, overwrite = true)
                    target.writeText(draft)
                    "aplicado. Backup interno: ${backup.name}"
                }
                else -> {
                    draft = original
                    "alterações descartadas"
                }
            }
            log.append("[${c.line}] ${c.verb}: $result\n")
        }
        return log.toString()
    }

    private fun diff(a: String, b: String): String {
        if (a == b) return "sem diferenças"
        val x = a.lines()
        val y = b.lines()
        var start = 0
        while (start < minOf(x.size, y.size) && x[start] == y[start]) start++
        var end = 0
        while (end < minOf(x.size, y.size) - start && x[x.size - 1 - end] == y[y.size - 1 - end]) end++
        val removed = x.subList(start, x.size - end).take(8).joinToString("") { "\n- $it" }
        val added = y.subList(start, y.size - end).take(8).joinToString("") { "\n+ $it" }
        return "a partir da linha ${start + 1}$removed$added"
    }
}
