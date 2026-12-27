package io.github.lengsukq.dshgateway

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.journeyapps.barcodescanner.CaptureManager
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import kotlin.math.min

class GatewayScannerActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_USE_MANUAL = "io.github.lengsukq.dshgateway.USE_MANUAL_ADDRESS"
    }

    private lateinit var capture: CaptureManager
    private lateinit var reticle: ScanReticleView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = FrameLayout(this).apply {
            setBackgroundColor(color(R.color.scanner_surface))
        }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        val scanner = DecoratedBarcodeView(this).apply {
            setStatusText("")
            statusView.visibility = View.GONE
            viewFinder.setLaserVisibility(false)
            viewFinder.visibility = View.GONE
        }
        root.addView(scanner, FrameLayout.LayoutParams(-1, -1))
        reticle = ScanReticleView(this)
        reticle.isClickable = false
        root.addView(reticle, FrameLayout.LayoutParams(-1, -1))

        val cancel = ImageButton(this).apply {
            setImageResource(R.drawable.ic_panel_close)
            imageTintList = android.content.res.ColorStateList.valueOf(color(R.color.scanner_text))
            contentDescription = "取消扫描"
            background = context.tideRounded(R.color.scanner_control, 24)
            setPadding(dp(13), dp(13), dp(13), dp(13))
            setOnClickListener { finish() }
        }
        root.addView(cancel, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(16), dp(12), 0, 0)
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = context.tideRounded(R.color.scanner_card, 28)
            setPadding(dp(20), dp(18), dp(20), dp(14))
        }
        val title = TextView(this).apply {
            text = "扫描配对二维码"
            textSize = 22f
            setTextColor(color(R.color.scanner_text))
            typeface = context.tideTypeface(700)
            includeFontPadding = false
            ViewCompat.setAccessibilityHeading(this, true)
        }
        card.addView(title)
        card.addView(TextView(this).apply {
            text = "在电脑端打开网关面板，把一次性二维码放进取景框。"
            textSize = 14f
            setTextColor(color(R.color.scanner_muted))
            setLineSpacing(0f, 1.35f)
            setPadding(0, dp(8), 0, 0)
        })
        val manual = AppCompatButton(this).apply {
            text = "改用手动连接"
            textSize = 15f
            isAllCaps = false
            stateListAnimator = null
            setTextColor(color(R.color.scanner_accent))
            setBackgroundColor(Color.TRANSPARENT)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(6))
            minHeight = dp(48)
            setOnClickListener {
                setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_USE_MANUAL, true))
                finish()
            }
        }
        card.addView(manual, LinearLayout.LayoutParams(-1, -2))
        root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(16), 0, dp(16), dp(18))
        })

        capture = CaptureManager(this, scanner).apply {
            initializeFromIntent(intent, savedInstanceState)
            decode()
        }
    }

    override fun onResume() {
        super.onResume()
        capture.onResume()
        reticle.start()
    }

    override fun onPause() {
        reticle.stop()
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

    private fun color(id: Int) = androidx.core.content.ContextCompat.getColor(this, id)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}

/** Keeps the camera visible through a rounded aperture and draws one quiet scanning line. */
private class ScanReticleView(context: Context) : View(context) {
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.tideColor(R.color.scanner_scrim) }
    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.tideColor(R.color.scanner_text)
        style = Paint.Style.STROKE
        strokeWidth = context.tideDp(2.4f).toFloat()
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.tideColor(R.color.scanner_accent)
        style = Paint.Style.STROKE
        strokeWidth = context.tideDp(1.8f).toFloat()
        strokeCap = Paint.Cap.ROUND
        alpha = 215
    }
    private val hole = RectF()
    private var progress = 0f
    private var animator: ValueAnimator? = null

    fun start() {
        if (!Tide.motionEnabled() || animator != null) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2400
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = PathInterpolator(0.4f, 0f, 0.6f, 1f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stop() {
        animator?.cancel()
        animator = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = min(width * 0.7f, height * 0.46f)
        val left = (width - side) / 2f
        val top = (height - side) / 2f - height * 0.04f
        hole.set(left, top, left + side, top + side)
        val radius = context.tideDp(30).toFloat()

        val cutout = Path().apply {
            addRoundRect(hole, radius, radius, Path.Direction.CW)
        }
        val full = Path().apply { addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW) }
        val shade = Path().apply { op(full, cutout, Path.Op.DIFFERENCE) }
        canvas.drawPath(shade, scrimPaint)

        // Four independent corner brackets keep the middle open and the shape soft.
        val arm = context.tideDp(26).toFloat()
        val l = hole.left
        val r = hole.right
        val b = hole.bottom
        val t = hole.top
        val corners = Path()
        corners.moveTo(l, t + arm); corners.lineTo(l, t + radius * 0.35f); corners.quadTo(l, t, l + radius * 0.35f, t); corners.lineTo(l + arm, t)
        corners.moveTo(r - arm, t); corners.lineTo(r - radius * 0.35f, t); corners.quadTo(r, t, r, t + radius * 0.35f); corners.lineTo(r, t + arm)
        corners.moveTo(r, b - arm); corners.lineTo(r, b - radius * 0.35f); corners.quadTo(r, b, r - radius * 0.35f, b); corners.lineTo(r - arm, b)
        corners.moveTo(l + arm, b); corners.lineTo(l + radius * 0.35f, b); corners.quadTo(l, b, l, b - radius * 0.35f); corners.lineTo(l, b - arm)
        canvas.drawPath(corners, bracketPaint)

        if (Tide.motionEnabled() || progress > 0f) {
            val y = hole.top + radius + (hole.height() - radius * 2) * (if (animator != null) progress else 0.5f)
            canvas.drawLine(hole.left + radius, y, hole.right - radius, y, linePaint)
        }
    }
}
