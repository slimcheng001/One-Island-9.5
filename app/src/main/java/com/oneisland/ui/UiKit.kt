package com.oneisland.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.oneisland.core.events.IslandEventType
import com.oneisland.core.events.OrderProgress
import com.oneisland.core.tasks.BrandResolver
import com.oneisland.ui.IslandColors.alpha

/** Shared visual language for the app and the floating island. */
object IslandColors {
    val BG: Int = 0xFF070A14.toInt()
    val BG_DEEP: Int = 0xFF04060D.toInt()
    val SURFACE: Int = 0xFF111726.toInt()
    val SURFACE_HIGH: Int = 0xFF1A2236.toInt()
    val SURFACE_SOFT: Int = 0xFF151C2E.toInt()
    val CARD: Int = 0xFF141B2C.toInt()
    val CARD_HIGH: Int = 0xFF1C263C.toInt()
    val PRIMARY: Int = 0xFF4B8BFF.toInt()
    val PRIMARY_DEEP: Int = 0xFF2E5BFF.toInt()
    val CYAN: Int = 0xFF4CE3FF.toInt()
    val VIOLET: Int = 0xFF8B6DFF.toInt()
    val TEXT: Int = 0xFFF4F7FF.toInt()
    val TEXT_SECONDARY: Int = 0xFF9AA8C7.toInt()
    val TEXT_TERTIARY: Int = 0xFF6F7D9C.toInt()
    val SUCCESS: Int = 0xFF35D07F.toInt()
    val WARNING: Int = 0xFFFFB84D.toInt()
    val DANGER: Int = 0xFFFF5C7A.toInt()
    val BORDER: Int = 0xFF232D46.toInt()
    val TRACK: Int = 0xFF242E48.toInt()

    fun alpha(color: Int, fraction: Float): Int {
        val a = (Color.alpha(color) * fraction.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    fun argb(argb: Long): Int = argb.toInt()
}

object Ui {
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun rounded(
        color: Int,
        radiusPx: Float,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthPx: Float = 0f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = radiusPx
        if (strokeWidthPx > 0f) setStroke(strokeWidthPx.toInt().coerceAtLeast(1), strokeColor)
    }

    fun gradient(
        colors: IntArray,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR,
        radiusPx: Float,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthPx: Float = 0f
    ): GradientDrawable = GradientDrawable(orientation, colors).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        if (strokeWidthPx > 0f) setStroke(strokeWidthPx.toInt().coerceAtLeast(1), strokeColor)
    }

    fun ripple(bg: Drawable, rippleColor: Int = 0x33FFFFFF): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null)

    fun clickableBackground(
        context: Context,
        normal: Drawable,
        rippleColor: Int = 0x33FFFFFF
    ): Drawable = ripple(normal, rippleColor)

    fun typeface(weight: String): Typeface = when (weight) {
        "light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
        "medium" -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
        "bold" -> Typeface.create("sans-serif", Typeface.BOLD)
        "black" -> Typeface.create("sans-serif-black", Typeface.NORMAL)
        "mono" -> Typeface.create("monospace", Typeface.BOLD)
        else -> Typeface.create("sans-serif", Typeface.NORMAL)
    }

    fun textView(
        context: Context,
        value: CharSequence,
        sizeSp: Float,
        color: Int = IslandColors.TEXT,
        weight: String = "normal",
        maxLines: Int = Int.MAX_VALUE,
        lineSpacingMultiplier: Float = 1.05f,
        letterSpacing: Float = 0f
    ): TextView = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = Ui.typeface(weight)
        includeFontPadding = false
        setLineSpacing(0f, lineSpacingMultiplier)
        if (letterSpacing != 0f) this.letterSpacing = letterSpacing
        if (maxLines != Int.MAX_VALUE) {
            this.maxLines = maxLines
            ellipsize = TextUtils.TruncateAt.END
        }
    }

    fun iconView(
        context: Context,
        iconRes: Int,
        tint: Int = IslandColors.TEXT,
        sizeDp: Int = 24,
        paddingDp: Int = 0
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = null
        if (paddingDp > 0) {
            val p = dp(context, paddingDp)
            setPadding(p, p, p, p)
        }
    }

    fun iconButton(
        context: Context,
        iconRes: Int,
        tint: Int = IslandColors.TEXT,
        bgColor: Int = IslandColors.SURFACE_HIGH,
        sizeDp: Int = 38,
        iconDp: Int = 19,
        rippleColor: Int = 0x33FFFFFF,
        contentDescription: String? = null,
        onClick: () -> Unit
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = ripple(
            rounded(bgColor, dp(context, sizeDp / 2f).toFloat(), alpha(IslandColors.TEXT, 0.08f), dp(context, 1).toFloat()),
            rippleColor
        )
        this.contentDescription = contentDescription
        setOnClickListener { onClick() }
    }.also {
        // Padding is applied through a padded foreground effect; keep the icon compact.
        val p = dp(context, (sizeDp - iconDp) / 2)
        it.setPadding(p, p, p, p)
    }

    fun pill(
        context: Context,
        value: CharSequence,
        textColor: Int = IslandColors.TEXT,
        bgColor: Int = IslandColors.SURFACE_HIGH,
        sizeSp: Float = 11f,
        paddingH: Int = 10,
        paddingV: Int = 5,
        weight: String = "medium",
        strokeColor: Int = Color.TRANSPARENT
    ): TextView = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(textColor)
        typeface = Ui.typeface(weight)
        includeFontPadding = false
        gravity = Gravity.CENTER
        background = rounded(bgColor, dp(context, 999).toFloat(), strokeColor, dp(context, 1).toFloat())
        setPadding(dp(context, paddingH), dp(context, paddingV), dp(context, paddingH), dp(context, paddingV))
    }

    fun divider(context: Context, color: Int = IslandColors.BORDER): View =
        View(context).apply {
            setBackgroundColor(color)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 1))
        }

    fun spacer(context: Context, heightDp: Int): View =
        View(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, heightDp))
        }

    fun linearParams(
        context: Context,
        widthDp: Int,
        heightDp: Int,
        weight: Float = 0f,
        marginTopDp: Int = 0,
        marginBottomDp: Int = 0,
        marginStartDp: Int = 0,
        marginEndDp: Int = 0
    ): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        if (widthDp == MATCH_PARENT) ViewGroup.LayoutParams.MATCH_PARENT else dp(context, widthDp),
        if (heightDp == MATCH_PARENT) ViewGroup.LayoutParams.MATCH_PARENT else dp(context, heightDp),
        weight
    ).apply {
        topMargin = dp(context, marginTopDp)
        bottomMargin = dp(context, marginBottomDp)
        marginStart = dp(context, marginStartDp)
        marginEnd = dp(context, marginEndDp)
    }

    const val MATCH_PARENT = -1
    const val WRAP_CONTENT = -2

    fun clipToCircle(view: View) {
        view.clipToOutline = true
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
    }

    fun clipToRounded(view: View, radiusPx: Float) {
        view.clipToOutline = true
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
    }
}

