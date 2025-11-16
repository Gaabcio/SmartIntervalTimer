package com.example.smartintervaltimer

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.*
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import com.google.android.gms.location.*
import com.google.android.gms.maps.*
import com.google.android.gms.maps.model.*
import java.util.*

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener, OnMapReadyCallback {

    private lateinit var tvPhaseInfo: TextView
    private lateinit var tvTimer: TextView
    private lateinit var layout: LinearLayout
    private lateinit var tts: TextToSpeech
    private var timer: CountDownTimer? = null
    private var isRunning = false

    private var workTime = 30
    private var restTime = 10
    private var rounds = 8
    private var currentRound = 1
    private var isWorkPhase = true
    private var remainingTime = 0L
    private val SPEECH_REQUEST_CODE = 100

    // Outdoor
    private var isOutdoorMode = false
    private lateinit var switchOutdoor: SwitchCompat

    // Map
    private lateinit var mapView: MapView
    private var googleMap: GoogleMap? = null
    private val routePoints = mutableListOf<LatLng>()
    private var fusedLocationProvider: FusedLocationProviderClient? = null
    private var locCallback: LocationCallback? = null

    companion object {
        private const val LOCATION_REQUEST_CODE = 222
        private const val MAPVIEW_BUNDLE_KEY = "MapViewBundleKey"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvPhaseInfo = findViewById(R.id.tvPhaseInfo)
        tvTimer = findViewById(R.id.tvTimer)
        layout = findViewById(R.id.mainLayout)
        switchOutdoor = findViewById(R.id.switchOutdoor)
        mapView = findViewById(R.id.mapView)

        val btnStart = findViewById<Button>(R.id.btnStart)
        val btnPause = findViewById<Button>(R.id.btnPause)
        val btnStop = findViewById<Button>(R.id.btnStop)
        val btnVoice = findViewById<Button>(R.id.btnVoice)
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        tts = TextToSpeech(this, this)

        // Obsługa trybu
        switchOutdoor.setOnCheckedChangeListener { _, isChecked ->
            isOutdoorMode = isChecked
            if (isOutdoorMode) {
                mapView.visibility = View.VISIBLE
            } else {
                mapView.visibility = View.GONE
            }
        }

        // Inicjalizacja mapy
        var mapViewBundle: Bundle? = null
        if (savedInstanceState != null) {
            mapViewBundle = savedInstanceState.getBundle(MAPVIEW_BUNDLE_KEY)
        }
        mapView.onCreate(mapViewBundle)
        mapView.getMapAsync(this)

        fusedLocationProvider = LocationServices.getFusedLocationProviderClient(this)

        btnStart.setOnClickListener { startTraining() }
        btnPause.setOnClickListener { pauseTimer() }
        btnStop.setOnClickListener { stopTimer() }
        btnVoice.setOnClickListener { startVoiceRecognition() }
    }

    override fun onMapReady(gMap: GoogleMap) {
        googleMap = gMap
        googleMap?.uiSettings?.isZoomControlsEnabled = true
        googleMap?.isMyLocationEnabled = false // włączamy tylko jeśli mamy zgodę

        // Gdy tryb Outdoor jest aktywny
        if (isOutdoorMode) {
            startOutdoorTracking()
        }
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        workTime = prefs.getInt("work_time", 30)
        restTime = prefs.getInt("rest_time", 10)
        rounds = prefs.getInt("rounds", 8)

        mapView.onResume()
        resetTrainingView()
    }
    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }
    override fun onStop() {
        super.onStop()
        mapView.onStop()
    }
    override fun onPause() {
        mapView.onPause()
        super.onPause()
    }
    override fun onDestroy() {
        mapView.onDestroy()
        tts.stop()
        tts.shutdown()
        stopOutdoorTracking()
        super.onDestroy()
    }
    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val mapViewBundle = outState.getBundle(MAPVIEW_BUNDLE_KEY) ?: Bundle()
        mapView.onSaveInstanceState(mapViewBundle)
        outState.putBundle(MAPVIEW_BUNDLE_KEY, mapViewBundle)
    }

    private fun resetTrainingView() {
        currentRound = 1
        isWorkPhase = true
        remainingTime = workTime * 1000L
        tvTimer.text = String.format("00:%02d", workTime)
        tvPhaseInfo.text = "Trening! Runda $currentRound z $rounds"

        if (isOutdoorMode) {
            routePoints.clear()
            googleMap?.clear()
        }
    }

    private fun startTraining() {
        if (isRunning) return
        currentRound = 1
        isWorkPhase = true

        if (isOutdoorMode) {
            // Prośba o lokalizację!
            if (
                ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                    LOCATION_REQUEST_CODE
                )
                return
            }
            startOutdoorTracking()
        }
        startWork()
    }

    // Outdoor obsługa GPS
    private fun startOutdoorTracking() {
        fusedLocationProvider ?: return

        // Włącz warstwę lokalizacji na mapie
        if (
            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED
        ) {
            googleMap?.isMyLocationEnabled = true
        }

        // Nasłuchiwanie pozycji
        val request = LocationRequest.create().apply {
            interval = 3000
            fastestInterval = 2000
            priority = LocationRequest.PRIORITY_HIGH_ACCURACY
        }
        locCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
                val latLng = LatLng(location.latitude, location.longitude)
                routePoints.add(latLng)
                updateRouteOnMap()
            }
        }
        fusedLocationProvider?.requestLocationUpdates(
            request, locCallback!!, Looper.getMainLooper()
        )
    }

    private fun stopOutdoorTracking() {
        fusedLocationProvider?.removeLocationUpdates(locCallback ?: return)
        locCallback = null
    }

    // Rysowanie trasy na mapie
    private fun updateRouteOnMap() {
        googleMap ?: return
        if (routePoints.isNotEmpty()) {
            googleMap!!.clear()
            val polylineOptions = PolylineOptions()
                .addAll(routePoints)
                .color(0xFF2196F3.toInt()) // niebieska linia
                .width(8f)
            googleMap!!.addPolyline(polylineOptions)

            googleMap!!.addMarker(
                MarkerOptions().position(routePoints.first()).title("Start")
            )
            googleMap!!.addMarker(
                MarkerOptions().position(routePoints.last()).title("Aktualna pozycja")
            )

            // Ustaw kamerę na bieżącą pozycję
            googleMap!!.moveCamera(
                CameraUpdateFactory.newLatLngZoom(routePoints.last(), 17f)
            )
        }
    }

    private fun startWork() {
        isRunning = true
        isWorkPhase = true
        remainingTime = workTime * 1000L
        tvPhaseInfo.text = "Trening! Runda $currentRound z $rounds"
        speak("Start pracy! Runda $currentRound z $rounds")

        timer = object : CountDownTimer(remainingTime, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                remainingTime = millisUntilFinished
                val seconds = (remainingTime / 1000).toInt()
                tvTimer.text = String.format("00:%02d", seconds)
            }
            override fun onFinish() {
                isRunning = false
                vibrate()
                if (restTime > 0) {
                    speak("Czas odpoczynku!")
                    startRest()
                } else {
                    finishRound()
                }
            }
        }.start()
    }

    private fun startRest() {
        isRunning = true
        isWorkPhase = false
        remainingTime = restTime * 1000L
        tvPhaseInfo.text = "Odpoczynek! Runda $currentRound z $rounds"
        speak("Odpoczynek! Runda $currentRound z $rounds")

        timer = object : CountDownTimer(remainingTime, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                remainingTime = millisUntilFinished
                val seconds = (remainingTime / 1000).toInt()
                tvTimer.text = String.format("00:%02d", seconds)
            }
            override fun onFinish() {
                isRunning = false
                vibrate()
                finishRound()
            }
        }.start()
    }

    private fun finishRound() {
        currentRound++
        if (currentRound > rounds) {
            tvPhaseInfo.text = "Koniec treningu!"
            speak("Koniec treningu!")
            tvTimer.text = "00:00"
            vibrate()
            if (isOutdoorMode) stopOutdoorTracking()
            isRunning = false
        } else {
            startWork()
        }
    }

    private fun pauseTimer() {
        timer?.cancel()
        isRunning = false
        speak("Pauza")
        if (isOutdoorMode) stopOutdoorTracking()
    }

    private fun stopTimer() {
        timer?.cancel()
        isRunning = false
        resetTrainingView()
        speak("Trening zakończony")
        if (isOutdoorMode) stopOutdoorTracking()
    }

    // --- WIBRACJE ---
    private fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        if (v != null && v.hasVibrator()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(350)
            }
        }
    }

    // --- KOMENDY GŁOSOWE, TTS, ETC ---
    private fun startVoiceRecognition() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Powiedz: start, pauza lub stop")
        }
        startActivityForResult(intent, SPEECH_REQUEST_CODE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SPEECH_REQUEST_CODE && resultCode == Activity.RESULT_OK) {
            val result = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val command = result?.get(0)?.lowercase(Locale.getDefault()) ?: return
            when {
                command.contains("start") -> startTraining()
                command.contains("pauz") -> pauseTimer()
                command.contains("stop") -> stopTimer()
                else -> speak("Nie rozpoznano komendy")
            }
        }
    }

    private fun speak(text: String) {
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale("pl", "PL")
        }
    }

    // --- Obsługa uprawnień lokalizacji ---
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LOCATION_REQUEST_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startOutdoorTracking()
                startWork()
            } else {
                Toast.makeText(this, "Brak zgody na lokalizację. Tryb outdoor nieaktywowany.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}