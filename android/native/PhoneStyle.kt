package org.moqui.mobile

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import kotlin.math.cos
import kotlin.math.sin

/** Line icons on a 24 unit grid. Drawn locally: the UI needs no icon fonts or downloads. */
class Glyph(private val symbol: String, tint: Int, private val size: Int) : Drawable() {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        strokeWidth = 1.85f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    private val outline = Path()
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { pen.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { pen.colorFilter = filter; invalidateSelf() }
    @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
    private fun Canvas.line(vararg p: Float) {
        outline.reset()
        outline.moveTo(p[0], p[1])
        var i = 2
        while (i + 1 < p.size) { outline.lineTo(p[i], p[i + 1]); i += 2 }
        drawPath(outline, pen)
    }
    private fun Canvas.dot(x: Float, y: Float, r: Float) {
        pen.style = Paint.Style.FILL
        drawCircle(x, y, r, pen)
        pen.style = Paint.Style.STROKE
    }
    private fun Canvas.person(cx: Float, w: Float) {
        drawCircle(cx, 8f, 3.6f, pen)
        drawArc(RectF(cx - w, 14f, cx + w, 26f), 180f, 180f, false, pen)
    }
    override fun draw(c: Canvas) {
        val b = bounds
        val factor = minOf(b.width(), b.height()) / 24f
        c.save()
        c.translate(b.left + (b.width() - 24 * factor) / 2, b.top + (b.height() - 24 * factor) / 2)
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
            "Keypad" -> for (x in 5..19 step 7) for (y in 5..19 step 7) c.dot(x.toFloat(), y.toFloat(), 1.8f)
            "Contacts", "Person" -> c.person(12f, 7f)
            "Add" -> {
                c.person(10f, 6.5f)
                c.line(19f,5f,19f,11f)
                c.line(16f,8f,22f,8f)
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
                c.line(8f,9f,16f,9f)
                c.line(8f,13f,13f,13f)
            }
            "Plus" -> { c.line(12f,5f,12f,19f); c.line(5f,12f,19f,12f) }
            "Back" -> { c.line(20f,12f,4.5f,12f); c.line(10.5f,6f,4.5f,12f,10.5f,18f) }
            "Info" -> { c.drawCircle(12f,12f,9f,pen); c.dot(12f,8f,1.2f); c.line(12f,12f,12f,16f) }
            "More" -> { c.dot(12f,5f,1.7f); c.dot(12f,12f,1.7f); c.dot(12f,19f,1.7f) }
            "Search" -> { c.drawCircle(10.5f,10.5f,6f,pen); c.line(15f,15f,20f,20f) }
            "Voice" -> {
                listOf(2f, 6f, 9f, 5f, 2f).forEachIndexed { i, h ->
                    val x = 4f + 4f * i
                    c.line(x, 12f - h, x, 12f + h)
                }
            }
            "Emoji" -> {
                c.drawCircle(12f,12f,9f,pen)
                c.drawCircle(9f,10f,.45f,pen)
                c.drawCircle(15f,10f,.45f,pen)
                c.drawArc(RectF(7f,7f,17f,17f), 30f,120f,false,pen)
            }
            "Photo" -> {
                c.drawRoundRect(RectF(4f,4f,20f,20f), 3f,3f,pen)
                c.drawCircle(9f,9f,1f,pen)
                c.line(5f,17f,10f,12f,13f,15f,16f,12f,20f,16f)
            }
            "Send" -> {
                outline.reset()
                outline.moveTo(4f,11.5f)
                outline.lineTo(20.5f,4f)
                outline.lineTo(14f,20f)
                outline.lineTo(11f,13f)
                outline.close()
                c.drawPath(outline,pen)
                c.line(11f,13f,20.5f,4f)
            }
            "Backspace" -> {
                outline.reset()
                outline.moveTo(8.5f,5f)
                outline.lineTo(19.5f,5f)
                outline.quadTo(21.5f,5f,21.5f,7f)
                outline.lineTo(21.5f,17f)
                outline.quadTo(21.5f,19f,19.5f,19f)
                outline.lineTo(8.5f,19f)
                outline.lineTo(2.5f,12f)
                outline.close()
                c.drawPath(outline,pen)
                c.line(11.5f,9f,16.5f,15f)
                c.line(16.5f,9f,11.5f,15f)
            }
            "Open" -> {
                c.line(18f,13.5f,18f,19f,5f,19f,5f,6f,10.5f,6f)
                c.line(14f,4f,20f,4f,20f,10f)
                c.line(20f,4f,11.5f,12.5f)
            }
            "Refresh" -> {
                c.drawArc(RectF(5f,5f,19f,19f),20f,300f,false,pen)
                c.line(18.2f,3.6f,17.4f,7.5f,13.4f,7.2f)
            }
            "Desktop" -> {
                c.drawRoundRect(RectF(3f,4f,21f,16f),2f,2f,pen)
                c.line(12f,16f,12f,20f)
                c.line(8f,20f,16f,20f)
            }
            "Dial" -> {
                c.drawCircle(12f,12f,9.5f,pen)
                c.drawCircle(12f,12f,2.4f,pen)
                pen.strokeWidth = 1.3f
                for (i in 0 until 10) {
                    val a = Math.toRadians(-60.0 - i * 29.0)
                    c.drawCircle(12f + 6f * cos(a).toFloat(), 12f + 6f * sin(a).toFloat(), 1.25f, pen)
                }
                pen.strokeWidth = 1.85f
                c.line(17.5f,15.5f,20f,18f)
            }
            "In" -> { c.line(17f,7f,7f,17f); c.line(7f,10f,7f,17f,14f,17f) }
            "Out" -> { c.line(7f,17f,17f,7f); c.line(10f,7f,17f,7f,17f,14f) }
            "Missed" -> { c.line(20f,6f,12f,14f,5f,7f); c.line(5f,12f,5f,7f,10f,7f) }
            "Lock" -> {
                c.drawRoundRect(RectF(5f,11f,19f,21f),2.5f,2.5f,pen)
                c.drawArc(RectF(8f,4f,16f,12f),180f,180f,false,pen)
                c.line(8f,8f,8f,11f)
                c.line(16f,8f,16f,11f)
            }
        }
        c.restore()
    }
}

