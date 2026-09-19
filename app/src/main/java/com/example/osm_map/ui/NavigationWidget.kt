package com.example.osm_map.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import com.example.osm_map.R

/**
 * Bandeau de manoeuvre — la bande pleine largeur en haut de l'écran de
 * conduite, façon Google Maps.
 *
 * ## Ce qui change par rapport au carré 140x140dp
 *
 * L'ancienne version empilait quatre informations (icône, valeur de
 * distance, unité, nom de rue, ETA) dans un carré fixe de 140dp posé dans
 * le coin haut-gauche, en dessinant le nom de rue à `dp(11f)` et l'ETA à
 * `dp(10f)` — moins de la moitié du plancher de 16sp que tout le reste de
 * l'app respecte, et mesuré en dp, donc insensible au réglage de taille de
 * police du système. Concrètement : les deux lignes du bas n'étaient pas
 * lisibles d'un coup d'oeil en roulant, ce qui est le seul usage de cet
 * élément.
 *
 * Le bandeau reprend la hiérarchie de Google Maps, qui n'affiche que deux
 * choses en haut : **combien de mètres** avant la manoeuvre, et **quelle
 * manoeuvre / quelle rue**. La distance devient la valeur d'instrument
 * (34sp condensé, l'échelle "Instrument" de DESIGN.md), la rue passe à
 * 20sp, et l'icône de manoeuvre gagne un pastillage de 56dp qui la rend
 * identifiable à la périphérie du regard, sans avoir à lire.
 *
 * L'ETA ne vit plus ici : ce n'est pas une information de manoeuvre, et
 * elle était la ligne la plus écrasée du carré. Elle est remontée dans le
 * bloc ETA de `CockpitActionBar`, en 24sp.
 *
 * ## Typographie
 *
 * Les tailles sont maintenant en **sp** (via `TypedValue`), plus en dp :
 * l'ancienne version ignorait le réglage d'accessibilité "taille de
 * police" du système. La hauteur du bandeau s'adapte en conséquence
 * (`onMeasure` mesure le bloc de texte réel), donc un réglage à 130% ne
 * rogne pas le texte, il agrandit la bande.
 *
 * ## Mouvement (règle "docked" de DESIGN.md)
 *
 * Aucun. Le bandeau change de contenu à chaque tick GPS ; l'animer à
 * chaque changement serait exactement l'animation quasi-continue que la
 * note NHTSA interdit au volant. Le signal "nouvelle manoeuvre" existe
 * déjà et reste unique : l'anneau ponctuel de l'orbe
 * (`AssistantAvatarView.pulseManeuver()`), déclenché par MainActivity sur
 * un vrai changement de `current_step_index`. Deux signaux simultanés pour
 * le même événement disperseraient le mouvement au lieu de le coordonner.
 *
 * ## Hors périmètre (nécessiterait des données que le backend n'envoie pas)
 *
 * Le guidage de voies ("lane guidance") et un tracé coloré par le trafic
 * ne sont pas faisables ici : `NavigationUpdateResponse` ne transporte ni
 * les voies disponibles à la prochaine intersection, ni un quelconque
 * niveau de congestion par segment. Les inventer afficherait une
 * information fausse à un conducteur.
 */
