package dev.cluvex.strata.core.phantom

import java.io.File
import java.security.MessageDigest
import kotlin.math.ln

data class PhantomBlock(val entropy: Float, val hash: String)

data class PhantomScan(val type: String, val size: Long, val sha256: String, val blocks: List<PhantomBlock>)

object PhantomEngine {
    const val MAX_BYTES = 512L * 1024 * 1024
    private const val BLOCKS = 64

    fun scan(file: File, checkpoint: () -> Unit = {}): PhantomScan {
        require(file.isFile && file.canRead()) { "Arquivo local sem acesso de leitura" }
        val size = file.length()
        require(size <= MAX_BYTES) { "Arquivo acima de 512 MB" }
        val total = MessageDigest.getInstance("SHA-256")
        val blocks = mutableListOf<PhantomBlock>()
        val blockSize = maxOf(1L, (size + BLOCKS - 1) / BLOCKS)
        val buffer = ByteArray(64 * 1024)
        var head = ByteArray(0)
        file.inputStream().use { input ->
            var left = size
            while (left > 0) {
                val part = MessageDigest.getInstance("SHA-256")
                val counts = LongArray(256)
                val target = minOf(blockSize, left)
                var done = 0L
                while (done < target) {
                    checkpoint()
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), target - done).toInt())
                    check(n >= 0) { "O arquivo mudou durante a leitura" }
                    if (head.size < 16) head += buffer.copyOf(minOf(n, 16 - head.size))
                    total.update(buffer, 0, n)
                    part.update(buffer, 0, n)
                    for (i in 0 until n) counts[buffer[i].toInt() and 255]++
                    done += n
                }
                blocks += PhantomBlock(entropy(counts, done), hex(part.digest()))
                left -= done
            }
        }
        return PhantomScan(detect(head), size, hex(total.digest()), blocks)
    }

    /** Shannon entropy normalised to 0..1. */
    private fun entropy(counts: LongArray, total: Long): Float {
        var h = 0.0
        for (c in counts) if (c > 0) {
            val p = c.toDouble() / total
            h -= p * ln(p) / ln(2.0)
        }
        return (h / 8.0).toFloat()
    }

    private fun detect(head: ByteArray): String {
        val h = hex(head)
        return when {
            h.startsWith("504b0304") -> "ZIP (APK, JAR, DOCX...)"
            h.startsWith("6465780a") -> "DEX Android"
            h.startsWith("7f454c46") -> "ELF nativo"
            h.startsWith("89504e47") -> "Imagem PNG"
            h.startsWith("ffd8ff") -> "Imagem JPEG"
            h.startsWith("25504446") -> "PDF"
            h.startsWith("676c5446") -> "Modelo 3D GLB"
            h.startsWith("377abcaf") -> "7-Zip"
            h.startsWith("52617221") -> "RAR"
            h.startsWith("1f8b") -> "GZIP"
            else -> "Não identificado pela assinatura"
        }
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

    /** Compares with the saved twin; returns null when there is none. */
    fun changedBlocks(store: File, scan: PhantomScan): Set<Int>? {
        if (!store.isFile) return null
        val old = store.readLines()
        if (old.firstOrNull() == scan.sha256) return emptySet()
        val hashes = old.drop(1)
        return scan.blocks.indices.filter { hashes.getOrNull(it) != scan.blocks[it].hash }.toSet()
    }

    fun saveTwin(store: File, scan: PhantomScan) {
        store.parentFile?.mkdirs()
        store.writeText((listOf(scan.sha256) + scan.blocks.map { it.hash }).joinToString("\n"))
    }

    fun twinFile(root: File, path: String) =
        File(root, "phantom/" + hex(MessageDigest.getInstance("SHA-256").digest(path.toByteArray())))
}
