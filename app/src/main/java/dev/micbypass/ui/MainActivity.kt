package dev.micbypass.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.micbypass.BuildConfig
import dev.micbypass.R

private enum class Page { MAIN, APPS, LOG, ABOUT }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MicBypassTheme {
                val p = LocalPalette.current
                var page by rememberSaveable { mutableStateOf(Page.MAIN) }
                // 每页的滚动位置、展开状态在切页后保留
                val pages = rememberSaveableStateHolder()
                val snackbar = remember { SnackbarHostState() }
                CompositionLocalProvider(LocalSnackbar provides snackbar) {
                    Scaffold(
                        containerColor = p.panel,
                        snackbarHost = {
                            SnackbarHost(snackbar) { data ->
                                Snackbar(data, containerColor = p.ink, contentColor = p.panel, shape = MaterialTheme.shapes.medium)
                            }
                        },
                    ) { padding ->
                        // 底部留给各页自己处理：内容可以滚到导航栏下面
                        val m = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())
                        AnimatedContent(
                            targetState = page,
                            transitionSpec = {
                                val forward = targetState.ordinal > initialState.ordinal
                                val sign = if (forward) 1 else -1
                                (slideInHorizontally(tween(Motion.MEDIUM, easing = Motion.EaseOut)) { it / 5 * sign } + fadeIn(tween(Motion.MEDIUM))) togetherWith
                                    (slideOutHorizontally(tween(Motion.MEDIUM, easing = Motion.EaseOut)) { -it / 5 * sign } + fadeOut(tween(Motion.SHORT)))
                            },
                            label = "page",
                        ) { target ->
                            pages.SaveableStateProvider(target.name) {
                                when (target) {
                                    Page.MAIN -> Column(m) {
                                        TopBar(onOpenLog = { page = Page.LOG }, onOpenAbout = { page = Page.ABOUT })
                                        MainScreen(
                                            onOpenApps = { page = Page.APPS },
                                            onOpenLog = { page = Page.LOG },
                                            onOpenAbout = { page = Page.ABOUT },
                                        )
                                    }
                                    Page.APPS -> AppsScreen(onBack = { page = Page.MAIN }, modifier = m)
                                    Page.LOG -> LogScreen(onBack = { page = Page.MAIN }, modifier = m)
                                    Page.ABOUT -> AboutScreen(onBack = { page = Page.MAIN }, modifier = m)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(onOpenLog: () -> Unit, onOpenAbout: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = p.ink)
        Text(
            "v${BuildConfig.VERSION_NAME}",
            Modifier.weight(1f).padding(start = 8.dp, top = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            color = p.muted,
        )
        IconButton(onClick = onOpenLog) {
            Icon(painterResource(R.drawable.ic_tab_list), contentDescription = stringResource(R.string.action_logs), tint = p.ink)
        }
        IconButton(onClick = onOpenAbout) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = stringResource(R.string.about_title), tint = p.ink)
        }
    }
}
