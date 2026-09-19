package com.example.osm_map.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import com.example.osm_map.R

/**
 * Colonne d'outils flottante, bord gauche de l'écran de conduite.
 *
 * ## Pourquoi une colonne, et pas une rangée
 *
 * La spec de mise en page demande des cibles de 76dp espacées de 23dp
 * (Google "Design for Driving", repris dans DESIGN.md). Quatre commandes
 * dans une rangée coûtent `4 x 76 + 3 x 23 = 373dp` de largeur utile —
 * avant les marges. La dalle cible fait 384dp de large (1080px @ 450dpi),
 * donc une rangée de quatre ne rentre pas, et un écran 360dp encore moins.
 * Ce n'est pas une question de goût : c'est de l'arithmétique.
 *
 * D'où le partage : la commande de CONDUITE (démarrer / arrêter
 * l'itinéraire) reste en bas, pleine largeur, dans `CockpitActionBar` ; les
 * trois commandes qu'on utilise **à l'arrêt** (ajouter un arrêt, la liste
 * des livraisons, les plannings) viennent ici, en colonne sur le bord
 * gauche, où la hauteur disponible est abondante. C'est aussi la répartition
 * de Google Maps : une barre en bas pour la course en cours, des boutons
 * ronds flottants sur un bord pour le reste.
 *
 * Le bord gauche plutôt que le droit : l'orbe (`AssistantAvatarView`) est
 * ancré en bas à droite et y reste — le bord droit est déjà son territoire.
 *
 * ## Mouvement (règle "docked" de DESIGN.md)
 *
 * Aucun. Pas d'apparition animée, pas de pulsation d'appel : ces trois
 * commandes ne sont pas des actions de conduite, rien ne justifie qu'elles
 * attirent l'oeil pendant que le véhicule roule. Seul le ripple au doigt
 * bouge, et il répond à un geste du chauffeur.
 */
class CockpitToolRail @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onAddStop: (() -> Unit)? = null
    var onOpenDeliveries: (() -> Unit)? = null
    var onOpenPlans: (() -> Unit)? = null

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    init {
        orientation = VERTICAL

        addTool(R.drawable.ic_add_stop, "Add a stop", isFirst = true) { onAddStop?.invoke() }
        addTool(R.drawable.ic_stop_list, "Deliveries", isFirst = false) { onOpenDeliveries?.invoke() }
        addTool(R.drawable.ic_plans, "Routes", isFirst = false) { onOpenPlans?.invoke() }
    }

    /**
     * Cible de 76x76dp, glyphe de 28dp centré, 23dp d'écart avec la
     * précédente. Le libellé n'est pas écrit sous l'icône : il passerait
     * sous le plancher de 16sp pour tenir dans 76dp de large. Il est porté
     * par `contentDescription` (lu par TalkBack) et par l'infobulle à
     * l'appui long.
     */
    private fun addTool(iconRes: Int, label: String, isFirst: Boolean, onClick: () -> Unit) {
        val button = ImageView(context).apply {
            setImageResource(iconRes)
            setColorFilter(ContextCompat.getColor(context, R.color.cockpit_text))
            background = ContextCompat.getDrawable(context, R.drawable.bg_tool_button)
            val pad = dp(24f)
            setPadding(pad, pad, pad, pad)
            contentDescription = label
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        TooltipCompat.setTooltipText(button, label)
        addView(button, LayoutParams(dp(76f), dp(76f)).apply {
            if (!isFirst) topMargin = dp(23f)
        })
    }
}