/** Avatar tones from the MR Phone contact icons. White initials meet 4.5:1 on each, in light and dark. */
private val tones = intArrayOf(0xFF85313C.toInt(), 0xFF4E3A6B.toInt(), 0xFF2F4A7A.toInt(),
    0xFF24605F.toInt(), 0xFF7A3B2E.toInt(), 0xFF6E5414.toInt())

fun PhoneHomeActivity.glyphDrawable(symbol: String, tint: Int, size: Int = 24) = Glyph(symbol, tint, dp(size))

fun PhoneHomeActivity.glyph(symbol: String, tint: Int): View = View(this).apply {
    background = Glyph(symbol, tint, dp(24))
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

fun PhoneHomeActivity.ripple(shape: Drawable?, mask: Drawable? = null): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf((accent and 0x00ffffff) or 0x24000000), shape, mask)

/** A 48dp round icon button. Every icon button carries the words a screen reader says. */
fun PhoneHomeActivity.icon(symbol: String, description: String, tint: Int = ink, action: () -> Unit) = ImageButton(this).apply {
    setImageDrawable(glyphDrawable(symbol, tint))
    scaleType = android.widget.ImageView.ScaleType.CENTER
    background = ripple(null, ShapeDrawable(OvalShape()))
    stateListAnimator = null
    contentDescription = description
    tooltipText = description
    minimumWidth = dp(48)
    minimumHeight = dp(48)
    setOnClickListener { action() }
}
fun PhoneHomeActivity.iconSize() = LinearLayout.LayoutParams(dp(48), dp(48))

/**
 * A title bar with its title on the true center line of the bar. Each side reserves the width of the wider side,
 * so one action on the right does not push the title off center. Start and end follow the layout direction.
 */
class CenterBar(context: Context, private val lead: View, private val title: View, private val trail: View) : ViewGroup(context) {
    init { addView(lead); addView(title); addView(trail) }
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = View.MeasureSpec.getSize(widthSpec)
        val room = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val loose = View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.AT_MOST)
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        lead.measure(loose, free)
        trail.measure(loose, free)
        val side = maxOf(lead.measuredWidth, trail.measuredWidth)
        title.measure(View.MeasureSpec.makeMeasureSpec((room - 2 * side).coerceAtLeast(0), View.MeasureSpec.EXACTLY), free)
        val height = maxOf(lead.measuredHeight, title.measuredHeight, trail.measuredHeight) + paddingTop + paddingBottom
        setMeasuredDimension(width, View.resolveSize(maxOf(height, suggestedMinimumHeight), heightSpec))
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val start = if (rtl) trail else lead
        val end = if (rtl) lead else trail
        fun place(v: View, x: Int) {
            val y = paddingTop + (h - paddingTop - paddingBottom - v.measuredHeight) / 2
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        }
        place(start, paddingLeft)
        place(end, w - paddingRight - end.measuredWidth)
        place(title, paddingLeft + (w - paddingLeft - paddingRight - title.measuredWidth) / 2)
    }
}

