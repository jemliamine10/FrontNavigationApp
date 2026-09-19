package com.example.osm_map.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.toColorInt
import kotlin.random.Random

/**
 * Petit indicateur "j'écoute" en barres animées — remplace le spinner
 * générique de l'ancien écran de connexion pendant que le micro écoute
 * activement la réponse du chauffeur (voir LoginActivity.showListeningState()).
 *
 * Volontairement minimal (Canvas + ValueAnimator, pas de dépendance) --
 * même approche que AssistantAvatarView pour rester cohérent et ne rien
 * ajouter au bundle. Chaque barre a sa propre durée/phase aléatoire pour
 * ne pas avoir l'air d'un pattern mécanique répété.
 *
 * Respecte la même règle de sécurité conduite que le reste de l'écran :
 * n'anime QUE tant que start() a été appelé (état "écoute active"), et
 * s'arrête net sur stop() -- pas d'animation continue en arrière-plan.
 */
class VoiceWaveformView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val barPaint = Paint().apply {
        // Teal RouteMate (aligné sur login_waveform_bar / brand_on_dark
        // dans colors.xml, rebrand du 15/09/2026 -- remplace le bleu
        // #4FA3F7 d'origine).
        color = "#006166".toColorInt()
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(5f)
    }

    private val barCount = 5
    private val levels = FloatArray(barCount) { 0.25f }
    private val animators = mutableListOf<ValueAnimator>()
    private var running = false

    /** Démarre l'animation d'écoute (barres qui pulsent aléatoirement). */
    fun start() {
        if (running) return
        running = true
        visibility = VISIBLE
        for (i in 0 until barCount) {
            val duration = 420L + Random.nextLong(280L)
            val animator = ValueAnimator.ofFloat(0.2f, 1f).apply {
                this.duration = duration
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                startDelay = Random.nextLong(150L)
                addUpdateListener { a ->
                    levels[i] = a.animatedValue as Float
                    invalidate()
                }
            }
            animators.add(animator)
            animator.start()
        }
    }

    /** Coupe l'animation et ramène les barres à un état plat/reposé. */
    fun stop() {
        running = false
        animators.forEach { it.cancel() }
        animators.clear()
        for (i in 0 until barCount) levels[i] = 0.2f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val gap = dp(10f)
        val barWidth = (w - gap * (barCount - 1)) / barCount
        val centerY = h / 2f

        for (i in 0 until barCount) {
            val barHeight = (h * 0.9f) * levels[i]
            val cx = i * (barWidth + gap) + barWidth / 2f
            canvas.drawLine(cx, centerY - barHeight / 2f, cx, centerY + barHeight / 2f, barPaint)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // Évite de laisser tourner des ValueAnimator si la vue est détruite
        // pendant que l'écoute est active (ex. l'utilisateur quitte l'écran).
        stop()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        val h = dp(32f).toInt()
        setMeasuredDimension(w, h)
    }
}
