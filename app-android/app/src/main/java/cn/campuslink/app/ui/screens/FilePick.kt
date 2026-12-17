package cn.campuslink.app.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 读取用户选中的文件。
 *
 * 抽成公共函数是因为课表导入与证件上传都要用，而且两处的约束是一样的：
 *  - **有大小上限**（与服务端一致，避免白传一遍再被拒）；
 *  - 读失败返回 null 而不是抛异常 —— 调用方要能给出"换个文件试试"
 *    这种可操作的提示，而不是一个堆栈。
 *
 * 返回 `(文件名, 字节)`；字节为 null 表示读取失败或超限。
 *
 * ## 为什么是 suspend 且固定在 IO 线程
 *
 * 读 5MB 的文件要几百毫秒，而 `OpenDocument` 的回调就在主线程上。
 * 在回调里直接 `readBytes()` 会让导入页整个冻住（转圈不动、点不动返回），
 * 用户以为 App 卡死。调用方只需 `rememberCoroutineScope().launch { }`。
 */
suspend fun readPickedFile(
    context: Context,
    uri: Uri,
    fallbackName: String,
    maxBytes: Long = 5L * 1024 * 1024,
): Pair<String, ByteArray?> = withContext(Dispatchers.IO) {
    val name = queryDisplayName(context, uri) ?: fallbackName
    try {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        when {
            bytes == null -> name to null
            bytes.size > maxBytes -> name to null
            else -> name to bytes
        }
    } catch (_: Exception) {
        name to null
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    } catch (_: Exception) {
        null
    }
}