/** A row of bar actions. Icon buttons keep their 48dp touch size. */
private fun PhoneHomeActivity.slot(actions: Array<out View>) = box(false).apply {
    actions.forEach { addView(it, if (it is ImageButton) iconSize() else LinearLayout.LayoutParams(-2, -2)) }
}

private fun PhoneHomeActivity.barTitle(text: String, sp: Int) = label(text, sp).apply {
    gravity = Gravity.CENTER
    setPadding(dp(4), 0, dp(4), 0)
    setSingleLine()
    ellipsize = TextUtils.TruncateAt.END
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    letterSpacing = -.01f
    isFocusable = false
    androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
}

/** Page title bar: an optional start action, the centered title, then the end actions. */
fun PhoneHomeActivity.reportMenu() = IssueReport.menu(this).apply { setTextColor(ink) }

fun PhoneHomeActivity.topBar(title: String, vararg actions: View, lead: View? = null): View =
    CenterBar(this, slot(if (lead == null) emptyArray<View>() else arrayOf(lead)), barTitle(title, 22), slot(actions)).apply {
        minimumHeight = dp(64)
    }

/** Give the contact all space between Back and the actions, including on small screens. */
fun PhoneHomeActivity.threadBar(name: String, back: () -> Unit, vararg actions: View): View = box(false).apply {
    minimumHeight = dp(56)
    addView(icon("Back", "Back to chats") { back() }, iconSize())
    addView(avatar(name).apply { textSize = 16f }, LinearLayout.LayoutParams(dp(36), dp(36)).apply {
        marginStart = dp(4)
        marginEnd = dp(10)
    })
    addView(barTitle(name, 18).apply {
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPaddingRelative(0, 0, dp(4), 0)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        tooltipText = name
    }, flex())
    addView(slot(actions), LinearLayout.LayoutParams(-2, -2))
}

fun PhoneHomeActivity.nav(name: String, active: Boolean, action: () -> Unit) = box().apply {
    gravity = Gravity.CENTER
    setPadding(0, dp(10), 0, dp(12))
    addView(box(false).apply {
        gravity = Gravity.CENTER
        background = pill(if (active) selected else Color.TRANSPARENT, 16)
        addView(glyph(name, if (active) accent else muted), LinearLayout.LayoutParams(dp(24), dp(24)))
    }, LinearLayout.LayoutParams(dp(64), dp(32)))
    addView(label(name, 12, if (active) ink else muted).apply {
        gravity = Gravity.CENTER
        setPadding(0, dp(4), 0, 0)
        setSingleLine()
        typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
    }, LinearLayout.LayoutParams(-2, -2))
    background = ripple(null, ShapeDrawable(android.graphics.drawable.shapes.RectShape()))
    contentDescription = name
    isSelected = active
    isFocusable = true
    setOnClickListener { action() }
}

fun PhoneHomeActivity.primary(title: String, action: () -> Unit) = button(title, action).apply {
    setTextColor(onAccent)
    background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), pill(accent), null)
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    textSize = 16f
    minimumHeight = dp(52)
}

/** One segment of a switch. A selected segment shows its state in color and to screen readers. */
fun PhoneHomeActivity.chip(title: String, on: Boolean, action: () -> Unit) = label(title, 14, if (on) accent else muted).apply {
    gravity = Gravity.CENTER
    minHeight = dp(36)
    minWidth = dp(104)
    setPadding(dp(16), 0, dp(16), 0)
    setSingleLine()
    typeface = Typeface.create("sans-serif-medium", if (on) Typeface.BOLD else Typeface.NORMAL)
    background = ripple(pill(if (on) selected else Color.TRANSPARENT, 18), pill(Color.BLACK, 18))
    isSelected = on
    isFocusable = true
    isClickable = true
    setOnClickListener { action() }
}

/** A centered switch: equal segments in one soft track. */
fun PhoneHomeActivity.chipRow(vararg chips: View) = box(false).apply {
    gravity = Gravity.CENTER
    setPadding(0, dp(2), 0, dp(12))
    addView(box(false).apply {
        background = pill(soft, 22)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        chips.forEach { addView(it, LinearLayout.LayoutParams(-2, -2)) }
    }, LinearLayout.LayoutParams(-2, -2))
}

