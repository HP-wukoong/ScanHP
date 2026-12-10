package vn.hp.scanhp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.CvType
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Máy quét: dò viền theo thời gian thực, tự chụp khi khung ổn định.
 * Chụp liên tục (không chờ xử lý), ảnh được nắn phẳng + lọc ở luồng nền.
 */
class ScanActivity : AppCompatActivity() {
    companion object {
        const val X_TYPE = "type"
        const val X_DOC = "doc"
        const val STABLE_FRAMES = 7
    }

    private lateinit var type: String
    private var doc: Doc? = null
    private var createdHere = false
    private lateinit var preview: PreviewView
    private lateinit var overlay: ScanOverlay
    private lateinit var titleTv: TextView
    private lateinit var hintTv: TextView
    private lateinit var doneTv: TextView
    private lateinit var busy: Busy
    private var capture: ImageCapture? = null
    private var shutterRef: View? = null
    private var camera: Camera? = null
    private var torch = false
    private var capturing = false
    private var step = 0
    private var added = 0
    private var baseCount = 0
    private var pending = 0
    private var finishRequested = false
    private var lastQuad: FloatArray? = null
    private var stable = 0
    private var lastAnalysis = 0L
    private var cooldownUntil = 0L
    private val analysisExec = Executors.newSingleThreadExecutor()
    private val procExec = Executors.newSingleThreadExecutor()

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera() else toast("Cần quyền camera để quét. Có thể nhập ảnh từ thư viện.")
    }
    private val pickLauncher = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (!uris.isNullOrEmpty()) for (u in uris) enqueue { toRaw(u) }
    }
    private val cropLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        capturing = false
        if (finishRequested && pending == 0) finishOk()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        busy = Busy(this)
        val existing = Store.load(intent.getStringExtra(X_DOC))
        doc = existing
        type = existing?.type ?: (intent.getStringExtra(X_TYPE) ?: Store.TYPE_DOC)
        step = existing?.pages?.size ?: 0
        baseCount = step
        buildUi()
        onBackPressedDispatcher.addCallback(this) { done() }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            startCamera() else permLauncher.launch(Manifest.permission.CAMERA)
        updateTexts()
    }

    private fun chip(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 15f
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply { setColor(0x66000000); cornerRadius = dp(20).toFloat() }
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_UP) {
                    val c = camera
                    if (c != null) {
                        val pt = meteringPointFactory.createPoint(e.x, e.y)
                        c.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(pt).build())
                    }
                    v.performClick()
                }
                true
            }
        }
        overlay = ScanOverlay(this).apply { card = type == Store.TYPE_CARD }
        root.addView(preview, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))

        val top = hbox()
        top.setPadding(dp(12), dp(10), dp(12), dp(10))
        top.addView(chip("✕") { done() })
        titleTv = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        top.addView(titleTv, lp(0, WRAP, 1f))
        lateinit var autoChip: TextView
        autoChip = chip(if (Prefs.autoCapture) "Tự chụp: BẬT" else "Tự chụp: TẮT") {
            Prefs.autoCapture = !Prefs.autoCapture
            autoChip.text = if (Prefs.autoCapture) "Tự chụp: BẬT" else "Tự chụp: TẮT"
        }
        top.addView(autoChip)
        val flash = chip("⚡") {
            torch = !torch
            camera?.cameraControl?.enableTorch(torch)
        }
        top.addView(flash, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        hintTv = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply { setColor(0x88000000.toInt()); cornerRadius = dp(16).toFloat() }
        }
        root.addView(hintTv, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { bottomMargin = dp(150) })

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xAA000000.toInt())
        }
        val gallery = chip("Ảnh") { pickLauncher.launch("image/*") }
        val shutter = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(5), 0xFF00C896.toInt())
            }
            setOnClickListener { shoot() }
        }
        Fx.spring(shutter)
        shutterRef = shutter
        doneTv = chip("Xong") { done() }
        fun cell(v: View, w: Int, h: Int) = FrameLayout(this).apply {
            addView(v, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
        }
        bar.addView(cell(gallery, WRAP, WRAP), lp(0, MATCH, 1f))
        bar.addView(cell(shutter, dp(72), dp(72)), lp(0, MATCH, 1f))
        bar.addView(cell(doneTv, WRAP, WRAP), lp(0, MATCH, 1f))
        root.addView(bar, FrameLayout.LayoutParams(MATCH, dp(120), Gravity.BOTTOM))
        setContentView(root)
    }

    private fun updateTexts() {
        if (type == Store.TYPE_CARD && step < 2) {
            titleTv.text = if (step == 0) "CCCD / Thẻ · Mặt trước" else "CCCD / Thẻ · Mặt sau"
            hintTv.text = if (step == 0) "Đặt mặt TRƯỚC vào khung, tự chụp khi nét"
            else "Lật sang mặt SAU (có mã QR)"
        } else {
            titleTv.text = Store.typeLabel(type) + " · " + (baseCount + added) + " trang"
            hintTv.text = if (type == Store.TYPE_AUTO) "Đưa thẻ hoặc giấy tờ vào khung — tự nhận dạng, tự cắt viền"
            else "Đưa giấy tờ vào khung, tự chụp khi ổn định"
        }
        doneTv.text = if (added > 0) "Xong ($added)" else "Xong"
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            try {
                bind(f.get())
            } catch (e: Exception) {
                toast("Không mở được camera: " + (e.message ?: ""))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bind(p: ProcessCameraProvider) {
        val ratio = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val rs = ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build()
        val pv = Preview.Builder().setResolutionSelector(rs).build()
        pv.setSurfaceProvider(preview.surfaceProvider)
        val cap = ImageCapture.Builder()
            .setResolutionSelector(rs)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
        val ars = ResolutionSelector.Builder().setAspectRatioStrategy(ratio)
            .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
            .build()
        val an = ImageAnalysis.Builder()
            .setResolutionSelector(ars)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        an.setAnalyzer(analysisExec) { img ->
            try { analyze(img) } catch (t: Throwable) { Reporter.error("ScanActivity.analyze", t) } finally { img.close() }
        }
        p.unbindAll()
        capture = cap
        camera = p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, cap, an)
        camera?.cameraControl?.enableTorch(torch)
    }

    // ---------- dò viền thời gian thực ----------

    private fun analyze(img: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (!App.cvReady || capturing || now - lastAnalysis < 120) return
        lastAnalysis = now
        val plane = img.planes[0]
        val rs = plane.rowStride; val w = img.width; val h = img.height
        val buf = plane.buffer
        val bytes = ByteArray(rs * h)
        buf.get(bytes, 0, minOf(buf.remaining(), bytes.size))
        val full = Mat(h, rs, CvType.CV_8UC1)
        full.put(0, 0, bytes)
        val gray = full.submat(0, h, 0, w)
        val rot = Mat()
        when (img.imageInfo.rotationDegrees) {
            90 -> Core.rotate(gray, rot, Core.ROTATE_90_CLOCKWISE)
            180 -> Core.rotate(gray, rot, Core.ROTATE_180)
            270 -> Core.rotate(gray, rot, Core.ROTATE_90_COUNTERCLOCKWISE)
            else -> gray.copyTo(rot)
        }
        val rw = rot.cols(); val rh = rot.rows()
        val q = DocDetector.detect(rot, true, 320.0)
        rot.release(); gray.release(); full.release()

        var nq: FloatArray? = null
        if (q != null) {
            val n = FloatArray(8) { i -> (q[i] / (if (i % 2 == 0) rw else rh)).coerceIn(0f, 1f) }
            val area = abs(shoelace(n)) / 2f
            val cardMode = type == Store.TYPE_CARD
            val okShape = if (cardMode) area > 0.07f && Pipeline.cardAspectOk(n, rw, rh)
            else area > 0.18f || (type == Store.TYPE_AUTO && area > 0.07f && Pipeline.cardAspectOk(n, rw, rh, 0.1f))
            if (okShape) nq = n
        }
        if (nq != null) {
            val p = lastQuad
            var moved = 1f
            if (p != null) { moved = 0f; for (i in 0 until 8) moved = maxOf(moved, abs(p[i] - nq[i])) }
            stable = if (moved < 0.025f) stable + 1 else 0
            if (p != null && moved < 0.08f) nq = FloatArray(8) { i -> p[i] * 0.45f + nq!![i] * 0.55f }
            lastQuad = nq
        } else {
            stable = 0; lastQuad = null
        }
        val fire = nq != null && stable >= STABLE_FRAMES && Prefs.autoCapture && now > cooldownUntil
        val show = nq
        val st = stable
        runOnUiThread {
            overlay.steady = st >= 3
            overlay.setQuad(show)
            if (fire && !capturing) shoot()
        }
    }

    private fun shoelace(n: FloatArray): Float {
        var s = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            s += n[i * 2] * n[j * 2 + 1] - n[j * 2] * n[i * 2 + 1]
        }
        return s
    }

    // ---------- chụp + xử lý nền ----------

    private fun shoot() {
        if (capturing) return
        val cap = capture ?: return
        capturing = true
        Reporter.note("chụp ($type, bước $step)")
        shutterRef?.let { Fx.burstAt(this, it, "TÁCH!") }
        stable = 0
        cooldownUntil = SystemClock.elapsedRealtime() + 1800
        val shot = File(Img.rawDir(this), "shot_${System.nanoTime()}.jpg")
        cap.takePicture(ImageCapture.OutputFileOptions.Builder(shot).build(),
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                    capturing = false
                    enqueue {
                        val raw = Img.newRaw(this@ScanActivity)
                        val ok = Img.importTo(this@ScanActivity, Uri.fromFile(shot), raw)
                        shot.delete()
                        if (ok) raw else null
                    }
                }

                override fun onError(e: ImageCaptureException) {
                    capturing = false
                    toast("Lỗi chụp: " + (e.message ?: ""))
                }
            })
    }

    private fun toRaw(u: Uri): File? {
        val raw = Img.newRaw(this)
        return if (Img.importTo(this, u, raw)) raw else null
    }

    /** produce chạy ở luồng nền, trả về file ảnh thô (đã xoay đúng chiều) hoặc null. */
    private fun enqueue(produce: () -> File?) {
        var d = doc
        if (d == null) {
            d = Store.create(Store.typeLabel(type) + " " + Exporter.stamp(), type)
            doc = d; createdHere = true
        }
        val target = d
        pending++
        procExec.execute {
            var page: Page? = null
            var detected = true
            var qrFound = false
            try {
                val raw = produce()
                if (raw != null) {
                    val r = Pipeline.addAuto(target, raw)
                    raw.delete()
                    page = r.first; detected = r.second
                    if (target.isCard || r.first.card) {
                        val b = BitmapFactory.decodeFile(target.proc(r.first).path)
                        if (b != null) {
                            val info = CccdQr.scan(b)
                            b.recycle()
                            if (info != null) { target.note = info.summary(); qrFound = true }
                        }
                    }
                    Store.save(target)
                }
            } catch (t: Throwable) {
                Reporter.error("ScanActivity.enqueue", t)
            }
            val pg = page; val det = detected; val qr = qrFound
            runOnUiThread { onProcessed(target, pg, det, qr) }
        }
        added++
        if (type == Store.TYPE_CARD) {
            step++
            if (step >= 2 && (createdHere || (target.pages.size < 2))) finishRequested = true
        }
        updateTexts()
        if (finishRequested) busy.show("Đang xử lý ảnh…")
    }

    private fun onProcessed(d: Doc, page: Page?, detected: Boolean, qr: Boolean) {
        pending--
        if (page == null) {
            added = maxOf(0, added - 1)
            toast("Không đọc được ảnh")
        } else {
            Reporter.note("xử lý xong: dò viền=$detected thẻ=${page.card} qr=$qr")
            if (qr) toast("Đã đọc mã QR trên thẻ")
            else if (!detected) toast("Chưa dò được viền — mở trang để chỉnh góc")
            else Pipeline.lastWarn?.let { toast(it) }
            if (Prefs.confirmCrop || (!detected && !finishRequested)) {
                if (pending == 0 && !finishRequested) {
                    capturing = true
                    cropLauncher.launch(Intent(this, CropActivity::class.java)
                        .putExtra(CropActivity.X_DOC, d.id)
                        .putExtra(CropActivity.X_PAGE, d.pages.indexOf(page)))
                }
            }
        }
        updateTexts()
        if (finishRequested && pending == 0 && !capturing) finishOk()
    }

    private fun done() {
        if (pending > 0) {
            finishRequested = true
            busy.show("Đang xử lý ảnh…")
            return
        }
        finishOk()
    }

    private fun finishOk() {
        busy.hide()
        val d = doc
        if (d == null || d.pages.isEmpty()) {
            if (d != null && createdHere) Store.delete(d)
            setResult(RESULT_CANCELED)
        } else {
            setResult(RESULT_OK, Intent().putExtra(X_DOC, d.id))
        }
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisExec.shutdown()
        procExec.shutdown()
    }
}
