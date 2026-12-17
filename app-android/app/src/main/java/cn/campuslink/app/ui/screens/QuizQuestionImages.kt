package cn.campuslink.app.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.Tok

/**
 * 题目配图。图片以 data URL 存在题目 JSON 中，解码失败时整张跳过，
 * 避免一张坏图让整道题打不开。
 */
@Composable
fun QuizQuestionImages(
    images: List<String>,
    modifier: Modifier = Modifier,
) {
    val bitmaps = remember(images) {
        images.mapNotNull { data ->
            runCatching {
                val payload = if (data.startsWith("data:image/")) {
                    data.substringAfter(',', "")
                } else {
                    data
                }
                val bytes = Base64.decode(payload, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }
    if (bitmaps.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Tok.Space.xs)) {
        bitmaps.forEach { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "题目配图",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .clip(Tok.Radii.mdShape)
                    .background(AppColor.inset(), Tok.Radii.mdShape),
            )
        }
    }
}
