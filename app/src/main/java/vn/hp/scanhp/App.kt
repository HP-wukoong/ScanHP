package vn.hp.scanhp

import android.app.Application
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import org.opencv.android.OpenCVLoader

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Reporter.init(this)
        Store.init(this)
        cvReady = try {
            OpenCVLoader.initLocal()
        } catch (t: Throwable) {
            Log.e("ScanHP", "OpenCV init", t); false
        }
        try { PDFBoxResourceLoader.init(applicationContext) } catch (t: Throwable) { Log.e("ScanHP", "PDFBox", t) }
    }

    companion object {
        @Volatile var cvReady = false
    }
}
