package dev.cluvex.strata.feature.props

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.cluvex.strata.core.phantom.PhantomEngine
import dev.cluvex.strata.core.phantom.PhantomScan
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PhantomXray(path: String) {
    val root = LocalContext.current.filesDir
    val scope = rememberCoroutineScope()
    var busy by remember(path) { mutableStateOf(false) }
    var scan by remember(path) { mutableStateOf<PhantomScan?>(null) }
    var changed by remember(path) { mutableStateOf<Set<Int>?>(null) }
    var message by remember(path) { mutableStateOf("") }
    var angle by remember(path) { mutableFloatStateOf(0.7f) }

    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        FilledTonalButton(enabled = !busy, onClick = {
            busy = true
            message = "Analisando..."
            scope.launch {
                try {
                    val (result, diff) = withContext(Dispatchers.IO) {
                        val r = PhantomEngine.scan(File(path)) { ensureActive() }
                        r to PhantomEngine.changedBlocks(PhantomEngine.twinFile(root, path), r)
                    }
                    scan = result
                    changed = diff
                    message = when {
                        diff == null -> "Sem gêmeo salvo"
                        diff.isEmpty() -> "Idêntico ao gêmeo salvo"
                        else -> "ALTERADO: ${diff.size} blocos diferentes"
                    }
                } catch (e: java.io.IOException) {
                    message = e.message ?: "Erro de leitura"
                } catch (e: IllegalArgumentException) {
                    message = e.message ?: "Arquivo não suportado"
                } catch (e: IllegalStateException) {
                    message = e.message ?: "Falha na análise"
                } finally {
                    busy = false
                }
            }
        }) { Text("Raio-X Fantasma 3D") }

        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.primary)

        scan?.let { s ->
            Text("${s.type}\nSHA-256: ${s.sha256}", style = MaterialTheme.typography.bodySmall)
            Canvas(
                Modifier.fillMaxWidth().height(220.dp).pointerInput(Unit) {
                    detectHorizontalDragGestures { _, dx -> angle += dx / 150f }
                },
            ) {
                val cell = size.width / 13f
                val c = cos(angle)
                val n = sin(angle)
                // Far towers first so near ones cover them.
                s.blocks.indices.map { i ->
                    val x = (i % 8 - 3.5f) * cell
                    val z = (i / 8 - 3.5f) * cell
                    Triple(i, x * c - z * n, x * n + z * c)
                }.sortedBy { it.third }.forEach { (i, x, z) ->
                    val e = s.blocks[i].entropy
                    val base = Offset(size.width / 2 + x, size.height * 0.68f + z * 0.5f)
                    val top = base.y - 6f - e * cell * 3f
                    val w = cell * 0.32f
                    val color = if (changed?.contains(i) == true) Color(0xFFFF3D5A)
                    else Color(0.2f + e * 0.6f, 0.85f - e * 0.55f, 0.9f)
                    drawRect(color.copy(alpha = 0.65f), Offset(base.x - w, top), androidx.compose.ui.geometry.Size(w * 2, base.y - top))
                    val cap = Path().apply {
                        moveTo(base.x - w, top)
                        lineTo(base.x, top - w * 0.5f)
                        lineTo(base.x + w, top)
                        lineTo(base.x, top + w * 0.5f)
                        close()
                    }
                    drawPath(cap, color)
                }
            }
            Text(
                "Cada torre é um trecho do arquivo; altura = entropia; vermelho = mudou. Arraste para girar.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = {
                scope.launch {
                    message = try {
                        withContext(Dispatchers.IO) { PhantomEngine.saveTwin(PhantomEngine.twinFile(root, path), s) }
                        changed = emptySet()
                        "Gêmeo salvo"
                    } catch (e: java.io.IOException) {
                        e.message ?: "Não foi possível salvar"
                    }
                }
            }) { Text("Salvar gêmeo deste estado") }
        }
    }
}
