package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference

/** About → Privacy notice. This build has no network code, so there is nothing to collect or send. */
@Composable
fun PrivacyPage() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp)) {
            Text(tr("此版本永不联网：没有网络权限，不检查更新、不统计、不下载。模型和组件请用「导入」从本地文件添加。"), fontSize = 14.sp, lineHeight = 22.sp,
                modifier = Modifier.padding(16.dp))
        }
        Text(tr("变声、录音与模型推理都在本机完成，录音和模型不会上传。"), fontSize = 12.sp, color = Dim,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
    }
}

/** About → Report a problem: there is no in-app upload; the issue tracker opens in the browser, logs are exported from Settings → Logs. */
@Composable
fun FeedbackPage() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        SmallTitle(tr("反馈渠道"))
        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            ArrowPreference(title = tr("提交问题"), summary = tr("GitHub Issues，附上日志更快定位"), onClick = { openUrl(ctx, AboutLinks.ISSUES) })
        }
    }
}