/** A search field with its icon. */
fun PhoneHomeActivity.search(hintText: String) = field(hintText).apply {
    setCompoundDrawablesRelativeWithIntrinsicBounds(glyphDrawable("Search", muted, 20), null, null, null)
    compoundDrawablePadding = dp(12)
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
}

/** A quiet notice with one action, for optional permissions. */
fun PhoneHomeActivity.notice(text: String, actionText: String, action: () -> Unit) = box(false).apply {
    background = pill(soft, 16)
    setPadding(dp(14), dp(6), dp(6), dp(6))
    addView(label(text, 14, ink).apply { setPadding(0, dp(4), dp(8), dp(4)) }, flex())
    addView(button(actionText, action).apply { background = ripple(pill(Color.TRANSPARENT)) })
}

/** First use and empty states: an emblem, what this place does, and the one action that fills it. */
fun PhoneHomeActivity.welcome(parent: LinearLayout, symbol: String, heading: String, detail: String, action: View, other: View? = null, note: String? = null) {
    val compact = resources.configuration.screenHeightDp < 640
    val width = minOf(resources.displayMetrics.widthPixels - dp(48), dp(380))
    val emblem = dp(if (compact) 80 else 108)
    // The emblem is a finger plate: a brass ring around a rose disc, from the rotary dial in the app icon.
    val plate = LayerDrawable(arrayOf(
        GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(1), (brass and 0x00ffffff) or 0x8C000000.toInt()) },
        InsetDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(selected) }, dp(7))
    ))
    val column = box().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(if (compact) 12 else 24), 0, dp(if (compact) 16 else 32))
        addView(box(false).apply {
            gravity = Gravity.CENTER
            background = plate
            addView(glyph(symbol, accent), LinearLayout.LayoutParams(emblem * 2 / 5, emblem * 2 / 5))
        }, LinearLayout.LayoutParams(emblem, emblem).apply { bottomMargin = dp(if (compact) 18 else 28) })
        addView(label(heading, if (compact) 22 else 26).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
            letterSpacing = -.015f
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }, size())
        addView(label(detail, 16, muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), 0)
            setLineSpacing(dp(4).toFloat(), 1f)
        }, size().apply { bottomMargin = dp(if (compact) 22 else 32) })
        addView(action, size())
        if (other != null) {
            other.background = ripple(pill(Color.TRANSPARENT))
            addView(other, size().apply { topMargin = dp(6) })
        }
        if (note != null) addView(label(note, 13, muted).apply {
            gravity = Gravity.CENTER
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, glyphDrawable("Lock", muted, 18), null, null)
            compoundDrawablePadding = dp(8)
            setPadding(dp(12), 0, dp(12), 0)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, size().apply { topMargin = dp(if (compact) 18 else 28) })
    }
    val center = box().apply {
        gravity = Gravity.CENTER
        addView(column, LinearLayout.LayoutParams(width, -2))
    }
    parent.addView(ScrollView(this).apply { isFillViewport = true; addView(center) }, size(0, 1f))
}

/** A centered line for an empty list or search. Give it the full height of the list to center it there. */
fun PhoneHomeActivity.empty(text: String) = label(text, 15, muted).apply {
    gravity = Gravity.CENTER
    setPadding(dp(32), dp(48), dp(32), dp(48))
    setLineSpacing(dp(3).toFloat(), 1f)
}

fun tone(name: String) = tones[(name.trim().lowercase().hashCode() and 0x7fffffff) % tones.size]

/** A round avatar with the first letter. A number or blank name shows a person outline. */
fun PhoneHomeActivity.avatar(name: String): TextView = label("", 17, Color.WHITE).apply {
    gravity = Gravity.CENTER
    setPadding(0, 0, 0, 0)
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    paintAvatar(this, name)
}
fun PhoneHomeActivity.paintAvatar(view: TextView, name: String) {
    val first = name.trim().firstOrNull()
    val letter = first != null && first.isLetter()
    view.text = if (letter) first.toString().uppercase() else ""
    view.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (letter) tone(name) else muted) }
    view.foreground = if (letter) null else InsetDrawable(glyphDrawable("Person", Color.WHITE), dp(9))
}

/** One message line for the bubble list. */
data class Bubble @JvmOverloads constructor(val text: String, val mine: Boolean, val sender: String = "", val time: Long = 0, val status: String = "", val reactions: Map<String,String> = emptyMap(), val parts: List<ChatPart> = emptyList(), val record: String = "", val unread: Boolean = false)

