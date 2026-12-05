package com.shivtej.owner.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/** Output size of a cropped photo (square). */
private const val CROP_OUT_PX = 1024

/**
 * Square crop for a product photo. The owner pinches to zoom and drags to move the photo inside the square frame,
 * then presses Save crop. The cropped square is saved in app storage and its path is given back to onSave.
 * Maths: base scale b = max(F/W, F/H) (cover the frame), shown scale s = b * zoom, offset (ox, oy) from the centre.
 * The visible part of the original starts at x0 = W/2 - (F/2 + ox)/s and has size F/s.
 */
@Composable
fun CropPhotoDialog(srcPath: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val frameDp = 300.dp
    val frame = with(density) { frameDp.toPx() }
    val bmp by produceState<Bitmap?>(null, srcPath) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(srcPath) }
    }
    var zoom by remember { mutableStateOf(1f) }
    var offX by remember { mutableStateOf(0f) }
    var offY by remember { mutableStateOf(0f) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Dialog(onDismissRequest = { if (!saving) onCancel() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text("Crop photo", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Pinch to zoom, drag to move. The square is what is saved.", fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                val b = bmp
                if (b == null) {
                    Box(Modifier.size(frameDp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    val w = b.width.toFloat()
                    val h = b.height.toFloat()
                    val base = max(frame / w, frame / h)
                    Box(
                        Modifier.size(frameDp).clip(RoundedCornerShape(8.dp))
                            .background(Color.Black)
                            .pointerInput(b) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    val nz = (zoom * gestureZoom).coerceIn(1f, 4f)
                                    val s = base * nz
                                    val limX = max(0f, (w * s - frame) / 2f)
                                    val limY = max(0f, (h * s - frame) / 2f)
                                    zoom = nz
                                    offX = (offX + pan.x).coerceIn(-limX, limX)
                                    offY = (offY + pan.y).coerceIn(-limY, limY)
                                }
                            }
                    ) {
                        Image(
                            bitmap = b.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(frameDp).graphicsLayer {
                                scaleX = zoom; scaleY = zoom
                                translationX = offX; translationY = offY
                            }
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onCancel, enabled = !saving, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(
                        enabled = bmp != null && !saving,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val src = bmp ?: return@Button
                            saving = true
                            val w = src.width.toFloat()
                            val h = src.height.toFloat()
                            val base = max(frame / w, frame / h)
                            val s = base * zoom
                            // the visible square of the original photo
                            val size = (frame / s).roundToInt().coerceAtMost(minOf(src.width, src.height)).coerceAtLeast(1)
                            val x0 = ((w / 2f - (frame / 2f + offX) / s)).roundToInt().coerceIn(0, src.width - size)
                            val y0 = ((h / 2f - (frame / 2f + offY) / s)).roundToInt().coerceIn(0, src.height - size)
                            scope.launch {
                                val path = withContext(Dispatchers.IO) {
                                    val part = Bitmap.createBitmap(src, x0, y0, size, size)
                                    val out = Bitmap.createScaledBitmap(part, CROP_OUT_PX, CROP_OUT_PX, true)
                                    val dir = File(ctx.filesDir, "images").apply { mkdirs() }
                                    val f = File(dir, "crop_" + UUID.randomUUID().toString() + ".jpg")
                                    FileOutputStream(f).use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                                    f.absolutePath
                                }
                                saving = false
                                onSave(path)
                            }
                        }
                    ) { Text(if (saving) "Saving…" else "Save crop") }
                }
            }
        }
    }
}
