// SPDX-License-Identifier: AGPL-3.0-or-later
// About page layout adapted from HyperChanger.
package btm.m.auraplayer.ui

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import btm.m.auraplayer.BuildConfig
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
private fun aboutCardColors(): CardColors {
    val surfaceContainer = MiuixTheme.colorScheme.surfaceContainer
    if (!LocalAdvancedMaterialEnabled.current) {
        return CardDefaults.defaultColors(color = surfaceContainer)
    }
    return CardDefaults.defaultColors(
        color = surfaceContainer.copy(alpha = if (MiuixTheme.colorScheme.surface.luminance() < .5f) .60f else .65f),
    )
}

private fun systemProperty(name: String): String = runCatching {
    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as String
}.getOrDefault("")

@Composable
private fun DeviceInfoItem(title: String, summary: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MiuixTheme.textStyles.body1)
        Text(summary, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
fun AboutPage(
    padding: PaddingValues,
    open: (String) -> Unit,
    onEnterOobe: () -> Unit = {},
) {
    val context = LocalContext.current
    val unavailable = tr("not_detected", "未检测到")
    val marketName = remember { systemProperty("ro.product.marketname").ifBlank { Build.MODEL.ifBlank { unavailable } } }
    val systemVersion = remember { systemProperty("ro.mi.os.version.incremental").removePrefix("OS").ifBlank { unavailable } }
    var taps by remember { mutableIntStateOf(0) }
    var confetti by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { AboutAdvancedMaterialHeader { taps++; if (taps >= 5) { taps = 0; confetti++ } } }
            item {
                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, colors = aboutCardColors()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        DeviceInfoItem(marketName, tr("device_model", "设备型号"))
                        DeviceInfoItem("${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})", tr("android_version", "Android 版本"))
                        DeviceInfoItem(systemVersion, tr("hyperos_version", "HyperOS 版本"))
                        DeviceInfoItem("Android 13+", tr("supported_version", "OhMyMusic 适配版本"))
                    }
                }
            }
            item {
                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, colors = aboutCardColors()) {
                    Preference(tr("license", "LICENSE"), "AGPL-3.0-or-later") { open("license") }
                    Preference(tr("github_repository", "GitHub Repository"), "mmdd211/OhMyMusic") {
                        openUrl(context, "https://github.com/mmdd211/OhMyMusic")
                    }
                }
            }
            item {
                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, colors = aboutCardColors()) {
                    Preference(tr("user_agreement", "用户协议")) { open("agreement") }
                    Preference(tr("disclaimer", "免责声明")) { open("disclaimer") }
                    Preference(tr("privacy", "隐私政策")) { open("privacy") }
                    Preference(tr("open_source", "开源代码声明")) { open("opensource") }
                    Preference(tr("enter_oobe", "进入 OOBE")) { onEnterOobe() }
                }
            }
        }
        if (confetti > 0) CompletionConfetti(confetti, Modifier.fillMaxSize(), pieceCount = 200, restingCountRange = 3..7, durationMillis = 7000)
    }
}

@Composable
private fun AboutAdvancedMaterialHeader(onVersionClick: () -> Unit) {
    val density = LocalDensity.current
    val dark = MiuixTheme.colorScheme.surface.luminance() < .5f
    val versionColor = MiuixTheme.colorScheme.onSurface.copy(alpha = .78f).toArgb()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
        val width = (maxWidth - 18.dp).coerceAtMost(380.dp)
        val logoSize = width * (.94f / 3.91f) * 2.78f * .8f * .95f
        AndroidView(factory = { HyperCeilerBrandView(it) }, update = { view ->
            view.configure(
                with(density) { logoSize.roundToPx() },
                "${BuildConfig.VERSION_NAME}-${BuildConfig.BUILD_DATE}",
                versionColor,
                dark,
                onVersionClick,
            )
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 250.dp))
    }
}

fun legalTitle(page: String): String = when (page) {
    "license" -> tr("license", "LICENSE")
    "agreement" -> tr("user_agreement", "用户协议")
    "privacy" -> tr("privacy", "隐私政策")
    "disclaimer" -> tr("disclaimer", "免责声明")
    else -> tr("open_source", "开源代码声明")
}

@Composable
fun LegalPage(page: String, padding: PaddingValues) {
    val context = LocalContext.current
    val lang = when (I18n.language) {
        "en" -> "en"
        "ja" -> "ja"
        else -> "zh"
    }
    if (page in setOf("agreement", "disclaimer", "privacy")) {
        val assetName = when (page) {
            "agreement" -> "user_agreement.txt"
            "disclaimer" -> "disclaimer.txt"
            else -> "privacy.txt"
        }
        val content = remember(assetName, lang) {
            runCatching {
                context.assets.open("legal/$lang/$assetName").bufferedReader().use { it.readText() }
            }.getOrElse {
                context.assets.open("legal/zh/$assetName").bufferedReader().use { it.readText() }
            }
        }
        LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            legalDocumentItems(content)
        }
        return
    }
    val text = when (page) {
        "license" -> remember { context.assets.open("licenses/AGPL-3.0-or-later.txt").bufferedReader().use { it.readText() } }
        else -> remember { context.assets.open("NOTICE").bufferedReader().use { it.readText() } + "\n\n" +
            context.assets.open("licenses/HyperMusicCover-NOTICE.txt").bufferedReader().use { it.readText() } }
    }
    LazyColumn(pageContentModifier(), contentPadding = padding) {
        item { LegalReadingCard { Text(text, style = MiuixTheme.textStyles.body2) } }
    }
}
