package com.github.avbox.osc.ui.page

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.github.avbox.osc.R
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.cameraAllowed() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
internal fun TvQrScanner(onCode: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val onResult by rememberUpdatedState(onCode)
    var authorized by remember { mutableStateOf(context.cameraAllowed()) }
    var prompted by rememberSaveable { mutableStateOf(false) }
    var cameraFailed by remember { mutableStateOf(false) }
    var importedError by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    fun deliver(code: String) {
        if (finished) return
        finished = true
        onResult(code)
    }
    fun dismiss() {
        finished = true
        onDismiss()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { authorized = it }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            reading = false
        } else {
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) { readTvImage(context, uri) }
                    if (result == null) importedError = true else deliver(result)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    importedError = true
                } finally {
                    reading = false
                }
            }
        }
    }
    LifecycleResumeEffect(context) {
        authorized = context.cameraAllowed()
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        if (!authorized && !prompted) {
            prompted = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    Dialog(
        onDismissRequest = ::dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tv_qr_title), Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = ::dismiss) { Text(stringResource(R.string.common_cancel), color = Color.White) }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                when {
                    reading || finished -> CircularProgressIndicator(color = Color.White)
                    !authorized -> OutlinedButton(onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        try {
                            context.startActivity(intent)
                        } catch (_: ActivityNotFoundException) {
                            permission.launch(Manifest.permission.CAMERA)
                        }
                    }) { Text(stringResource(R.string.tv_qr_permission), color = Color.White) }
                    cameraFailed -> OutlinedButton(onClick = { cameraFailed = false }) {
                        Text(stringResource(R.string.common_retry), color = Color.White)
                    }
                    else -> {
                        val shape = RoundedCornerShape(24.dp)
                        val frame = Modifier.sizeIn(maxWidth = 440.dp, maxHeight = 440.dp).aspectRatio(1f)
                            .clip(shape).border(2.dp, Color.White.copy(alpha = .75f), shape)
                        TvCameraPreview(frame, { if (!reading) deliver(it) }, { cameraFailed = true })
                    }
                }
            }
            val hint = when {
                importedError -> R.string.tv_qr_invalid
                !authorized -> R.string.tv_qr_denied
                cameraFailed -> R.string.tv_qr_unavailable
                else -> R.string.tv_qr_hint
            }
            Text(stringResource(hint), Modifier.padding(vertical = 16.dp), color = Color.White, textAlign = TextAlign.Center)
            Button(
                onClick = {
                    importedError = false
                    reading = true
                    try {
                        gallery.launch(arrayOf("image/*"))
                    } catch (_: ActivityNotFoundException) {
                        reading = false
                        importedError = true
                    }
                },
                enabled = !reading && !finished, modifier = Modifier.padding(bottom = 16.dp),
            ) { Text(stringResource(R.string.tv_qr_import)) }
        }
    }
}

internal fun decodeTvSyncQr(source: LuminanceSource): String? {
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    val text = try {
        QRCodeReader().decode(bitmap, mapOf(DecodeHintType.TRY_HARDER to true)).text
    } catch (_: ReaderException) {
        return null
    }
    return text?.takeIf { (it.startsWith("cattv://sync/v1/") && it.length > "cattv://sync/v1/".length) ||
        (it.startsWith("cattv://sync/v2/") && runCatching { com.github.avbox.osc.sync.LanPair.parse(it) }.isSuccess) }
}

private fun readTvImage(context: Context, uri: Uri): String? {
    if (uri.scheme != "content") return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    fun read() = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    read()
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 2048) options.inSampleSize *= 2
    val bitmap = read() ?: return null
    val width = bitmap.width
    val height = bitmap.height
    val pixels = try {
        if (width > 2048 || height > 2048) return null
        IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
    } finally {
        bitmap.recycle()
    }
    return decodeTvSyncQr(RGBLuminanceSource(width, height, pixels))
}

@Composable
private fun TvCameraPreview(modifier: Modifier, onRead: (String) -> Unit, unavailable: () -> Unit) {
    val context = LocalContext.current
    val view = remember(context) { TextureView(context) }
    val result by rememberUpdatedState(onRead)
    val failure by rememberUpdatedState(unavailable)
    AndroidView(factory = { view }, modifier = modifier)
    LifecycleResumeEffect(view) {
        val camera = TvCamera(view, { result(it) }, { failure() })
        camera.start()
        onPauseOrDispose { camera.close() }
    }
}

