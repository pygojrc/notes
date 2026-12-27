package dev.islan.notes.editor

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private fun readImage(file: File): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        val edge = maxOf(info.size.width, info.size.height)
        if (edge > 1600) decoder.setTargetSampleSize((edge + 1599) / 1600)
    }

@Composable
internal fun Picture(hash: String, imageFile: (String) -> File, edit: (() -> Unit)? = null, remove: () -> Unit) {
    var bitmap by remember(hash) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(hash) { mutableStateOf(true) }
    var preview by remember { mutableStateOf(false) }
    LaunchedEffect(hash) {
        bitmap = withContext(Dispatchers.IO) {
            try {
                readImage(imageFile(hash))
            } catch (_: Exception) {
                null
            }
        }
        loading = false
    }
    val image = bitmap?.asImageBitmap()
    Box(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(18.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (image != null) {
            Image(
                image,
                if (edit != null) "编辑涂鸦" else "笔记图片",
                Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 360.dp).clickable { if (edit != null) edit() else preview = true },
                contentScale = ContentScale.Fit
            )
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Box(Modifier.fillMaxWidth().height(if (loading) 360.dp else 96.dp), contentAlignment = Alignment.Center) {
                    if (loading) CircularProgressIndicator(Modifier.size(24.dp))
                    else Text("图片缺失或无法读取")
                }
            }
        }
        if (edit != null) TextButton(edit, Modifier.align(Alignment.BottomStart),
            colors = ButtonDefaults.textButtonColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .92f))) {
            Text("继续涂鸦")
        }
        DismissPicture(if (edit != null) "移除涂鸦" else "移除图片", Modifier.align(Alignment.TopEnd), remove)
    }
    if (preview && image != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { preview = false }
        Dialog({ preview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            Surface(color = Color.Black) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Image(
                        image, "查看图片",
                        Modifier.fillMaxSize().pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 4f)
                                val dx = size.width * (scale - 1) / 2
                                val dy = size.height * (scale - 1) / 2
                                offset = Offset(
                                    (offset.x + pan.x).coerceIn(-dx, dx),
                                    (offset.y + pan.y).coerceIn(-dy, dy)
                                )
                            }
                        }.graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                    )
                    DismissPicture("关闭图片", Modifier.align(Alignment.TopEnd)) { preview = false }
                }
            }
        }
    }
}

@Composable
private fun DismissPicture(description: String, modifier: Modifier, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = modifier.padding(4.dp),
        shape = CircleShape,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.Black.copy(alpha = .5f), contentColor = Color.White
        )
    ) {
        Icon(Icons.Default.Close, description, Modifier.size(18.dp))
    }
}
