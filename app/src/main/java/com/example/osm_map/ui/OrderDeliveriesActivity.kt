package com.example.osm_map.ui

import android.graphics.Canvas
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.osm_map.R
import com.example.osm_map.planning.PlanningManager
import com.example.osm_map.websocket.data.Trip
import com.example.osm_map.websocket.data.TripService

/**
 * Réordonnancement de la tournée courante : glisser-déposer vertical,
 * balayage latéral pour retirer un arrêt. Chaque déplacement est sauvegardé
 * immédiatement via PlanningManager.
 *
 * Écran regardé à l'arrêt (préparer sa tournée), mais construit dans le
 * même chrome que la carte et la liste — voir activity_order_deliveries.xml
 * et la note de décision en tête de colors.xml. Il partage la ligne
 * `item_trip` et son rendu (DeliveryRowBinder) avec TripsListActivity :
 * le numéro d'arrêt qu'on manipule ici est le même que celui qu'on lit
 * là-bas.
 *
 * Mouvement : rien ne bouge sans le doigt du chauffeur. Le seul effet
 * visuel ajouté est le relief de la ligne saisie pendant un glisser (voir
 * onSelectedChanged), qui répond à son geste et disparaît avec lui.
 */
class OrderDeliveriesActivity : AppCompatActivity() {

    private val items = mutableListOf<Trip>()
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_order_deliveries)

        items.addAll(TripService.trips)

        recyclerView   = findViewById(R.id.recyclerView)
        emptyContainer = findViewById(R.id.emptyContainer)

        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }

        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = OrderAdapter()
        updateEmptyState()

        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun onMove(
                rv: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                PlanningManager.moveDelivery(from, to)
                val moved = items.removeAt(from)
                items.add(to, moved)
                rv.adapter?.notifyItemMoved(from, to)
                // Les numéros d'arrêt des lignes situées entre l'ancienne et
                // la nouvelle position ont changé : notifyItemMoved ne
                // relie que la ligne déplacée, donc la colonne de numéros
                // resterait fausse jusqu'au prochain recyclage. Elle était
                // déjà fausse avant cette passe, le numéro étant collé dans
                // la chaîne du nom ("1. Colis").
                rv.post { renumberVisibleRows() }
                return true
            }

            /**
             * Relief de la ligne saisie : elle quitte le fond de l'écran
             * pour la surface "soulevée" du chrome le temps du geste. Sans
             * ça, une ligne à plat glissant sur d'autres lignes à plat ne
             * se distingue pas de la liste qu'elle traverse — les cartes
             * de l'ancienne version portaient cette lecture toutes seules.
             */
            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState != ItemTouchHelper.ACTION_STATE_IDLE) {
                    viewHolder?.itemView?.setBackgroundColor(
                        ContextCompat.getColor(this@OrderDeliveriesActivity, R.color.cockpit_raised)
                    )
                }
            }

            override fun clearView(rv: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(rv, viewHolder)
                viewHolder.itemView.setBackgroundColor(
                    ContextCompat.getColor(this@OrderDeliveriesActivity, R.color.cockpit_bg)
                )
                viewHolder.itemView.alpha = 1f
            }

            /**
             * Le balayage fait disparaître la ligne en fondu : l'intention
             * ("je retire cet arrêt") est lisible avant même de lâcher, et
             * c'est le geste du chauffeur qui pilote l'opacité, image par
             * image.
             */
            override fun onChildDraw(
                canvas: Canvas,
                rv: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
                    val travel = kotlin.math.abs(dX) / viewHolder.itemView.width.toFloat()
                    viewHolder.itemView.alpha = 1f - travel.coerceIn(0f, 0.7f)
                }
                super.onChildDraw(canvas, rv, viewHolder, dX, dY, actionState, isCurrentlyActive)
            }

            /** Glissement latéral = suppression, avec confirmation. */
            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return
                val trip = items[position]

                AlertDialog.Builder(this@OrderDeliveriesActivity)
                    .setTitle("Remove this stop?")
                    .setMessage("\"${trip.name.ifBlank { trip.id }}\" will be removed from the route.")
                    .setPositiveButton("Remove") { _, _ ->
                        PlanningManager.removeDelivery(trip.id)
                        items.removeAt(position)
                        recyclerView.adapter?.notifyItemRemoved(position)
                        recyclerView.post { renumberVisibleRows() }
                        updateEmptyState()
                    }
                    .setNegativeButton("Keep it") { _, _ ->
                        recyclerView.adapter?.notifyItemChanged(position)
                    }
                    .setOnCancelListener {
                        recyclerView.adapter?.notifyItemChanged(position)
                    }
                    .show()
            }
        })
        touchHelper.attachToRecyclerView(recyclerView)
    }

    /**
     * Relit le numéro d'arrêt de chaque ligne visible après un déplacement
     * ou une suppression, sans rebinder toute la liste (ce qui couperait le
     * geste en cours).
     */
    private fun renumberVisibleRows() {
        val manager = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val first = manager.findFirstVisibleItemPosition()
        val last = manager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return
        for (position in first..last) {
            if (position !in items.indices) continue
            val holder = recyclerView.findViewHolderForAdapterPosition(position) ?: continue
            DeliveryRowBinder.bind(holder.itemView, items[position], position)
        }
    }

    private fun updateEmptyState() {
        val empty = items.isEmpty()
        emptyContainer.visibility = if (empty) View.VISIBLE else View.GONE
        recyclerView.visibility = if (empty) View.GONE else View.VISIBLE
    }

    // ----------------------------------------------------------------
    // Adapter (même ligne item_trip que la liste de consultation)
    // ----------------------------------------------------------------

    private inner class OrderAdapter : RecyclerView.Adapter<OrderAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_trip, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            DeliveryRowBinder.bind(holder.itemView, items[position], position)
        }

        override fun getItemCount() = items.size
    }
}
