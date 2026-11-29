package dev.micbypass.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.micbypass.R
import dev.micbypass.app
import dev.micbypass.core.HookPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AppEntry(val packageName: String, val label: String)

@Composable
fun AppsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val store = context.app.store
    val config by store.config.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val apps by produceState<List<AppEntry>?>(null) { value = withContext(Dispatchers.IO) { launcherApps(context) } }
    val p = LocalPalette.current

    // 打开页面时的选择顺序固定下来，勾选时不跳行；离开再进来才重新把已选的排到前面
    val initialSelection = remember { config.targetApps }

    Column(modifier.fillMaxSize()) {
        PageHeader(stringResource(R.string.apps_title), onBack) {
            StatusPill(
                pluralStringResource(R.plurals.apps_selected, config.targetApps.size, config.targetApps.size),
                if (config.targetApps.isEmpty()) Tone.OFF else Tone.GOOD,
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.apps_search)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, tint = p.muted) },
            trailingIcon = {
                AnimatedVisibility(query.isNotEmpty(), enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_clear), tint = p.muted)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = p.signal,
                unfocusedBorderColor = p.line,
                focusedContainerColor = p.raised,
                unfocusedContainerColor = p.raised,
                cursorColor = p.ink,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        )
        Hint(stringResource(R.string.apps_no_inject), Modifier.padding(horizontal = 22.dp, vertical = 6.dp))

        val list = apps
        AnimatedVisibility(list == null, enter = fadeIn(), exit = fadeOut()) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                color = p.signal,
                trackColor = p.line,
            )
        }
        if (list == null) return@Column
        val filtered = remember(list, query) {
            list.filter { query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true) }
                .sortedWith(compareByDescending<AppEntry> { it.packageName in initialSelection }.thenBy { it.label.lowercase() })
        }
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Hint(stringResource(R.string.apps_empty))
            }
            return@Column
        }
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = bottom + 16.dp),
        ) {
            items(filtered, key = { it.packageName }) { entry ->
                AppRow(
                    entry = entry,
                    checked = entry.packageName in config.targetApps,
                    modifier = Modifier.animateItem(),
                ) { on ->
                    store.update { c -> c.copy(targetApps = if (on) c.targetApps + entry.packageName else c.targetApps - entry.packageName) }
                }
            }
        }
    }
}

@Composable
private fun AppRow(entry: AppEntry, checked: Boolean, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val bg by animateColorAsState(if (checked) p.signal.copy(alpha = 0.12f) else p.signal.copy(alpha = 0f), tween(Motion.MEDIUM), label = "rowBg")
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .background(bg, RoundedCornerShape(14.dp))
            .toggleable(checked, role = Role.Checkbox) { on ->
                haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                onToggle(on)
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PackageIcon(entry.packageName, 40.dp)
        Column(Modifier.weight(1f)) {
            Text(entry.label, style = MaterialTheme.typography.bodyLarge, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.packageName, style = MaterialTheme.typography.bodySmall, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.size(24.dp),
            colors = CheckboxDefaults.colors(checkedColor = p.signal, checkmarkColor = p.onSignal, uncheckedColor = p.muted),
        )
    }
}

private fun launcherApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val infos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION") // API 33 以下没有 ResolveInfoFlags 重载
        pm.queryIntentActivities(intent, 0)
    }
    return infos
        .asSequence()
        .map { it.activityInfo.packageName to it }
        .filter { it.first != context.packageName }
        // 共享系统 uid 的应用（如设置）无法与电话服务区分，hook 不会接管，不提供选择
        .filter { HookPolicy.appId(it.second.activityInfo.applicationInfo.uid) >= HookPolicy.FIRST_APPLICATION_UID }
        .distinctBy { it.first }
        .map { (pkg, info) -> AppEntry(pkg, info.loadLabel(pm).toString()).also { PackageIcons.putLabel(pkg, it.label) } }
        .toList()
}
