package com.smart.smartintervaltimer

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.maps.*
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.PolylineOptions
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class SummaryActivity : AppCompatActivity(), OnMapReadyCallback {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    private lateinit var mapView: MapView
    private var googleMap: GoogleMap? = null
    private var mapInitialized = false

    private lateinit var tvMode: TextView
    private lateinit var tvDuration: TextView
    private lateinit var tvDistance: TextView
    private lateinit var tvRounds: TextView
    private lateinit var btnSave: Button
    private lateinit var btnClose: Button

    // przechowamy tryb i route JSON jako pola klasy, żeby użyć ich w onMapReady i saveRecord
    private var modeStr: String = "Indoor"
    private var routeJsonStr: String = "[]"

    // flaga uniemożliwiająca wielokrotne zapisywanie w tej instancji Activity
    private var savedAlready: Boolean = false

    companion object {
        const val EXTRA_DURATION_SEC = "extra_duration_sec"
        const val EXTRA_DISTANCE_M = "extra_distance_m"
        const val EXTRA_ROUNDS = "extra_rounds"
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_ROUTE_JSON = "extra_route_json"
        const val EXTRA_FROM_HISTORY = "extra_from_history"
        private const val MAPVIEW_BUNDLE_KEY = "MapViewBundleKey"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_summary)

        tvMode = findViewById(R.id.tvMode)
        tvDuration = findViewById(R.id.tvDuration)
        tvDistance = findViewById(R.id.tvDistance)
        tvRounds = findViewById(R.id.tvRounds)
        btnSave = findViewById(R.id.btnSaveSummary)
        btnClose = findViewById(R.id.btnCloseSummary)
        mapView = findViewById(R.id.summaryMapView)

        // Read extras (przed inicjalizacją mapy)
        val durationSec = intent.getLongExtra(EXTRA_DURATION_SEC, 0L)
        val distanceM = intent.getDoubleExtra(EXTRA_DISTANCE_M, 0.0)
        val rounds = intent.getIntExtra(EXTRA_ROUNDS, 0)
        modeStr = intent.getStringExtra(EXTRA_MODE) ?: "Indoor"
        routeJsonStr = intent.getStringExtra(EXTRA_ROUTE_JSON) ?: "[]"
        val fromHistory = intent.getBooleanExtra(EXTRA_FROM_HISTORY, false)

        tvMode.text = getString(R.string.summary_mode_inline) + " $modeStr"
        tvDuration.text = getString(R.string.summary_duration_inline) + " ${formatDuration(durationSec)}"
        tvRounds.text = getString(R.string.summary_rounds_inline) + " $rounds"

        // Jeśli tryb Indoor — ukryj mapę i dystans
        if (modeStr.equals("Indoor", ignoreCase = true)) {
            mapView.visibility = View.GONE
            tvDistance.visibility = View.GONE
            // nie inicjalizujemy mapy
            mapInitialized = false
        } else {
            // Outdoor — pokaż dystans i zainicjalizuj mapę
            tvDistance.text = getString(R.string.summary_distance_inline) + " ${"%.0f".format(distanceM)} m"
            tvDistance.visibility = View.VISIBLE

            // MapView lifecycle init (tylko dla Outdoor)
            var mapViewBundle: Bundle? = null
            if (savedInstanceState != null) {
                mapViewBundle = savedInstanceState.getBundle(MAPVIEW_BUNDLE_KEY)
            }
            mapView.onCreate(mapViewBundle)
            mapView.getMapAsync(this)
            mapInitialized = true
            mapView.visibility = View.VISIBLE
        }

        // Jeśli otwieramy z historii -> ukryj/wyłącz przycisk zapisu i oznacz jako zapisane
        if (fromHistory) {
            savedAlready = true
            btnSave.isEnabled = false
            btnSave.visibility = View.GONE
        }

        btnSave.setOnClickListener {
            if (savedAlready) {
                Toast.makeText(this, "Ten trening został już zapisany.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            saveRecordWithValidation(durationSec, distanceM, rounds, modeStr, routeJsonStr)
        }
        btnClose.setOnClickListener { finish() }
    }

    private fun formatDuration(sec: Long): String {
        val s = sec % 60
        val m = (sec / 60) % 60
        val h = sec / 3600
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    /**
     * Wrapper z walidacją: sprawdź czy taki sam rekord nie istnieje już w historii,
     * jeśli nie — zapisz i oznacz savedAlready = true oraz zablokuj przycisk.
     */
    private fun saveRecordWithValidation(durationSec: Long, distanceM: Double, rounds: Int, mode: String, routeJson: String) {
        // użyj lifecycleScope do uruchomienia pracy IO
        lifecycleScope.launchWhenStarted {
            try {
                val repo = com.smart.smartintervaltimer.data.TrainingRepository.getInstance(applicationContext)
                val existingList = withContext(kotlinx.coroutines.Dispatchers.IO) { repo.getAllOnce() }

                // zbuduj porównywalny obiekt (bez timestampu)
                val newRecordComparable = com.smart.smartintervaltimer.data.TrainingRecord(
                    timestamp = 0L,
                    durationSec = durationSec,
                    distanceM = if (mode.equals("Outdoor", ignoreCase = true)) distanceM else 0.0,
                    rounds = rounds,
                    mode = mode,
                    routeJson = if (mode.equals("Outdoor", ignoreCase = true)) routeJson else "[]"
                )

                // prosty check duplikatu — porównaj z istniejącymi wpisami w DB (logika jak wcześniej)
                val isDup = existingList.any { exist ->
                    if (exist.durationSec != newRecordComparable.durationSec) return@any false
                    if (exist.rounds != newRecordComparable.rounds) return@any false
                    if (!exist.mode.equals(newRecordComparable.mode, ignoreCase = true)) return@any false
                    val distDiff = kotlin.math.abs(exist.distanceM - newRecordComparable.distanceM)
                    if (distDiff > 1.0) return@any false
                    // porównaj długość trasy i (opcjonalnie) pierwszy/ostatni punkty podobnie jak wcześniej
                    val existRoute = try { org.json.JSONArray(exist.routeJson) } catch (_: Exception) { org.json.JSONArray() }
                    val newRoute = try { org.json.JSONArray(newRecordComparable.routeJson) } catch (_: Exception) { org.json.JSONArray() }
                    if (existRoute.length() == 0 && newRoute.length() == 0) return@any true
                    if (existRoute.length() != newRoute.length()) return@any false
                    if (existRoute.length() > 0) {
                        val eFirst = existRoute.optJSONObject(0)
                        val eLast = existRoute.optJSONObject(existRoute.length() - 1)
                        val nFirst = newRoute.optJSONObject(0)
                        val nLast = newRoute.optJSONObject(newRoute.length() - 1)
                        if (eFirst != null && eLast != null && nFirst != null && nLast != null) {
                            val tol = 0.0001
                            val firstClose = kotlin.math.abs(eFirst.optDouble("lat", Double.NaN) - nFirst.optDouble("lat", Double.NaN)) <= tol &&
                                    kotlin.math.abs(eFirst.optDouble("lng", Double.NaN) - nFirst.optDouble("lng", Double.NaN)) <= tol
                            val lastClose = kotlin.math.abs(eLast.optDouble("lat", Double.NaN) - nLast.optDouble("lat", Double.NaN)) <= tol &&
                                    kotlin.math.abs(eLast.optDouble("lng", Double.NaN) - nLast.optDouble("lng", Double.NaN)) <= tol
                            if (firstClose && lastClose) return@any true
                        }
                    }
                    false
                }

                if (isDup) {
                    Toast.makeText(this@SummaryActivity, "Podobny trening już istnieje w historii — zapis pominięto.", Toast.LENGTH_SHORT).show()
                    savedAlready = true
                    btnSave.isEnabled = false
                    btnSave.text = "Zapisano"
                    return@launchWhenStarted
                }

                // wstaw nowy rekord do DB
                val toInsert = com.smart.smartintervaltimer.data.TrainingRecord(
                    timestamp = System.currentTimeMillis(),
                    durationSec = durationSec,
                    distanceM = if (mode.equals("Outdoor", ignoreCase = true)) distanceM else 0.0,
                    rounds = rounds,
                    mode = mode,
                    routeJson = if (mode.equals("Outdoor", ignoreCase = true)) routeJson else "[]"
                )
                withContext(kotlinx.coroutines.Dispatchers.IO) {
                    repo.insert(toInsert)
                }

                Toast.makeText(this@SummaryActivity, "Zapisano trening ✅", Toast.LENGTH_SHORT).show()
                savedAlready = true
                btnSave.isEnabled = false
                btnSave.text = "Zapisano"
            } catch (e: Exception) {
                Toast.makeText(this@SummaryActivity, "Błąd zapisu: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Prosta walidacja duplikatów:
     * - porównujemy pola duration_sec, distance_m (z tolerancją), rounds, mode,
     *   długość route oraz pierwsze i ostatnie współrzędne (jeśli są).
     */
    private fun isDuplicateRecord(existingArr: JSONArray, newRecord: JSONObject): Boolean {
        try {
            val newDuration = newRecord.optLong("duration_sec", 0L)
            val newDistance = newRecord.optDouble("distance_m", 0.0)
            val newRounds = newRecord.optInt("rounds", 0)
            val newMode = newRecord.optString("mode", "")
            val newRoute = newRecord.optJSONArray("route") ?: JSONArray()

            for (i in 0 until existingArr.length()) {
                val obj = existingArr.optJSONObject(i) ?: continue
                val existDuration = obj.optLong("duration_sec", -1L)
                val existDistance = obj.optDouble("distance_m", -1.0)
                val existRounds = obj.optInt("rounds", -1)
                val existMode = obj.optString("mode", "")
                val existRoute = obj.optJSONArray("route") ?: JSONArray()

                // szybkie porównania: duration, rounds, mode
                if (existDuration != newDuration) continue
                if (existRounds != newRounds) continue
                if (!existMode.equals(newMode, ignoreCase = true)) continue

                // porównaj dystans z tolerancją (np. 1 meter)
                val distanceDiff = kotlin.math.abs(existDistance - newDistance)
                if (distanceDiff > 1.0) continue

                // porównaj długość trasy
                if (existRoute.length() != newRoute.length()) continue

                // jeśli obie trasy puste -> uważamy za duplikat
                if (existRoute.length() == 0 && newRoute.length() == 0) {
                    return true
                }

                // porównaj pierwszy i ostatni punkt jeśli istnieją
                if (existRoute.length() > 0 && newRoute.length() > 0) {
                    val eFirst = existRoute.optJSONObject(0)
                    val eLast = existRoute.optJSONObject(existRoute.length() - 1)
                    val nFirst = newRoute.optJSONObject(0)
                    val nLast = newRoute.optJSONObject(newRoute.length() - 1)
                    if (eFirst != null && eLast != null && nFirst != null && nLast != null) {
                        val efLat = eFirst.optDouble("lat", Double.NaN)
                        val efLng = eFirst.optDouble("lng", Double.NaN)
                        val elLat = eLast.optDouble("lat", Double.NaN)
                        val elLng = eLast.optDouble("lng", Double.NaN)

                        val nfLat = nFirst.optDouble("lat", Double.NaN)
                        val nfLng = nFirst.optDouble("lng", Double.NaN)
                        val nlLat = nLast.optDouble("lat", Double.NaN)
                        val nlLng = nLast.optDouble("lng", Double.NaN)

                        // tolerancja dla współrzędnych (np. ~5 metrów -> ~0.00005 deg)
                        val tol = 0.0001
                        val firstClose = kotlin.math.abs(efLat - nfLat) <= tol && kotlin.math.abs(efLng - nfLng) <= tol
                        val lastClose = kotlin.math.abs(elLat - nlLat) <= tol && kotlin.math.abs(elLng - nlLng) <= tol

                        if (firstClose && lastClose) {
                            return true
                        }
                    }
                }
                // w pozostałych przypadkach nie traktujemy jako duplikat
            }
        } catch (_: Exception) { /* jeśli coś poszło nie tak, uznajemy że nie jest duplikatem */ }
        return false
    }

    override fun onMapReady(map: GoogleMap) {
        googleMap = map
        googleMap?.uiSettings?.isZoomControlsEnabled = true

        // Try to draw route passed through intent (if present) — tylko dla Outdoor
        if (!modeStr.equals("Outdoor", ignoreCase = true)) return

        try {
            val arr = JSONArray(routeJsonStr)
            if (arr.length() > 0) {
                val points = mutableListOf<LatLng>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val lat = obj.optDouble("lat", 0.0)
                    val lng = obj.optDouble("lng", 0.0)
                    points.add(LatLng(lat, lng))
                }
                if (points.isNotEmpty()) {
                    val polylineOptions = PolylineOptions().addAll(points).color(0xFF2196F3.toInt()).width(8f)
                    googleMap?.addPolyline(polylineOptions)
                    googleMap?.addMarker(MarkerOptions().position(points.first()).title("Start"))
                    googleMap?.addMarker(MarkerOptions().position(points.last()).title("Koniec"))
                    googleMap?.moveCamera(CameraUpdateFactory.newLatLngZoom(points.last(), 15f))
                }
            }
        } catch (_: Exception) { /* ignore */ }
    }

    override fun onResume() {
        super.onResume()
        if (mapInitialized) mapView.onResume()
    }
    override fun onStart() {
        super.onStart()
        if (mapInitialized) mapView.onStart()
    }
    override fun onStop() {
        super.onStop()
        if (mapInitialized) mapView.onStop()
    }
    override fun onPause() {
        if (mapInitialized) mapView.onPause()
        super.onPause()
    }
    override fun onDestroy() {
        if (mapInitialized) mapView.onDestroy()
        super.onDestroy()
    }
    override fun onLowMemory() {
        super.onLowMemory()
        if (mapInitialized) mapView.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (mapInitialized) {
            val mapViewBundle = outState.getBundle(MAPVIEW_BUNDLE_KEY) ?: Bundle()
            mapView.onSaveInstanceState(mapViewBundle)
            outState.putBundle(MAPVIEW_BUNDLE_KEY, mapViewBundle)
        }
    }
}