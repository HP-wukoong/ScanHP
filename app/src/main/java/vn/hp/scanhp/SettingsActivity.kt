package vn.hp.scanhp

import android.os.Bundle
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Cài đặt"
        val v = vbox(16)

        fun check(text: String, get: () -> Boolean, set: (Boolean) -> Unit) {
            v.addView(CheckBox(this).apply {
                this.text = text; isChecked = get()
                setOnCheckedChangeListener { _, c -> set(c) }
            })
        }
        check("Tự chụp khi khung ổn định", { Prefs.autoCapture }) { Prefs.autoCapture = it }
        check("Luôn mở màn chỉnh góc sau khi chụp", { Prefs.confirmCrop }) { Prefs.confirmCrop = it }
        check("Viền mờ quanh thẻ khi in A4", { Prefs.cardBorder }) { Prefs.cardBorder = it }

        fun filterRow(title: String, get: () -> String, set: (String) -> Unit) {
            lateinit var b: com.google.android.material.button.MaterialButton
            b = button("$title: ${Filter.of(get()).label}", false) {
                val all = Filter.values()
                AlertDialog.Builder(this).setTitle(title).setItems(all.map { it.label }.toTypedArray()) { _, w ->
                    set(all[w].name); b.text = "$title: ${all[w].label}"
                }.show()
            }
            v.addView(b, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        }
        filterRow("Bộ lọc mặc định · Tài liệu", { Prefs.docFilter }) { Prefs.docFilter = it }
        filterRow("Bộ lọc mặc định · Giấy tờ", { Prefs.paperFilter }) { Prefs.paperFilter = it }
        filterRow("Bộ lọc mặc định · CCCD/Thẻ", { Prefs.cardFilter }) { Prefs.cardFilter = it }

        v.addView(button("Kiểm tra bản mới") { Updater.check(this, true) }, lp(MATCH, WRAP).apply { topMargin = dp(20) })
        v.addView(label("Gửi báo lỗi lên GitHub", 15f, true, 0xFF111111.toInt()), lp(MATCH, WRAP).apply { topMargin = dp(24) })
        v.addView(label("Dán mã truy cập GitHub (fine-grained token, chỉ chọn repo HP-wukoong/ScanHP, quyền Issues: Read and write). Mã chỉ lưu trong máy này. Khi có lỗi, app tự gửi nhật ký thành issue để kiểm tra.", 12f, false, 0xFF666666.toInt()))
        val tokenEt = EditText(this).apply {
            setText(Prefs.ghToken); hint = "github_pat_…"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        v.addView(tokenEt, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        v.addView(button("Lưu và gửi báo cáo thử") {
            Prefs.ghToken = tokenEt.text.toString()
            Reporter.feedback(this, "Thử gửi từ Cài đặt") { toast(it) }
        }, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        v.addView(label("ScanHP ${BuildConfig.VERSION_NAME}\nTác giả: Nguyễn Hồ Hoài Phúc (HP-wukoong)\nMiễn phí, dùng nội bộ, không quảng cáo, dữ liệu chỉ nằm trên máy.\ngithub.com/HP-wukoong/ScanHP",
            13f, false, 0xFF666666.toInt()), lp(MATCH, WRAP).apply { topMargin = dp(14) })
        setContentView(ScrollView(this).apply { addView(v) })
    }
}
