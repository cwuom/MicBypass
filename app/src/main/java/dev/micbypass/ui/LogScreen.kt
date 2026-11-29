package dev.micbypass.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.micbypass.R
import dev.micbypass.app
import dev.micbypass.core.LogLine
import dev.micbypass.data.Runtime
import dev.micbypass.system.Diagnostics
import dev.micbypass.system.EventLog
import dev.micbypass.system.HookClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val p = LocalPalette.current
    val snackbar = LocalSnackbar.current
    val lines by EventLog.lines.collectAsStateWithLifecycle()
    // 报告可能有几十 KB，不放进 saved state，避免超出 Binder 事务上限
    var report by remember { mutableStateOf<String?>(null) }
    var collecting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun toast(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }

    val copied = stringResource(R.string.log_copied)

    // 有诊断报告时导出报告（已含事件），否则导出事件日志
    fun exportText() = report ?: EventLog.text()

    Column(modifier.fillMaxSize()) {
        PageHeader(stringResource(R.string.action_logs), onBack)
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottom + 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Reveal(0) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(stringResource(if (collecting) R.string.log_generating else R.string.log_generate), !collecting) {
                            collecting = true
                            scope.launch {
                                // 先向 hook 取一次最新状态，报告里的调用追踪才是实时的
                                val hook = HookClient.sync(context, context.app.store.config.value)
                                Runtime.status.update { it.copy(hook = hook) }
                                report = withContext(Dispatchers.IO) { Diagnostics.collect(context) }
                                collecting = false
                            }
                        }
                        SecondaryButton(stringResource(R.string.log_copy)) {
                            copy(context, exportText())
                            // Android 13+ 系统会自己弹出“已复制”
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast(copied)
                        }
                        SecondaryButton(stringResource(R.string.log_share)) { share(context, exportText()) }
                        SecondaryButton(stringResource(R.string.log_save)) {
                            scope.launch { toast(save(context, exportText())) }
                        }
                    }
                }
            }
            item {
                Reveal(1) { Hint(stringResource(R.string.log_hint), Modifier.padding(horizontal = 4.dp)) }
            }
            item {
                AnimatedVisibility(report != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Panel {
                        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.log_report), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = p.ink)
                                TextButton(onClick = { report = null }) { Text(stringResource(R.string.log_collapse)) }
                            }
                            SelectionContainer {
                                Text(
                                    report.orEmpty(),
                                    Modifier.padding(end = 8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.ink,
                                )
                            }
                        }
                    }
                }
            }
            item {
                Reveal(2) {
                    SectionLabel(stringResource(R.string.log_events)) {
                        TextButton(onClick = EventLog::clear, enabled = lines.isNotEmpty()) { Text(stringResource(R.string.action_clear)) }
                    }
                }
            }
            item {
                Reveal(3) {
                    if (lines.isEmpty()) {
                        Hint(stringResource(R.string.log_empty), Modifier.padding(horizontal = 6.dp))
                    } else {
                        Panel { EventLines(lines) }
                    }
                }
            }
        }
    }
}

/** 全部事件拼成一段带颜色的文字：只有一个 Text，几百行也便宜，并且可以跨行选择。 */
@Composable
private fun EventLines(lines: List<LogLine>) {
    val p = LocalPalette.current
    val text = remember(lines, p) {
        buildAnnotatedString {
            lines.forEachIndexed { i, line ->
                if (i > 0) append('\n')
                withStyle(SpanStyle(color = p.muted)) { append(line.time) }
                append("  ")
                val color = when {
                    line.message.startsWith("✗") || line.message.startsWith("⚠") -> p.cut
                    else -> p.ink
                }
                withStyle(SpanStyle(color = color)) { append(line.message) }
                if (line.count > 1) withStyle(SpanStyle(color = p.muted)) { append("  ×${line.count}") }
            }
        }
    }
    SelectionContainer {
        Text(
            text,
            Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MicBypass", text))
}

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.log_share_subject))
        .putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.log_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** API 29+ 通过 MediaStore 写入“下载”目录，无需存储权限。@return 给用户的提示 */
private suspend fun save(context: Context, text: String): String {
    val name = "micbypass-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".txt"
    val ok = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            // 写完之前对其他应用不可见；失败时删掉，不留空文件或半截文件
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return@withContext false
        runCatching {
            requireNotNull(resolver.openOutputStream(uri)).use { it.write(text.toByteArray()) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        }.onFailure { runCatching { resolver.delete(uri, null, null) } }.isSuccess
    }
    return if (ok) context.getString(R.string.log_saved, name) else context.getString(R.string.log_save_failed)
}
