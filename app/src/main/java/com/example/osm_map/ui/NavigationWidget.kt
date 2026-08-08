package com.example.osm_map.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.toColorInt
import com.example.osm_map.R

class NavigationWidget @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var stepType: Int = 11
    private var distanceText: String = ""
    private var streetName: String = ""
    private var etaText: String = ""

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val bgPaint = Paint().apply {
        color = "#1565C0".toColorInt()
        isAntiAlias = true
    }
    private val textPaint = Paint().apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
    }
    private val unitPaint = Paint().apply {
        color = "#B3FFFFFF".toColorInt()
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
    }
    private val streetPaint = Paint().apply {
        color = "#E3F2FD".toColorInt()
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
    }
    private val etaPaint = Paint().apply {
        color = "#80FFFFFF".toColorInt()
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
    }

    init {
        textPaint.textSize = dp(20f)
        unitPaint.textSize = dp(13f)
        streetPaint.textSize = dp(11f)
        etaPaint.textSize = dp(10f)
    }

    /**
     * Mapping ORS type → drawable.
     * Icônes à créer : ic_roundabout_exit.xml, ic_destination.xml
     */
    private fun drawableForType(type: Int): Int = when (type) {
        0  -> R.drawable.ic_turn_left
        1  -> R.drawable.ic_turn_right
        2  -> R.drawable.ic_sharp_left
        3  -> R.drawable.ic_sharp_right
        4  -> R.drawable.ic_slight_left
        5  -> R.drawable.ic_slight_right
        6  -> R.drawable.ic_straight
        7  -> R.drawable.ic_roundabout_left    // entrée rond-point
        8  -> R.drawable.ic_roundabout_exit    // ❌ à créer
        9  -> R.drawable.ic_uturn_left
        10 -> R.drawable.ic_destination        // ❌ à créer
        11 -> R.drawable.ic_straight           // départ
        12 -> R.drawable.ic_keep_left
        13 -> R.drawable.ic_keep_right
        else -> R.drawable.ic_straight
    }

    /**
     * @param type         ORS step type (0-13)
     * @param distanceM    distance jusqu'au prochain waypoint en mètres
     * @param streetName   nom de rue ORS (déjà filtré, "" si inconnu)
     * @param instruction  instruction complète ORS (fallback si pas de nom)
     * @param eta          temps restant formaté ex. "12 min" ou "1h05min"
     * @param exitNumber   numéro de sortie rond-point (type 7 uniquement)
     */
    fun update(
        type: Int,
        distanceM: Double,
        streetName: String,
        instruction: String,
        eta: String,
        exitNumber: Int? = null
    ) {
        stepType = type
        distanceText = formatDistance(distanceM)
        etaText = eta

        this.streetName = when {
            type == 7 && exitNumber != null && streetName.isNotBlank() ->
                "Sortie $exitNumber — $streetName"
            type == 7 && exitNumber != null ->
                "Sortie $exitNumber"
            streetName.isNotBlank() -> streetName
            else -> instruction.take(28)
        }

        invalidate()
    }

    private fun formatDistance(m: Double): String =
        if (m >= 1000) "${"%.1f".format(m / 1000)} km" else "${m.toInt()} m"

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f

        // Fond arrondi
        canvas.drawRoundRect(RectF(0f, 0f, w, h), dp(16f), dp(16f), bgPaint)

        // Icône (zone haute ~50% de la hauteur)
        val iconSize = (minOf(w, h) * 0.46f).toInt()
        val iconTop = ((h * 0.50f - iconSize) / 2f).toInt().coerceAtLeast(dp(4f).toInt())
        val iconLeft = ((w - iconSize) / 2f).toInt()

        try {
            val drawable = ContextCompat.getDrawable(context, drawableForType(stepType))
            drawable?.let {
                it.setTint(Color.WHITE)
                canvas.drawBitmap(it.toBitmap(iconSize, iconSize), iconLeft.toFloat(), iconTop.toFloat(), null)
            }
        } catch (_: Exception) {}

        // Distance valeur
        val parts = distanceText.split(" ")
        canvas.drawText(parts[0], cx, h * 0.70f, textPaint)
        // Distance unité
        if (parts.size > 1) canvas.drawText(parts[1], cx, h * 0.81f, unitPaint)

        // Nom de rue
        if (streetName.isNotBlank()) {
            canvas.drawText(streetName, cx, h * 0.90f, streetPaint)
        }

        // ETA
        if (etaText.isNotBlank()) {
            canvas.drawText(etaText, cx, h * 0.97f, etaPaint)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sizePx = dp(140f).toInt()
        setMeasuredDimension(sizePx, sizePx)
    }
}