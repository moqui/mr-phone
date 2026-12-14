package org.moqui.mobile

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Draw at the requested density. Keep the local UI independent of fonts and icon downloads. */
fun PhoneHomeActivity.glyph(symbol: String, tint: Int): View = object : View(this) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        strokeWidth = 1.85f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    private val outline = Path()
    override fun onDraw(c: Canvas) {
        val factor = minOf(width,height) / 24f
        c.save()
        c.translate((width - 24 * factor)/2, (height - 24 * factor)/2)
        c.scale(factor, factor)
        when (symbol) {
            "Calls" -> {
                outline.reset()
                outline.moveTo(5f,3f)
                outline.lineTo(8f,3f)
                outline.lineTo(10f,8f)
                outline.lineTo(7.8f,10.2f)
                outline.quadTo(10f,14.4f,13.8f,16.2f)
                outline.lineTo(16f,14f)
                outline.lineTo(21f,16f)
                outline.lineTo(21f,19f)
                outline.quadTo(21f,22f,16f,20.5f)
                outline.quadTo(6f,17f,3.5f,8f)
                outline.quadTo(2f,3f,5f,3f)
                c.drawPath(outline,pen)
            }
            "Keypad" -> {
                pen.style = Paint.Style.FILL
                for (x in 5..19 step 7) for (y in 5..19 step 7) c.drawCircle(x.toFloat(),y.toFloat(),1.8f,pen)
            }
            "Contacts" -> {
                c.drawCircle(12f,7.5f,4f,pen)
                c.drawArc(RectF(4f,14f,20f,26f),180f,180f,false,pen)
            }
            "Chats" -> {
                outline.reset()
                outline.moveTo(7f,4f)
                outline.lineTo(17f,4f)
                outline.quadTo(21f,4f,21f,8f)
                outline.lineTo(21f,14f)
                outline.quadTo(21f,18f,17f,18f)
                outline.lineTo(11f,18f)
                outline.lineTo(5f,21f)
                outline.lineTo(5f,17.4f)
                outline.quadTo(3f,16.5f,3f,14f)
                outline.lineTo(3f,8f)
                outline.quadTo(3f,4f,7f,4f)
                c.drawPath(outline,pen)
                c.drawLine(8f,9f,16f,9f,pen)
                c.drawLine(8f,13f,13f,13f,pen)
            }
        }
        c.restore()
    }
}

fun PhoneHomeActivity.nav(name: String, active: Boolean, action: () -> Unit) = box().apply {
    gravity = Gravity.CENTER
    val tint = if (active) accent else muted
    setPadding(0,dp(8),0,0)
    addView(box(false).apply {
        gravity = Gravity.CENTER
        background = pill(if (active) selected else Color.TRANSPARENT)
        addView(glyph(name,tint), LinearLayout.LayoutParams(dp(23),dp(23)))
    }, LinearLayout.LayoutParams(dp(62),dp(32)))
    addView(label(name,12,tint).apply {
        setPadding(0,dp(4),0,dp(2))
        if (active) typeface = Typeface.DEFAULT_BOLD
    })
    contentDescription = name
    isSelected = active
    isFocusable = true
    setOnClickListener { action() }
}

fun PhoneHomeActivity.primary(title: String, action: () -> Unit) = button(title,action).apply {
    setTextColor(paper)
    background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),pill(accent),null)
    typeface = Typeface.DEFAULT_BOLD
    minimumHeight = dp(54)
}

fun PhoneHomeActivity.welcome(parent: LinearLayout, symbol: String, heading: String, detail: String, action: View, other: View? = null) {
    val column = box().apply {
        gravity = Gravity.CENTER
        setPadding(dp(14),dp(18),dp(14),dp(20))
        addView(box(false).apply {
            gravity = Gravity.CENTER
            background = pill(selected,48)
            addView(glyph(symbol,accent),LinearLayout.LayoutParams(dp(42),dp(42)))
        },LinearLayout.LayoutParams(dp(88),dp(88)).apply { bottomMargin = dp(18) })
        addView(label(heading,25).apply { gravity = Gravity.CENTER },size())
        addView(label(detail,16,muted).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(),1f)
        },size().apply { bottomMargin = dp(22) })
        addView(action,size())
        if (other != null) {
            other.background = pill(paper)
            addView(other,size().apply { topMargin = dp(6) })
        }
    }
    parent.addView(ScrollView(this).apply { isFillViewport = true; addView(column) }, size(0,1f))
}

fun PhoneHomeActivity.avatar(name: String): TextView = label(name.take(1).uppercase(),18,accent).apply {
    gravity = Gravity.CENTER
    background = pill(selected)
    typeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
}
