package com.example.osm_map.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.osm_map.R

/**
 * Barre d'actions flottante, bas de l'écran de conduite.
 *
 * ## Ce qui change
 *
 * Elle occupait sa propre rangée SOUS la carte, et contenait quatre
 * commandes de largeur contrainte. Elle flotte maintenant au-dessus de la
 * carte (la carte va jusqu'en bas de la dalle), et ne garde que ce qui sert
 * pendant que le véhicule roule :
 *
 *  - le **bloc ETA** (ex-`tripSummaryBar`), remonté à 24sp condensé — il
 *    était coincé à `dp(10f)` dans le carré de manoeuvre, la plus petite
 *    ligne de l'écran pour une des deux informations que le chauffeur
 *    regarde le plus ;
 *  - la commande de conduite **Démarrer / Arrêter**, pleine largeur.
 *
 * Les trois commandes d'arrêt (ajouter, livraisons, plannings) sont parties
 * dans `CockpitToolRail`, en colonne sur le bord gauche : quatre cibles de
 * 76dp espacées de 23dp demandent 373dp de largeur utile, la dalle en fait
 * 384 au total. Voir la note d'arithmétique dans `CockpitToolRail`.
 *
 * Pleine largeur rend au libellé son mot complet : la version précédente
 * avait dû se replier sur "Start" faute de place, elle affiche de nouveau
 * "Start route".
 *
 * ## Deux lignes, pas deux colonnes
 *
 * L'ETA et la commande sont empilées plutôt que côte à côte parce que la
 * ligne secondaire ("3 stops after this one · route ends 18:20") mesure
 * ~250dp à 16sp : en colonne, elle serait tronquée sur la dalle cible.
 * Empilées, chacune a la largeur entière.
 *
 * ## Mouvement (règle "docked" de DESIGN.md)
 *
 * Aucun mouvement propre. La bascule Démarrer/Arrêter ne s'anime pas, il
 * n'y a pas de pulsation d'appel, et les mises à jour de l'ETA à chaque
 * tick GPS ne rejouent rien. La seule animation de la zone reste la montée
 * unique du bloc ETA quand il apparaît (jouée par MainActivity.
 * showRouteRail(), sur un changement d'état provoqué par le chauffeur).
 */
class CockpitActionBar @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    /**
     * Bloc ETA. Exposé parce que MainActivity pilote sa visibilité et son
     * animation d'apparition (voir `showRouteRail`), comme il le faisait
     * quand `tripSummaryBar` était une vue flottante indépendante.
     */
    val etaBlock: LinearLayout

    private val etaPrimary: TextView
    private val etaSecondary: TextView
    private val primaryIcon: ImageView
    private val primaryLabel: TextView
    private val primarySlab: LinearLayout

    /** Actions : branchées par MainActivity. */
    var onToggleRoute: (() -> Unit)? = null
    var onOpenDirections: (() -> Unit)? = null

    private fun dp(v: Float) = (v * resources.displayMetrics.density)

    init {
        orientation = VERTICAL
        background = ContextCompat.getDrawable(context, R.drawable.bg_floating_bar)
        setPadding(dp(16f).toInt(), dp(12f).toInt(), dp(16f).toInt(), dp(12f).toInt())
        // La barre flotte sur la carte : sans ça, un tap qui rate le bouton
        // traverserait jusqu'à la carte et déplacerait la caméra.
        isClickable = true

        etaPrimary = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.cockpit_text))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        etaSecondary = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setTextColor(ContextCompat.getColor(context, R.color.cockpit_text_dim))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = GONE
        }
        etaBlock = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = GONE
            // Même geste que le bandeau de manoeuvre : taper l'ETA ouvre la
            // liste complète virage-par-virage.
            isClickable = true
            setOnClickListener { onOpenDirections?.invoke() }
            addView(etaPrimary)
            addView(etaSecondary)
        }
        addView(
            etaBlock,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                // 23dp entre deux cibles tactiles (le bloc ETA est
                // cliquable, la dalle aussi).
                bottomMargin = dp(23f).toInt()
            }
        )

        primaryIcon = ImageView(context).apply {
            layoutParams = LayoutParams(dp(24f).toInt(), dp(24f).toInt()).apply {
                marginEnd = dp(12f).toInt()
            }
        }
        primaryLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        primarySlab = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(76f).toInt()
            isClickable = true
            setOnClickListener { onToggleRoute?.invoke() }
            addView(primaryIcon)
            addView(primaryLabel)
        }
        addView(
            primarySlab,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        setNavigating(false)
    }

    /**
     * Renseigne l'ETA. `secondary` est le reste de la tournée (arrêts
     * suivants), absent quand c'est la dernière livraison ou quand le
     * serveur n'a pas pu calculer le total — dans ce cas la ligne disparaît
     * au lieu d'afficher un tiret.
     *
     * N'allume pas le bloc lui-même : MainActivity le fait, pour pouvoir
     * jouer l'animation d'apparition une seule fois (voir showRouteRail).
     */
    fun setEta(primary: String, secondary: String?) {
        etaPrimary.text = primary
        if (secondary.isNullOrBlank()) {
            etaSecondary.visibility = GONE
        } else {
            etaSecondary.text = secondary
            etaSecondary.visibility = VISIBLE
        }
    }

    /** Masque le bloc ETA (navigation arrêtée, arrivée, fin de tournée). */
    fun hideEta() {
        etaBlock.visibility = GONE
    }

    /**
     * Bascule l'action principale entre "démarrer" et "arrêter". Appelée
     * par MainActivity à chaque changement réel d'état de navigation (route
     * tracée, arrivée, fin de tournée, pause) — l'état affiché suit celui
     * du serveur, il n'est pas deviné au moment du tap.
     *
     * Démarrer est une dalle pleine en couleur d'accent ; arrêter est la
     * même dalle en surface neutre. Arrêter doit rester trouvable sans
     * devenir l'invitation la plus forte de l'écran — et ce n'est pas une
     * action destructrice, donc pas de rouge.
     */
    fun setNavigating(navigating: Boolean) {
        val accent = ContextCompat.getColor(context, R.color.brand_on_dark)
        val raised = ContextCompat.getColor(context, R.color.cockpit_raised)
        val onAccent = ContextCompat.getColor(context, R.color.cockpit_bg)
        val onRaised = ContextCompat.getColor(context, R.color.cockpit_text)

        primarySlab.background = GradientDrawable().apply {
            cornerRadius = dp(16f)
            setColor(if (navigating) raised else accent)
        }
        primaryIcon.setImageResource(
            if (navigating) R.drawable.ic_route_stop else R.drawable.ic_route_start
        )
        primaryIcon.setColorFilter(if (navigating) onRaised else onAccent)
        primaryLabel.text = if (navigating) "Stop route" else "Start route"
        primaryLabel.setTextColor(if (navigating) onRaised else onAccent)
        primarySlab.contentDescription = primaryLabel.text
    }
}
