package dev.micbypass.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.micbypass.BuildConfig
import dev.micbypass.R
import kotlinx.coroutines.launch

/** 项目地址；应用本身不联网，链接交给浏览器打开。 */
object Links {
    const val REPO = "https://github.com/cwuom/MicBypass"
    const val ISSUES = "$REPO/issues"
    const val LICENSE = "$REPO/blob/main/LICENSE"
}

/** 打包进应用的第三方组件及其协议 */
private val NOTICES = listOf(
    Triple("AndroidX · Jetpack Compose", "Apache-2.0", "https://developer.android.com/jetpack/androidx"),
    Triple("Kotlin · kotlinx.coroutines", "Apache-2.0", "https://github.com/Kotlin/kotlinx.coroutines"),
    Triple("AndroidHiddenApiBypass", "Apache-2.0", "https://github.com/LSPosed/AndroidHiddenApiBypass"),
    Triple("Barlow Semi Condensed", "OFL-1.1", "https://github.com/jpt/barlow"),
)

@Composable
fun AboutScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val p = LocalPalette.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val noBrowser = stringResource(R.string.about_open_failed)
    fun open(url: String) {
        if (!openUrl(context, url)) scope.launch { snackbar.showSnackbar(noBrowser) }
    }

    Column(modifier.fillMaxSize()) {
        PageHeader(stringResource(R.string.about_title), onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Reveal(0) {
                Panel {
                    Row(
                        Modifier
                            .padding(6.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(p.display)
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(p.displayLine.copy(alpha = 0.6f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(88.dp))
                        }
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, color = p.displayInk)
                            Text(
                                stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                                style = MaterialTheme.typography.labelMedium,
                                color = p.displaySignal,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.about_tagline), style = MaterialTheme.typography.bodySmall, color = p.displayMuted)
                        }
                    }
                }
            }

            Reveal(1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(stringResource(R.string.about_project))
                    Panel {
                        NavRow(stringResource(R.string.about_source), Links.REPO.removePrefix("https://"), { open(Links.REPO) }, trailing = { ExternalMark() })
                        PanelDivider()
                        NavRow(stringResource(R.string.about_issues), null, { open(Links.ISSUES) }, trailing = { ExternalMark() })
                        PanelDivider()
                        NavRow(stringResource(R.string.about_license), "MIT", { open(Links.LICENSE) }, trailing = { ExternalMark() })
                    }
                }
            }

            Reveal(2) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(stringResource(R.string.about_notices))
                    Panel {
                        NOTICES.forEachIndexed { i, (name, license, url) ->
                            if (i > 0) PanelDivider()
                            NavRow(name, license, { open(url) }, trailing = { ExternalMark() })
                        }
                    }
                }
            }

            Reveal(3) {
                Hint(stringResource(R.string.about_offline), Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}

@Composable
private fun ExternalMark() {
    Glyph(R.drawable.ic_open_in_new, Modifier.size(18.dp), tint = LocalPalette.current.muted)
}

/** @return 是否有应用接手了这个链接 */
private fun openUrl(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}
