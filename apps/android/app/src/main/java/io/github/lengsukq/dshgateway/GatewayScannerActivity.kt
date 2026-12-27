package io.github.lengsukq.dshgateway

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.journeyapps.barcodescanner.CaptureManager
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import kotlin.math.roundToInt

class GatewayScannerActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_USE_MANUAL = "io.github.lengsukq.dshgateway.USE_MANUAL_ADDRESS"
        private const val SCANNER_SURFACE = 0xff101a22.toInt()
        private const val SCANNER_ACTION = 0xff80cbe3.toInt()
    }

    private lateinit var capture: CaptureManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SCANNER_SURFACE)
        }
        setContentView(column)
        ViewCompat.setOnApplyWindowInsetsListener(column) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        WindowCompat.getInsetsController(window, column).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        column.addView(scannerButton("取消扫描", Gravity.START) { finish() })
        column.addView(TextView(this).apply {
            text = "扫描配对二维码"
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(dp(20), 0, dp(20), dp(8))
            ViewCompat.setAccessibilityHeading(this, true)
        })
        val scanner = DecoratedBarcodeView(this).apply {
            setStatusText("")
            statusView.visibility = View.GONE
            viewFinder.setLaserVisibility(false)
            viewFinder.setMaskColor(0x99101a22.toInt())
        }
        column.addView(scanner, LinearLayout.LayoutParams(-1, 0, 1f))
        column.addView(TextView(this).apply {
            text = "在电脑端打开网关面板，把配对二维码对准取景框。"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(dp(20), dp(12), dp(20), 0)
        })
        column.addView(scannerButton("改用手动连接", Gravity.START) {
            setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_USE_MANUAL, true))
            finish()
        })
        capture = CaptureManager(this, scanner).apply {
            initializeFromIntent(intent, savedInstanceState)
            decode()
        }
    }

    override fun onResume() {
        super.onResume()
        capture.onResume()
    }

    override fun onPause() {
        capture.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        capture.onDestroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        capture.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        capture.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    private fun scannerButton(title: String, alignment: Int, action: () -> Unit) = AppCompatButton(this).apply {
        text = title
        textSize = 16f
        isAllCaps = false
        minHeight = dp(48)
        minimumHeight = dp(48)
        setTextColor(SCANNER_ACTION)
        setBackgroundResource(R.drawable.bg_button_text)
        gravity = alignment or Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(8))
        setOnClickListener { action() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
