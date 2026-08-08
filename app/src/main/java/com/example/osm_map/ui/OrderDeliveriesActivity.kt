package com.example.osm_map.ui

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.osm_map.R
import com.example.osm_map.planning.DeliveryStatus
import com.example.osm_map.planning.PlanningManager
import com.example.osm_map.websocket.data.Trip
import com.example.osm_map.websocket.data.TripService

/**
 * Écran « Order deliveries » (mission navigation manuelle, étape 5).
 * Liste des livraisons du planning courant, réordonnable par drag & drop
 * (appui maintenu puis glisser). Chaque déplacement est sauvegardé
 * immédiatement via PlanningManager. Style de ligne : item_trip existant.
 */
class OrderDeliveriesActivity : AppCompatActivity() {

    private val items = mutableListOf<Trip>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Order deliveries"

        items.addAll(TripService.trips)

        val density = resources.displayMetrics.density
        val padding = (16 * density).toInt()

        val header = TextView(this).apply {
            text = "Maintenez et glissez verticalement pour changer l'ordre.\nGlissez sur le côté pour supprimer une livraison."
            setPadding(padding, padding, padding, padding / 2)
        }

        val emptyText = TextView(this).apply {
            text = "Aucune livraison dans le planning courant.\nUtilisez « Add delivery » sur la carte."
            setPadding(padding, padding, padding, padding)
            visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }

        val recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@OrderDeliveriesActivity)
            adapter = OrderAdapter()
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(emptyText)
            addView(recyclerView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            ))
        }
        setContentView(root)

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
                return true
            }

            /** Glissement latéral = suppression, avec confirmation. */
            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return
                val trip = items[position]

                AlertDialog.Builder(this@OrderDeliveriesActivity)
                    .setTitle("Supprimer la livraison ?")
                    .setMessage("« ${trip.name.ifBlank { trip.id }} » sera retirée du planning.")
                    .setPositiveButton("Supprimer") { _, _ ->
                        PlanningManager.removeDelivery(trip.id)
                        items.removeAt(position)
                        recyclerView.adapter?.notifyItemRemoved(position)
                        if (items.isEmpty()) emptyText.visibility = View.VISIBLE
                    }
                    .setNegativeButton("Annuler") { _, _ ->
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

    // ----------------------------------------------------------------
    // Adapter (même layout item_trip que la liste existante)
    // ----------------------------------------------------------------

    private inner class OrderAdapter : RecyclerView.Adapter<OrderAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val txtTripName: TextView = view.findViewById(R.id.txtTripName)
            val txtStatus: TextView   = view.findViewById(R.id.txtStatus)
            val txtClient: TextView   = view.findViewById(R.id.txtClient)
            val txtAddress: TextView  = view.findViewById(R.id.txtAddress)
            val txtPackage: TextView  = view.findViewById(R.id.txtPackage)
            val rowClient: View       = view.findViewById(R.id.rowClient)
            val rowAddress: View      = view.findViewById(R.id.rowAddress)
            val rowPackage: View      = view.findViewById(R.id.rowPackage)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_trip, parent, false)
            return ViewHolder(view)
        }

        @SuppressLint("SetTextI18n")
        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val trip = items[position]

            holder.txtTripName.text = "${position + 1}. ${trip.name.ifBlank { trip.id }}"

            val (statusLabel, statusColor, statusBg) = when (trip.status) {
                DeliveryStatus.SUCCEEDED -> Triple("Réussie",   0xFF22C55E.toInt(), 0xFFF0FDF4.toInt())
                DeliveryStatus.FAILED    -> Triple("Échouée",   0xFFEF4444.toInt(), 0xFFFEF2F2.toInt())
                else                     -> Triple("Planifiée", 0xFF9CA3AF.toInt(), 0xFFF9FAFB.toInt())
            }
            holder.txtStatus.text = statusLabel
            holder.txtStatus.setTextColor(statusColor)
            holder.txtStatus.backgroundTintList = ColorStateList.valueOf(statusBg)

            if (trip.clientName.isNotBlank()) {
                holder.rowClient.visibility = View.VISIBLE
                holder.txtClient.text = trip.clientName
            } else holder.rowClient.visibility = View.GONE

            if (trip.address.isNotBlank()) {
                holder.rowAddress.visibility = View.VISIBLE
                holder.txtAddress.text = trip.address
            } else holder.rowAddress.visibility = View.GONE

            if (trip.packageInfo.isNotBlank()) {
                holder.rowPackage.visibility = View.VISIBLE
                holder.txtPackage.text = trip.packageInfo
            } else holder.rowPackage.visibility = View.GONE
        }

        override fun getItemCount() = items.size
    }
}