/**
 * Messages as grouped bubbles. A run of messages from one sender shares tight spacing and narrow inner corners;
 * the sender name shows at the start of an incoming run in a group, and the time at its end.
 */
fun PhoneHomeActivity.bubbles(list: LinearLayout, messages: List<Bubble>, chatName: String,
                              input: EditText? = null, transport: String = "a text reply") {
    val items = withReactions(messages)
    val boundary = unreadBoundary(items)
    list.removeAllViews()
    val widest = (minOf(resources.displayMetrics.widthPixels, dp(560)) * .78f).toInt()
    val big = dp(20).toFloat()
    val small = dp(5).toFloat()
    items.forEachIndexed { i, m ->
        val prev = items.getOrNull(i - 1)
        val next = items.getOrNull(i + 1)
        val first = i == boundary || prev == null || prev.mine != m.mine || prev.sender != m.sender
        val last = i + 1 == boundary || next == null || next.mine != m.mine || next.sender != m.sender
        val side = if (m.mine) Gravity.END else Gravity.START
        if (i == boundary) {
            list.addView(box(false).apply {
                gravity = Gravity.CENTER_VERTICAL
                fun rule() = addView(View(this@bubbles).apply { setBackgroundColor(accent) },
                    LinearLayout.LayoutParams(0, dp(1), 1f))
                rule()
                addView(label("Unread", 12, accent).apply { setPadding(dp(6), dp(8), dp(6), dp(4)) })
                rule()
            }, size())
        }
        if (first && !m.mine && m.sender.isNotBlank() && m.sender != chatName) {
            list.addView(label(m.sender.ifBlank { chatName }, 13, accent).apply { setPadding(dp(14), dp(6), 0, dp(2)) },
                LinearLayout.LayoutParams(-2, -2).apply { gravity = side })
        }
        val corners = if (m.mine) floatArrayOf(big, big, if (first) big else small, if (first) big else small,
            if (last) big else small, if (last) big else small, big, big)
        else floatArrayOf(if (first) big else small, if (first) big else small, big, big, big, big,
            if (last) big else small, if (last) big else small)
        val message = label(m.text, 16, if (m.mine) onAccent else ink).apply {
            setPadding(dp(14), dp(9), dp(14), dp(9))
            maxWidth = widest
            setLineSpacing(dp(2).toFloat(), 1f)
            isFocusable = true
            setOnClickListener {
                val detail = listOfNotNull(
                    if (m.time > 0) java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
                        java.text.DateFormat.SHORT).format(java.util.Date(m.time)) else null,
                    m.status.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (detail.isNotEmpty()) text = if (text.toString() == m.text) m.text + "\n" + detail else m.text
            }
            setOnLongClickListener { messageActions(m, input, transport, items); true }
            background = GradientDrawable().apply { cornerRadii = corners; setColor(if (m.mine) accent else soft) }
        }
        val layout = LinearLayout.LayoutParams(-2, -2).apply { gravity = side; topMargin = if (first) dp(10) else dp(2) }
        if (m.reactions.isEmpty()) list.addView(message, layout)
        else {
            val stack = box().apply { gravity = if (m.mine) Gravity.START else Gravity.END }
            stack.addView(message, LinearLayout.LayoutParams(-2, -2))
            stack.addView(label(m.reactions.values.joinToString(" "), 16).apply {
                setOnClickListener { messageActions(m, input, transport, items) }
                contentDescription = m.reactions.entries.joinToString { "${it.key} ${it.value}" }
                background = pill(soft).apply { setStroke(dp(2), paper) }
                setPadding(dp(7), dp(3), dp(7), dp(3))
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = -dp(7) })
            list.addView(stack, layout)
        }
        m.parts.forEach { attachment(it, list, side) { messageActions(m, input, transport, items) } }
        val stamp = listOfNotNull(
            if (m.time > 0) android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(m.time)) else null,
            m.status.takeIf { m.mine && it.isNotBlank() }
        ).joinToString(", ")
        if ((last || m.status.startsWith("fail", true) || m.status.startsWith("sending", true)) && stamp.isNotEmpty()) {
            val pending = m.mine && m.status.startsWith("Sending", true)
            val failed = m.mine && m.status.startsWith("Failed", true)
            list.addView(label(if (pending) "Sending…  Check options" else if (failed) "Failed · Check options" else stamp,
                if (pending || failed) 13 else 11, if (pending || failed) accent else muted).apply {
                if (pending || failed) {
                    minimumHeight = dp(44)
                    gravity = Gravity.CENTER
                    setOnClickListener { messageActions(m, input, transport, items) }
                }
                setPadding(dp(8), dp(3), dp(8), 0)
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = side })
        }
    }
}

