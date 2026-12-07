package dev.cluvex.strata.feature.props

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.cluvex.strata.core.phantom.DependencyScanner
import dev.cluvex.strata.core.phantom.Link
import dev.cluvex.strata.core.phantom.LinkKind
import dev.cluvex.strata.core.phantom.Nal
import dev.cluvex.strata.core.phantom.NalCommand
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun colorOf(kind: LinkKind) = when (kind) {
    LinkKind.USES -> Color(0xFF29D3FF)
    LinkKind.USED_BY -> Color(0xFF5CFF8A)
    LinkKind.UNRESOLVED -> Color(0xFFFF3D5A)
}

@Composable
fun NexusLab(path: String) {
    val root = LocalContext.current.filesDir
    val scope = rememberCoroutineScope()
    var links by remember(path) { mutableStateOf<List<Link>>(emptyList()) }
    var script by remember(path) { mutableStateOf("inspect\nphantom\nreplace \"antigo\" \"novo\"\ndiff") }
    var plan by remember(path) { mutableStateOf<List<NalCommand>?>(null) }
    var output by remember(path) { mutableStateOf("") }
    var busy by remember(path) { mutableStateOf(false) }
    var angle by remember { mutableFloatStateOf(0f) }

    fun launchSafely(block: suspend () -> Unit) {
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                output = e.message ?: "Falha na operação"
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        FilledTonalButton(enabled = !busy, onClick = {
            launchSafely {
                links = withContext(Dispatchers.IO) { DependencyScanner.scan(File(path)) { ensureActive() } }
                output = if (links.isEmpty()) "Nenhuma relação encontrada" else ""
            }
        }) { Text("Grafo 3D de dependências") }

        if (links.isNotEmpty()) {
            Canvas(
                Modifier.fillMaxWidth().height(240.dp).pointerInput(Unit) {
                    detectHorizontalDragGestures { _, dx -> angle += dx / 150f }
                },
            ) {
                val center = Offset(size.width / 2, size.height / 2)
                val radius = size.height * 0.4f
                links.forEachIndexed { i, link ->
                    val y = 1f - 2f * (i + 0.5f) / links.size
                    val r = sqrt(1f - y * y)
                    val a = i * 2.4f + angle
                    val depth = r * sin(a)
                    val point = center + Offset(r * cos(a) * radius * 1.4f, y * radius)
                    val color = colorOf(link.kind)
                    drawLine(color.copy(alpha = 0.4f), center, point, 3f)
                    drawCircle(color, 12f + depth * 6f, point)
                }
                drawCircle(Color.White, 18f, center)
            }
            links.forEach { Text("● ${it.name}", color = colorOf(it.kind), style = MaterialTheme.typography.bodySmall) }
            Text("Azul: usa. Verde: usado por. Vermelho: não resolvido na pasta. Análise textual.", style = MaterialTheme.typography.bodySmall)
        }

        OutlinedTextField(
            value = script,
            onValueChange = {
                script = it
                plan = null
            },
            label = { Text("Script NAL") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        FilledTonalButton(enabled = !busy, onClick = {
            val ready = plan
            if (ready == null) {
                launchSafely {
                    val parsed = Nal.parse(script)
                    plan = parsed
                    val warning = if (parsed.any { it.verb == "apply" }) "\nATENÇÃO: o arquivo original será gravado." else ""
                    output = "Plano: " + parsed.joinToString(" → ") { it.verb } + warning
                }
            } else {
                plan = null
                launchSafely {
                    output = withContext(Dispatchers.IO) { Nal.run(ready, File(path), root) { ensureActive() } }
                }
            }
        }) { Text(if (plan == null) "Planejar" else "Executar plano") }
        Text(output, style = MaterialTheme.typography.bodySmall)
    }
}
