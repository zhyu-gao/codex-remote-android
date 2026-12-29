package com.codex.remote.ui.components

import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * 移动端语音听写：返回一个启动函数，调用后弹出系统语音识别界面，识别结果通过 onResult 回传。
 */
@Composable
fun rememberVoiceInput(lang: String = "zh-CN", onResult: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        if (text.isNotBlank()) onResult(text)
    }
    return remember(context, launcher, lang) {
        {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                Toast.makeText(context, "当前设备不支持语音识别", Toast.LENGTH_SHORT).show()
            } else {
                try {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        if (lang.isNotBlank()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "请说出要发送的内容")
                    }
                    launcher.launch(intent)
                } catch (e: Exception) {
                    Toast.makeText(context, "无法启动语音识别：${e.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
