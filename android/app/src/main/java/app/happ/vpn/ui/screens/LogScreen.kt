package app.happ.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.happ.vpn.R
import app.happ.vpn.ui.MainViewModel
import app.happ.vpn.ui.components.MonoDivider
import app.happ.vpn.ui.components.MonoSecondaryButton
import app.happ.vpn.ui.icons.ChevronIcon
import app.happ.vpn.ui.icons.CopyIcon
import app.happ.vpn.ui.icons.TrashIcon
import app.happ.vpn.ui.theme.Mono
import app.happ.vpn.ui.theme.MonoSize

/**
 * Journal of the core: service state, "test all nodes" and the raw log lines.
 * Rows alternate between two flat shades; there is no elevation anywhere.
 */
@Composable
fun LogScreen(viewModel: MainViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val status by viewModel.connectionStatus.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().background(Mono.Black)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(Mono.Black)
                .padding(start = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.height(48.dp)) {
                ChevronIcon(Modifier.rotate(180f), Mono.White)
            }
            Text(
                text = context.getString(R.string.logs_title),
                modifier = Modifier.weight(1f),
                color = Mono.White,
                fontSize = MonoSize(17)
            )
            IconButton(
                onClick = {
                    val text = logs.joinToString("\n")
                    if (text.isBlank()) {
                        viewModel.notify(context.getString(R.string.log_empty))
                    } else {
                        viewModel.copyText(context, text, context.getString(R.string.logs_copied))
                    }
                },
                modifier = Modifier
                    .height(48.dp)
                    .semantics { contentDescription = context.getString(R.string.copy_logs) }
            ) {
                CopyIcon(tint = Mono.White)
            }
            IconButton(
                onClick = { viewModel.clearLogs() },
                modifier = Modifier
                    .height(48.dp)
                    .semantics { contentDescription = context.getString(R.string.clear_logs) }
            ) {
                TrashIcon(tint = Mono.Gray)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .background(Mono.Surface, RoundedCornerShape(3.dp))
                .border(1.dp, Mono.Line, RoundedCornerShape(3.dp))
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = context.getString(R.string.log_level_status),
                    color = Mono.Gray,
                    fontSize = MonoSize(10)
                )
                Text(
                    text = status.name,
                    color = Mono.White,
                    fontSize = MonoSize(12),
                    fontFamily = FontFamily.Monospace
                )
            }
            MonoSecondaryButton(
                text = context.getString(R.string.test_servers),
                onClick = { viewModel.testAll() }
            )
        }

        MonoDivider(Modifier.padding(horizontal = 16.dp))

        if (logs.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = context.getString(R.string.log_empty),
                    color = Mono.Gray,
                    fontSize = MonoSize(13)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                itemsIndexed(logs) { index, line ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (index % 2 == 0) Mono.Surface else Mono.Black)
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = (index + 1).toString().padStart(3, '0'),
                            modifier = Modifier.padding(end = 8.dp, top = 1.dp),
                            color = Mono.Gray,
                            fontSize = MonoSize(9),
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = line,
                            modifier = Modifier.weight(1f),
                            color = Mono.White,
                            fontSize = MonoSize(10),
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp
                        )
                    }
                }
            }
        }
    }
}
