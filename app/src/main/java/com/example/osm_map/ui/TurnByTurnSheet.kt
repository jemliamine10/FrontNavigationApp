package com.example.osm_map.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.osm_map.R
import com.example.osm_map.websocket.RouteStepInfo
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Liste complète des instructions virage-par-virage, façon Google Maps --
 * ouverte en tapant sur navigationWidget ou tripSummaryBar (voir
 * MainActivity.showTurnByTurnSheet()).
 *
 * Choix d'implémentation : un `BottomSheetDialog` (Material) plutôt qu'un
 * panneau ancré en permanence via CoordinatorLayout+BottomSheetBehavior
 * (l'option initialement envisagée, "reste ancré comme Google Maps"). Deux
 * raisons concrètes à ce changement, pas juste une simplification par
 * confort :
 *  1. L'écran principal (MainActivity) construit tout son layout par code
 *     autour d'un simple FrameLayout, pas d'un CoordinatorLayout -- migrer
 *     vers CoordinatorLayout pour ancrer un panneau en permanence aurait
 *     touché la hiérarchie de vues qui porte déjà navigationWidget,
 *     tripSummaryBar et assistantAvatar, sans pouvoir compiler le résultat
 *     dans cet environnement pour vérifier qu'aucun des trois ne casse.
 *  2. Impossible de consulter le fichier build.gradle du projet depuis cet
 *     environnement (non transmis) pour confirmer que
 *     androidx.coordinatorlayout est bien résolu comme dépendance.
 *     `BottomSheetDialog`, lui, fait partie de com.google.android.material
 *     -- la même bibliothèque déjà utilisée ailleurs dans MainActivity
 *     (BottomNavigationView) -- donc son usage ici n'ajoute AUCUNE
 *     nouvelle dépendance à vérifier.
 * Résultat pratique pour le chauffeur : taper sur le widget de guidage (ou
 * le bandeau "reste de la tournée") ouvre la liste complète, qu'on peut
 * ensuite faire glisser vers le bas (ou taper à côté) pour la refermer --
 * proche de l'esprit "panneau extensible" demandé, juste déclenché par un
 * tap plutôt que toujours partiellement visible à l'écran. Peut être
 * remplacé plus tard par un panneau ancré en permanence si ces deux points
 * sont levés.
 *
 * Mise à jour en direct : tant que la feuille est affichée,
 * updateCurrentIndex() (appelée depuis MainActivity.handleNavigationUpdate
 * à chaque navigation_update) fait défiler et surligne l'étape courante
 * sans fermer/rouvrir la feuille.
 */
class TurnByTurnSheet(context: Context) {

    private val dialog = BottomSheetDialog(context)
    private val adapter = StepAdapter()
    private val recyclerView: RecyclerView

    init {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        // Chrome cockpit : cette feuille s'ouvre PAR-DESSUS la carte, en
        // conduite, d'un tap sur la carte de manoeuvre. Elle etait ecrite
        // en noir sur blanc implicite (Color.BLACK, Color.DKGRAY, surlignage
        // #E3F2FD) -- invisible depuis que le theme de l'app est sombre, et
        // eblouissante de nuit avant ca.
        val title = TextView(context).apply {
            text = "Directions"
            setTextColor(ContextCompat.getColor(context, R.color.cockpit_text))
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textSize = 24f
            setPadding(dp(20), dp(20), dp(20), dp(12))
        }
        recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@TurnByTurnSheet.adapter
            setPadding(0, 0, 0, dp(16))
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.cockpit_surface))
            addView(title)
            addView(
                recyclerView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    // Hauteur fixe raisonnable plutôt que WRAP_CONTENT --
                    // laisse le RecyclerView défiler en interne pour un
                    // itinéraire à beaucoup d'étapes, sans dépendre d'un
                    // comportement de drag-to-resize du BottomSheetDialog
                    // qu'on ne peut pas vérifier visuellement ici.
                    dp(420)
                )
            )
        }
        dialog.setContentView(container)
    }

    /** Remplace la liste complète (nouvel itinéraire ou recalcul). */
    fun updateSteps(steps: List<RouteStepInfo>, currentIndex: Int) {
        adapter.submit(steps, currentIndex)
        if (dialog.isShowing) scrollToCurrent(currentIndex)
    }

    /** Avance juste l'étape courante surlignée (tick GPS), sans changer la liste. */
    fun updateCurrentIndex(currentIndex: Int) {
        adapter.setCurrentIndex(currentIndex)
        if (dialog.isShowing) scrollToCurrent(currentIndex)
    }

    private fun scrollToCurrent(index: Int) {
        val last = adapter.itemCount - 1
        if (last < 0) return
        recyclerView.scrollToPosition(index.coerceIn(0, last))
    }

    fun show() {
        if (!dialog.isShowing) dialog.show()
    }

    /**
     * Ferme la feuille si elle est ouverte. Ajouté (2026-09-18) pour la
     * commande vocale "show me the map"/"recenter" : sans ça, recentrer la
     * carte en dessous ne se voyait pas puisque cette feuille la recouvrait
     * encore -- voir MainActivity.onRecenter.
     */
    fun dismiss() {
        if (dialog.isShowing) dialog.dismiss()
    }

    fun isShowing(): Boolean = dialog.isShowing

    private class StepAdapter : RecyclerView.Adapter<StepAdapter.ViewHolder>() {
        private var steps: List<RouteStepInfo> = emptyList()
        private var currentIndex: Int = 0

        fun submit(newSteps: List<RouteStepInfo>, newCurrentIndex: Int) {
            steps = newSteps
            currentIndex = newCurrentIndex
            notifyDataSetChanged()
        }

        fun setCurrentIndex(index: Int) {
            val old = currentIndex
            currentIndex = index
            if (old in steps.indices) notifyItemChanged(old)
            if (currentIndex in steps.indices) notifyItemChanged(currentIndex)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val density = parent.context.resources.displayMetrics.density
            fun dp(v: Int) = (v * density).toInt()

            val icon = ImageView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                    marginEnd = dp(14)
                }
            }
            // 17sp / 16sp : la feuille peut etre consultee a l'arret, mais
            // elle s'ouvre depuis la carte en conduite -- meme plancher de
            // lisibilite que le reste du chrome (voir themes.xml).
            val instructionText = TextView(parent.context).apply { textSize = 17f }
            val distanceText = TextView(parent.context).apply {
                textSize = 16f
                typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                setTextColor(ContextCompat.getColor(context, R.color.cockpit_text_dim))
            }
            val texts = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(instructionText)
                addView(distanceText)
            }
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20), dp(16), dp(20), dp(16))
                addView(icon)
                addView(texts)
            }
            return ViewHolder(row, icon, instructionText, distanceText)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val step = steps[position]
            val isCurrent = position == currentIndex

            holder.instructionText.text = step.instruction
            holder.distanceText.text = formatStepDistance(step.distance_m)
            holder.icon.setImageResource(NavigationWidget.iconForManeuver(step.maneuver_type))

            // L'etape courante est la seule ligne en couleur d'accent, sur
            // la surface "soulevee" du chrome -- l'oeil la trouve sans lire,
            // ce qui est tout l'interet d'ouvrir cette liste en roulant.
            val context = holder.row.context
            val accent = ContextCompat.getColor(context, R.color.brand_on_dark)
            val plain = ContextCompat.getColor(context, R.color.cockpit_text)
            holder.icon.setColorFilter(if (isCurrent) accent else plain)
            holder.instructionText.typeface =
                if (isCurrent) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            holder.instructionText.setTextColor(if (isCurrent) accent else plain)
            holder.row.setBackgroundColor(
                if (isCurrent) ContextCompat.getColor(context, R.color.cockpit_raised)
                else Color.TRANSPARENT
            )
        }

        override fun getItemCount(): Int = steps.size

        class ViewHolder(
            val row: LinearLayout,
            val icon: ImageView,
            val instructionText: TextView,
            val distanceText: TextView
        ) : RecyclerView.ViewHolder(row)
    }
}

private fun formatStepDistance(m: Double): String =
    if (m >= 1000) "${"%.1f".format(m / 1000)} km" else "${m.toInt()} m"