/** Loads real launcher icons, with a branded monogram fallback. */
object AppIcons {
    private val cache = LruCache<String, Drawable>(64)

    fun load(context: Context, packageName: String): Drawable? = runCatching {
        cache.get(packageName) ?: context.packageManager.getApplicationIcon(packageName).also {
            cache.put(packageName, it)
        }
    }.getOrNull()

    fun avatar(
        context: Context,
        packageName: String,
        label: String,
        sizeDp: Int = 36
    ): View {
        val icon = load(context, packageName)
        return if (icon != null) {
            ImageView(context).apply {
                setImageDrawable(icon)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = label
                background = Ui.rounded(IslandColors.alpha(IslandColors.TEXT, 0.04f), Ui.dp(context, sizeDp).toFloat())
                setPadding(Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2), Ui.dp(context, 2))
                Ui.clipToRounded(this, Ui.dp(context, sizeDp * 0.30f).toFloat())
            }
        } else {
            val brand = BrandResolver.resolve(packageName, label)
            TextView(context).apply {
                text = brand.mark
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp * 0.42f)
                setTextColor(IslandColors.TEXT)
                typeface = Ui.typeface("bold")
                includeFontPadding = false
                gravity = Gravity.CENTER
                contentDescription = label
                background = Ui.rounded(
                    IslandColors.alpha(IslandColors.argb(brand.accentArgb), 0.28f),
                    Ui.dp(context, sizeDp).toFloat(),
                    IslandColors.alpha(IslandColors.argb(brand.accentArgb), 0.65f),
                    Ui.dp(context, 1).toFloat()
                )
            }
        }
    }
}

object EventUi {
    fun typeColor(type: IslandEventType): Int = when (type) {
        IslandEventType.ORDER -> IslandColors.WARNING
        IslandEventType.DELIVERY -> IslandColors.SUCCESS
        IslandEventType.PICKUP -> IslandColors.CYAN
        IslandEventType.MUSIC -> IslandColors.VIOLET
        IslandEventType.NAVIGATION -> IslandColors.PRIMARY
        IslandEventType.GENERAL -> IslandColors.TEXT_SECONDARY
    }

    fun typeIcon(type: IslandEventType): Int = when (type) {
        IslandEventType.ORDER -> com.oneisland.R.drawable.ic_order
        IslandEventType.DELIVERY -> com.oneisland.R.drawable.ic_order
        IslandEventType.PICKUP -> com.oneisland.R.drawable.ic_ticket
        IslandEventType.MUSIC -> com.oneisland.R.drawable.ic_music
        IslandEventType.NAVIGATION -> com.oneisland.R.drawable.ic_nav
        IslandEventType.GENERAL -> com.oneisland.R.drawable.ic_bell
    }

    fun statusColor(progress: OrderProgress): Int = when (progress) {
        OrderProgress.READY_FOR_PICKUP -> IslandColors.SUCCESS
        OrderProgress.CANCELLED -> IslandColors.DANGER
        OrderProgress.PICKED_UP, OrderProgress.DELIVERED -> IslandColors.TEXT_SECONDARY
        OrderProgress.UNKNOWN -> IslandColors.TEXT_TERTIARY
        else -> IslandColors.WARNING
    }

    fun closeReasonLabel(reason: com.oneisland.core.events.CloseReason?): String = when (reason) {
        com.oneisland.core.events.CloseReason.COMPLETED -> "已完成"
        com.oneisland.core.events.CloseReason.DISMISSED -> "已关闭"
        com.oneisland.core.events.CloseReason.EXPIRED -> "已过期"
        com.oneisland.core.events.CloseReason.NOTIFICATION_REMOVED -> "通知已清除"
        null -> "已结束"
    }

    fun closeReasonColor(reason: com.oneisland.core.events.CloseReason?): Int = when (reason) {
        com.oneisland.core.events.CloseReason.COMPLETED -> IslandColors.SUCCESS
        com.oneisland.core.events.CloseReason.EXPIRED -> IslandColors.TEXT_TERTIARY
        com.oneisland.core.events.CloseReason.NOTIFICATION_REMOVED -> IslandColors.TEXT_SECONDARY
        else -> IslandColors.TEXT_SECONDARY
    }
}
