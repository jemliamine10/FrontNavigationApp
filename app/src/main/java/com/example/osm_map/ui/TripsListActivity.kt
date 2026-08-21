package com.example.osm_map.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.osm_map.R
import com.example.osm_map.websocket.data.Trip
import com.example.osm_map.websocket.data.TripService

class TripsListActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyContainer: LinearLayout
    private lateinit var txtCount: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trips_list)

        recyclerView   = findViewById(R.id.recyclerView)
        emptyContainer = findViewById(R.id.emptyContainer)
        txtCount       = findViewById(R.id.txtCount)

        recyclerView.layoutManager = LinearLayoutManager(this)

        loadTrips()
        TripService.onTripsUpdated = { loadTrips() }
    }

    private fun loadTrips() {
        val trips = TripService.trips
        txtCount.text = trips.size.toString()
        if (trips.isEmpty()) {
            emptyContainer.visibility = View.VISIBLE
            recyclerView.visibility   = View.GONE
        } else {
            emptyContainer.visibility = View.GONE
            recyclerView.visibility   = View.VISIBLE
            recyclerView.adapter = TripAdapter(trips)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        TripService.onTripsUpdated = null
    }

    // ----------------------------------------------------------------
    // RecyclerView Adapter
    // ----------------------------------------------------------------

    private inner class TripAdapter(private val trips: List<Trip>) :
        RecyclerView.Adapter<TripAdapter.ViewHolder>() {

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

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val trip = trips[position]

            holder.txtTripName.text = trip.name.ifBlank { trip.id }

            // Statut badge
            val (statusLabel, statusColor, statusBg) = when (trip.status.lowercase()) {
                "delivered", "delivered_successfully", "success" -> Triple("Livré",       0xFF22C55E.toInt(), 0xFFF0FDF4.toInt())
                "failed", "delivery_failure", "failure"          -> Triple("Échoué",      0xFFEF4444.toInt(), 0xFFFEF2F2.toInt())
                "in_progress", "delivering", "navigating"         -> Triple("En cours",    0xFF3B82F6.toInt(), 0xFFEFF6FF.toInt())
                else                                              -> Triple("En attente",  0xFF9CA3AF.toInt(), 0xFFF9FAFB.toInt())
            }
            holder.txtStatus.text = statusLabel
            holder.txtStatus.setTextColor(statusColor)
            holder.txtStatus.backgroundTintList = ColorStateList.valueOf(statusBg)

            // Client
            if (trip.clientName.isNotBlank()) {
                holder.rowClient.visibility = View.VISIBLE
                holder.txtClient.text = trip.clientName
            } else {
                holder.rowClient.visibility = View.GONE
            }

            // Adresse
            if (trip.address.isNotBlank()) {
                holder.rowAddress.visibility = View.VISIBLE
                holder.txtAddress.text = trip.address
            } else {
                holder.rowAddress.visibility = View.GONE
            }

            // Colis
            if (trip.packageInfo.isNotBlank()) {
                holder.rowPackage.visibility = View.VISIBLE
                holder.txtPackage.text = trip.packageInfo
            } else {
                holder.rowPackage.visibility = View.GONE
            }
        }

        override fun getItemCount() = trips.size
    }
}