package dev.micbypass.ui

import android.content.Context
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 应用图标与名称缓存：列表滚动回来、返回主页时不再重复解码。 */
object PackageIcons {
    private const val ICON_PX = 96
    private val icons = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val labels = LruCache<String, String>(512)

    fun cachedIcon(pkg: String): ImageBitmap? = icons.get(pkg)

    fun loadIcon(context: Context, pkg: String): ImageBitmap? = icons.get(pkg) ?: runCatching {
        context.packageManager.getApplicationIcon(pkg).toBitmap(ICON_PX, ICON_PX).asImageBitmap()
    }.getOrNull()?.also { icons.put(pkg, it) }

    /** 阻塞调用；找不到时返回包名。 */
    fun label(context: Context, pkg: String): String = labels.get(pkg) ?: runCatching {
        val pm = context.packageManager
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    }.getOrDefault(pkg).also { labels.put(pkg, it) }

    fun putLabel(pkg: String, label: String) {
        labels.put(pkg, label)
    }
}

@Composable
fun PackageIcon(packageName: String, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val cached = remember(packageName) { PackageIcons.cachedIcon(packageName) }
    // produceState 换 key 时会保留旧值，所以每次都先按当前包名重置
    val icon by produceState(cached, packageName) {
        value = PackageIcons.cachedIcon(packageName)
        if (value == null) value = withContext(Dispatchers.IO) { PackageIcons.loadIcon(context, packageName) }
    }
    // 缓存命中时直接显示，首次解码完成后淡入
    val alpha by animateFloatAsState(if (icon != null) 1f else 0f, tween(if (cached != null) 0 else Motion.MEDIUM), label = "icon")
    val bitmap = icon
    if (bitmap != null) {
        Image(bitmap, contentDescription = null, modifier = modifier.size(size).alpha(alpha))
    } else {
        Box(modifier.size(size).background(LocalPalette.current.surface, RoundedCornerShape(size / 4)))
    }
}

val IconSizeSmall = 26.dp