class NavigationWidget @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var stepType: Int = 11
    private var distanceValue: String = ""
    private var distanceUnit: String = ""
    private var streetLine: String = ""

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun sp(v: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics
    )

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cockpit_scrim_solid)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = ContextCompat.getColor(context, R.color.cockpit_line)
    }
    private val puckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cockpit_raised)
    }

    /** Valeur d'instrument : la distance jusqu'à la manoeuvre. */
    private val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textSize = sp(34f)
        color = ContextCompat.getColor(context, R.color.cockpit_text)
    }

    /** Unité ("m" / "km") — même famille, taille secondaire, ton atténué. */
    private val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textSize = sp(20f)
        color = ContextCompat.getColor(context, R.color.cockpit_text_dim)
    }

    /** Rue / instruction : de la prose, donc pas la famille condensée. */
    private val streetPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textSize = sp(20f)
        color = ContextCompat.getColor(context, R.color.cockpit_text)
    }

    companion object {
        /**
         * Mapping direct chaîne-de-manoeuvre (ex. "turn-left", "arrive" --
         * même vocabulaire que RouteStepInfo.maneuver_type et
         * NavigationUpdateResponse.next_maneuver) -> icône, pour
         * TurnByTurnSheet qui affiche une icône par étape sans passer par
         * le type Int intermédiaire ci-dessous.
         *
         * Duplique volontairement le même mapping que
         * MainActivity.getManeuverTypeInt() + drawableForType() (juste en
         * dessous) plutôt que de les exposer/refactoriser en une seule
         * fonction partagée : chaque symbole R.drawable utilisé ici est
         * copié depuis drawableForType() ci-dessous, donc déjà connu pour
         * compiler dans ce fichier.
         */
        fun iconForManeuver(maneuver: String): Int = when (maneuver.lowercase()) {
            "turn-left" -> R.drawable.ic_turn_left
            "turn-right" -> R.drawable.ic_turn_right
            "turn-sharp-left" -> R.drawable.ic_sharp_left
            "turn-sharp-right" -> R.drawable.ic_sharp_right
            "turn-slight-left" -> R.drawable.ic_slight_left
            "turn-slight-right" -> R.drawable.ic_slight_right
            "straight" -> R.drawable.ic_straight
            "roundabout", "rotary" -> R.drawable.ic_roundabout_left
            "arrive" -> R.drawable.ic_destination
            "depart" -> R.drawable.ic_straight
            "keep-left", "stay-left" -> R.drawable.ic_keep_left
            "keep-right", "stay-right" -> R.drawable.ic_keep_right
            else -> R.drawable.ic_straight
        }
    }

    /**
     * Mapping ORS type → drawable. Inchangé : ces types viennent du
     * serveur de navigation, pas du design.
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
        8  -> R.drawable.ic_roundabout_exit
        9  -> R.drawable.ic_uturn_left
        10 -> R.drawable.ic_destination
        11 -> R.drawable.ic_straight           // départ
        12 -> R.drawable.ic_keep_left
        13 -> R.drawable.ic_keep_right
        else -> R.drawable.ic_straight
    }

    /**
     * @param type         ORS step type (0-13)
     * @param distanceM    distance jusqu'au prochain waypoint en mètres
     * @param streetName   nom de rue ORS (déjà filtré, "" si inconnu)
     * @param instruction  instruction complète ORS (repli si pas de nom)
     * @param exitNumber   numéro de sortie rond-point (type 7 uniquement)
     *
     * Le paramètre `eta` a disparu de cette signature : l'ETA est passée au
     * bloc ETA de CockpitActionBar (voir la note en tête de fichier). Les
     * trois appelants dans MainActivity ont été mis à jour.
     */
    fun update(
        type: Int,
        distanceM: Double,
        streetName: String,
        instruction: String,
        exitNumber: Int? = null
    ) {
        stepType = type

        // La valeur et l'unité sont dessinées séparément (tailles
        // différentes), donc découpées ici plutôt qu'au moment du dessin.
        val parts = formatDistance(distanceM).split(" ")
        distanceValue = parts.getOrElse(0) { "" }
        distanceUnit = parts.getOrElse(1) { "" }

        val previousLine = streetLine
        streetLine = when {
            type == 7 && exitNumber != null && streetName.isNotBlank() ->
                "Exit $exitNumber — $streetName"
            type == 7 && exitNumber != null ->
                "Exit $exitNumber"
            streetName.isNotBlank() -> streetName
            else -> instruction
        }

        // La hauteur du bandeau ne dépend que du nombre de lignes de texte
        // (une seule ici) et de la taille de police système : pas besoin de
        // relancer une passe de mesure à chaque tick GPS, sauf au tout
        // premier remplissage, quand on passe de "vide" à "du texte".
        if (previousLine.isBlank() != streetLine.isBlank()) {
            requestLayout()
        }
        invalidate()
    }

    private fun formatDistance(m: Double): String =
        if (m >= 1000) "${"%.1f".format(m / 1000)} km" else "${m.toInt()} m"

    private fun textBlockHeight(): Float {
        val vm = valuePaint.fontMetrics
        val sm = streetPaint.fontMetrics
        val valueHeight = -vm.ascent + vm.descent
        val streetHeight = -sm.ascent + sm.descent
        return valueHeight + dp(2f) + streetHeight
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Largeur : imposée par le parent (MATCH_PARENT dans MainActivity).
        val width = resolveSize(dp(360f).toInt(), widthMeasureSpec)

        // Hauteur : celle du bloc de texte réel, pas une constante. Un
        // réglage système "grandes polices" agrandit donc la bande au lieu
        // de rogner le nom de rue.
        val contentHeight = maxOf(textBlockHeight() + dp(36f), dp(104f))
        setMeasuredDimension(width, resolveSize(contentHeight.toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = dp(20f)
        val inset = dp(0.5f)

        // Fond : surface de chrome quasi opaque. Le fond de carte en
        // dessous est clair et change de contraste à chaque rue ; un
        // bandeau translucide y deviendrait illisible par endroits.
        canvas.drawRoundRect(RectF(0f, 0f, w, h), radius, radius, bgPaint)
        canvas.drawRoundRect(
            RectF(inset, inset, w - inset, h - inset), radius, radius, strokePaint
        )

        // Pastille d'icône : 56dp, alignée sur la marge de 16dp.
        val puckRadius = dp(28f)
        val puckCx = dp(16f) + puckRadius
        val puckCy = h / 2f
        canvas.drawCircle(puckCx, puckCy, puckRadius, puckPaint)

        val iconSize = dp(32f)
        val drawable = ContextCompat.getDrawable(context, drawableForType(stepType))
        if (drawable != null) {
            drawable.setTint(ContextCompat.getColor(context, R.color.brand_on_dark))
            drawable.setBounds(
                (puckCx - iconSize / 2f).toInt(),
                (puckCy - iconSize / 2f).toInt(),
                (puckCx + iconSize / 2f).toInt(),
                (puckCy + iconSize / 2f).toInt()
            )
            drawable.draw(canvas)
        }

        val textLeft = puckCx + puckRadius + dp(16f)
        val textRight = w - dp(16f)
        val available = textRight - textLeft
        if (available <= 0f) return

        val vm = valuePaint.fontMetrics
        val sm = streetPaint.fontMetrics
        val valueHeight = -vm.ascent + vm.descent
        val streetHeight = -sm.ascent + sm.descent
        val blockTop = (h - (valueHeight + dp(2f) + streetHeight)) / 2f

        // Ligne 1 : distance + unité, alignées sur la même ligne de base.
        val valueBaseline = blockTop - vm.ascent
        canvas.drawText(distanceValue, textLeft, valueBaseline, valuePaint)
        if (distanceUnit.isNotBlank()) {
            val valueWidth = valuePaint.measureText(distanceValue)
            canvas.drawText(
                distanceUnit, textLeft + valueWidth + dp(6f), valueBaseline, unitPaint
            )
        }

        // Ligne 2 : rue ou instruction, tronquée proprement plutôt que
        // coupée net au bord du bandeau.
        if (streetLine.isNotBlank()) {
            val streetBaseline = blockTop + valueHeight + dp(2f) - sm.ascent
            val line = TextUtils.ellipsize(
                streetLine, streetPaint, available, TextUtils.TruncateAt.END
            )
            canvas.drawText(line, 0, line.length, textLeft, streetBaseline, streetPaint)
        }
    }
}
