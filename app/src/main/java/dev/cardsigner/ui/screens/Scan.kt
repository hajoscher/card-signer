package dev.cardsigner.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import dev.cardsigner.R
import dev.cardsigner.i18n.L
import dev.cardsigner.ui.components.IconBtn
import dev.cardsigner.ui.components.PBtn
import dev.cardsigner.ui.components.PIcons
import dev.cardsigner.ui.theme.Type
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** S2: straight to the camera; it scans by itself. [onResult] gets every code read; the caller checks it. */
@Composable
fun ScanScreen(onResult: (String) -> Unit, onClose: () -> Unit, error: String? = null) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> granted = ok; denied = !ok }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torch by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Color(0xFF15181D))) {
        if (granted) CameraPreview(onResult, onCamera = { camera = it })

        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(PIcons.Back, L.s(R.string.common_close), onClose, tint = Color.White)
                Text(L.s(R.string.scan_title), style = Type.NavTitle.copy(color = Color.White), modifier = Modifier.padding(start = 4.dp))
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (granted) Corners(Modifier.size(232.dp).padding(bottom = 40.dp))
                else Text(
                    L.s(if (denied) R.string.scan_camera_denied else R.string.scan_camera_allow),
                    style = Type.Body.copy(color = Color.White, textAlign = TextAlign.Center),
                    modifier = Modifier.padding(24.dp),
                )
            }
            // The same two lines either way, so a refused code doesn't move anything.
            Text(error ?: L.s(R.string.scan_point), style = Type.BodyStrong.copy(color = if (error != null) Color(0xFFFFC9C4) else Color.White, fontSize = 16.sp, textAlign = TextAlign.Center), minLines = 2, modifier = Modifier.fillMaxWidth())
            Text(L.s(R.string.scan_by_itself), style = Type.Small.copy(color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth().padding(bottom = 22.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (denied) {
                    GlassButton(L.s(R.string.scan_phone_settings), Modifier.weight(1f)) {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    }
                } else {
                    GlassButton(L.s(if (torch) R.string.scan_light_off else R.string.scan_light), Modifier.weight(1f)) {
                        camera?.let { torch = !torch; it.cameraControl.enableTorch(torch) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassButton(text: String, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier) {
        PBtn(text, onClick, Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.14f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp)), kind = dev.cardsigner.ui.components.BtnKind.Text)
    }

@Composable
private fun Corners(modifier: Modifier) = Canvas(modifier) {
    val len = 34.dp.toPx()
    val w = 3.dp.toPx()
    val c = Color.White
    // Four L-shaped corners of the viewfinder
    listOf(Offset(0f, 0f) to Offset(1f, 1f), Offset(size.width, 0f) to Offset(-1f, 1f), Offset(0f, size.height) to Offset(1f, -1f), Offset(size.width, size.height) to Offset(-1f, -1f))
        .forEach { (o, d) ->
            drawLine(c, o, Offset(o.x + d.x * len, o.y), w, StrokeCap.Round)
            drawLine(c, o, Offset(o.x, o.y + d.y * len), w, StrokeCap.Round)
        }
}

@Composable
private fun CameraPreview(onResult: (String) -> Unit, onCamera: (Camera) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    // Each different code once: a refused one doesn't stop the scanning, nor repeat itself.
    val last = remember { AtomicReference<String?>(null) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }

    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            val reader = MultiFormatReader().apply {
                setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
            }
            analysis.setAnalyzer(executor) { image ->
                val text = decode(reader, image)
                image.close()
                if (text != null && last.getAndSet(text) != text) ContextCompat.getMainExecutor(context).execute { onResult(text) }
            }
            provider.unbindAll()
            onCamera(provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis))
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            runCatching { future.get().unbindAll() }
            executor.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

/** QR codes only need the brightness (Y) plane. */
private fun decode(reader: MultiFormatReader, image: ImageProxy): String? {
    val plane = image.planes[0]
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
    val source = PlanarYUVLuminanceSource(data, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
    return runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull().also { reader.reset() }
}