private class TvCamera(
    private val preview: TextureView,
    private val onRead: (String) -> Unit,
    private val unavailable: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private val worker = HandlerThread("TvQrDecode").apply { start() }
    private val decoder = Handler(worker.looper)
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var surface: Surface? = null
    private var reader: ImageReader? = null
    private var closed = false

    fun start() {
        preview.surfaceTextureListener = this
        if (preview.isAvailable) preview.surfaceTexture?.let { open(it) }
    }

    fun close() {
        if (closed) return
        closed = true
        preview.surfaceTextureListener = null
        session?.close()
        camera?.close()
        surface?.release()
        reader?.setOnImageAvailableListener(null, null)
        decoder.post { reader?.close() }
        worker.quitSafely()
    }

    private fun fail() {
        if (closed) return
        close()
        unavailable()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = open(texture)
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        fail()
        return true
    }

    private fun open(texture: SurfaceTexture) {
        try {
            val context = preview.context
            val manager = context.getSystemService(CameraManager::class.java) ?: return fail()
            val ids = manager.cameraIdList
            val id = ids.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.firstOrNull() ?: return fail()
            val info = manager.getCameraCharacteristics(id)
            val sizes = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fail()
            val outputs = sizes.getOutputSizes(ImageFormat.YUV_420_888)?.toSet() ?: return fail()
            val size = sizes.getOutputSizes(SurfaceTexture::class.java)
                ?.filter { it in outputs && it.width <= 1920 && it.height <= 1080 }
                ?.minByOrNull { kotlin.math.abs(it.width * it.height - 1280 * 720) } ?: return fail()
            texture.setDefaultBufferSize(size.width, size.height)
            val side = minOf(size.width, size.height)
            val horizontal = (info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0) % 180 == 0
            val sx = (if (horizontal) size.width else size.height).toFloat() / side
            val sy = (if (horizontal) size.height else size.width).toFloat() / side
            val cx = preview.width / 2f
            val cy = preview.height / 2f
            preview.setTransform(Matrix().apply {
                setScale(sx, sy, cx, cy)
                postRotate(-90f * (preview.display?.rotation ?: 0), cx, cy)
            })
            val output = Surface(texture).also { surface = it }
            val frames = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).also { reader = it }
            listen(frames, side)
            val focus = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                ?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true
            if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return fail()
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (closed) return device.close()
                    camera = device
                    configure(device, listOf(output, frames.surface), focus)
                }
                override fun onDisconnected(device: CameraDevice) { device.close(); fail() }
                override fun onError(device: CameraDevice, error: Int) { device.close(); fail() }
            }, main)
        } catch (_: Exception) {
            fail()
        }
    }

    private fun configure(device: CameraDevice, targets: List<Surface>, focus: Boolean) {
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                for (target in targets) addTarget(target)
                if (focus) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }.build()
            device.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(active: CameraCaptureSession) {
                    if (closed) return active.close()
                    session = active
                    try {
                        active.setRepeatingRequest(request, null, main)
                    } catch (_: Exception) {
                        fail()
                    }
                }
                override fun onConfigureFailed(active: CameraCaptureSession) { active.close(); fail() }
            }, main)
        } catch (_: Exception) {
            fail()
        }
    }

    private fun listen(frames: ImageReader, side: Int) {
        val square = ByteArray(side * side)
        var next = 0L
        frames.setOnImageAvailableListener({ source ->
            try {
                source.acquireLatestImage()?.use { image ->
                    val now = SystemClock.elapsedRealtime()
                    if (now < next) return@use
                    next = now + 240
                    val plane = image.planes.first()
                    val buffer = plane.buffer
                    val start = buffer.position() + (image.height - side) / 2 * plane.rowStride + (image.width - side) / 2
                    for (y in 0 until side) {
                        buffer.position(start + y * plane.rowStride)
                        buffer.get(square, y * side, side)
                    }
                    val code = decodeTvSyncQr(PlanarYUVLuminanceSource(square, side, side, 0, 0, side, side, false))
                    if (code != null) main.post { if (!closed) { close(); onRead(code) } }
                }
            } catch (_: RuntimeException) {
                main.post { fail() }
            }
        }, decoder)
    }
}