/** A multi-line message field. */
fun PhoneHomeActivity.messageField(hintText: String): EditText = field(hintText).apply {
    setSingleLine(false)
    maxLines = 5
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    background = pill(soft, 24)
    setPadding(dp(18), dp(12), dp(18), dp(12))
}

/** The round send button. It reads as off until there is text to send. */
fun PhoneHomeActivity.sendButton(action: () -> Unit) = ImageButton(this).apply {
    setImageDrawable(glyphDrawable("Send", onAccent, 22))
    scaleType = android.widget.ImageView.ScaleType.CENTER
    background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(accent)
    }, null)
    stateListAnimator = null
    contentDescription = "Send"
    setOnClickListener { action() }
}
fun View.ready(on: Boolean) { isEnabled = on; alpha = if (on) 1f else .38f }

fun PhoneHomeActivity.composer(input: EditText, send: View) = box(false).apply {
    gravity = Gravity.BOTTOM
    setPadding(0, dp(6), 0, dp(4))
    addView(input, flex().apply { rightMargin = dp(8) })
    addView(send, LinearLayout.LayoutParams(dp(48), dp(48)))
}

/** A row for the chat lists: avatar, title and time, then the preview. */
fun PhoneHomeActivity.chatRow(title: String, preview: String, time: String, action: () -> Unit) = box(false).apply {
    setPadding(dp(8), dp(10), dp(8), dp(10))
    minimumHeight = dp(72)
    background = ripple(pill(Color.TRANSPARENT, 16))
    isFocusable = true
    isClickable = true
    setOnClickListener { action() }
    addView(avatar(title), LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(14) })
    addView(box().apply {
        addView(box(false).apply {
            addView(label(title, 16).apply {
                setPadding(0, 0, 0, 0)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, flex())
            if (time.isNotBlank()) addView(label(time, 12, muted).apply { setPadding(dp(8), 0, 0, 0) })
        }, size())
        if (preview.isNotBlank()) addView(label(preview, 14, muted).apply {
            setPadding(0, dp(2), 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, size())
    }, flex())
}

/**
 * The Chats title and its source switch. "On this phone" is Google Messages notifications; "Desktop" is the optional
 * companion; MR chats opens the signed-in server app. Each path stays separate and named.
 */
fun PhoneHomeActivity.chatsTop(panel: LinearLayout, onDesktop: Boolean, toPhone: () -> Unit, toDesktop: () -> Unit, vararg actions: View) {
    val mr = button("MR chats") { server() }.apply {
        textSize = 14f
        minimumHeight = dp(40)
        minHeight = dp(40)
        setPadding(dp(14), 0, dp(14), 0)
        contentDescription = "Open MR chats on your server"
    }
    panel.addView(topBar("Chats", *actions, lead = mr), size())
    panel.addView(chipRow(
        chip("On this phone", !onDesktop) { if (onDesktop) toPhone() },
        chip("Desktop", onDesktop) { if (!onDesktop) toDesktop() }
    ), size())
}

/** A small centered line that says where these messages come from. */
fun PhoneHomeActivity.caption(text: String) = label(text, 12, muted).apply {
    gravity = Gravity.CENTER
    setPadding(dp(16), dp(2), dp(16), dp(6))
}

/** Pin a conversation to its newest bubble until the reader scrolls up into history.
 * Attach after addView. The viewport and its child resize independently for the IME and media.
 */
fun ScrollView.followLatest() {
    val messages = getChildAt(0) ?: return
    val slack = (24 * resources.displayMetrics.density).toInt()
    var following = true
    var scheduled = false
    fun update() {
        if (scheduled || !following) return
        scheduled = true
        doOnPreDraw {
            scheduled = false
            if (following) scrollTo(0, messages.bottom)
        }
    }
    setOnScrollChangeListener { _, _, y, _, _ ->
        // A resize can clamp the previous offset before the new viewport is ready.
        if (!isInLayout) following = messages.bottom - (height - paddingBottom) - y <= slack
    }
    val resize = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) update()
    }
    addOnLayoutChangeListener(resize)
    messages.addOnLayoutChangeListener(resize)
    update()
}

/** Scroll after measurement, without moving focus from the composer. */
fun ScrollView.toEnd() {
    doOnPreDraw { getChildAt(0)?.let { child -> scrollTo(0, child.bottom) } }
    invalidate()
}
