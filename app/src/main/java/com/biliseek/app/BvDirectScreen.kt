package com.biliseek.app

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.biliseek.core.network.SearchIntent
import com.biliseek.core.network.parseVideoSearchIntent

/**
 * 极简首页：只接受 BV / av / B 站视频链接，识别后直接交给播放器。
 * 不提供关键词搜索、首页榜单或推荐入口。
 */
@Composable
fun BvDirectScreen(onPlay: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    val submit = {
        val raw = text.trim()
        val parsed = parseVideoSearchIntent(raw)
        if (parsed is SearchIntent.Video || parsed is SearchIntent.VideoAid || parsed is SearchIntent.ShortLink) {
            error = null
            onPlay(raw)
        } else {
            error = "只支持 BV 号、av 号或 B 站视频链接"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("BiliSeek 直达", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "粘贴 BV 号或视频链接，直接播放",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))

        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                error = null
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("BV 号 / av 号 / b23.tv 链接") },
            placeholder = { Text("例如 BV1xxxxxxxxx") },
        )

        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = error.orEmpty(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val pasted = clipboard?.primaryClip
                        ?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)
                        ?.coerceToText(context)
                        ?.toString()
                        ?.trim()
                        .orEmpty()
                    if (pasted.isNotEmpty()) {
                        text = pasted
                        error = null
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Text("粘贴")
            }
            Button(
                onClick = { submit() },
                modifier = Modifier.weight(1f),
            ) {
                Text("播放")
            }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            "只保留 BV 直达和播放器；扫码登录在「设置」里",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
