package pl.vashats.tranceamp.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.res.ResourcesCompat
import pl.vashats.tranceamp.R

/** Glowing LCD text that scrolls like a Winamp title ticker when it doesn't fit. */
class LcdTextView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var text: String = ""
        set(v) { if (v != field) { field = v; offset = 0f; requestLayout(); invalidate() } }
    var scroll = true
    var color: Int = Color.parseColor("#3CFF5A")
        set(v) { field = v; paint.color = v; paint.setShadowLayer(glow, 0f, 0f, v); invalidate() }

    private val glow = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3f, resources.displayMetrics)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ResourcesCompat.getFont(ctx, R.font.vt323)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22f, resources.displayMetrics)
    }
    private var offset = 0f
    private var lastFrame = 0L

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        val a = ctx.obtainStyledAttributes(attrs, intArrayOf(android.R.attr.textSize))
        val ts = a.getDimension(0, paint.textSize); a.recycle()
        paint.textSize = ts
        color = color
    }

    fun setTextSizeSp(sp: Float) {
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics); requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fm = paint.fontMetrics
        val h = (fm.descent - fm.ascent + paddingTop + paddingBottom + glow).toInt()
        setMeasuredDimension(resolveSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(c: Canvas) {
        val fm = paint.fontMetrics
        val baseline = paddingTop - fm.ascent + glow / 2
        val avail = width - paddingLeft - paddingRight
        val tw = paint.measureText(text)
        c.save()
        c.clipRect(paddingLeft, 0, width - paddingRight, height)
        if (!scroll || tw <= avail) {
            c.drawText(text, paddingLeft.toFloat(), baseline, paint)
        } else {
            val now = System.nanoTime()
            if (lastFrame != 0L) offset += (now - lastFrame) / 1e9f * paint.textSize * 1.6f
            lastFrame = now
            val gapText = "  ***  "
            val cycle = tw + paint.measureText(gapText)
            if (offset > cycle) offset -= cycle
            val x = paddingLeft - offset
            c.drawText(text + gapText + text + gapText, x, baseline, paint)
            postInvalidateOnAnimation()
        }
        c.restore()
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); lastFrame = 0L }
}
