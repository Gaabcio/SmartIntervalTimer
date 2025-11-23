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
import org.json.JSONArray
import org.json.JSONObject
import java.util.*
import android.content.ActivityNotFoundException
import android.util.Log
import androidx.annotation.RequiresPermission

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener, OnMapReadyCallback {

    private lateinit var tvPhaseInfo: TextView
    private lateinit var tvTimer: TextView
    private lateinit var layout: LinearLayout
    private lateinit var tts: TextToSpeech
    private var timer: CountDownTimer? = null
    private var isRunning = false
    private var isPaused = false

    // zamiast pojedynczego workTime -> lista interwałów pracy (sekcje)
    private var workIntervals: MutableList<Int> = mutableListOf(30) // sekundy
    private var workNames: MutableList<String> = mutableListOf("Work")
    private var restTime = 10
    private var rounds = 5
    private var currentRound = 1
    private var isWorkPhase = true
    private var remainingTime = 0L
    private var currentWorkIndex = 0
    private val SPEECH_REQUEST_CODE = 100
    private val SETTINGS_REQUEST_CODE = 500

    // Outdoor
    private var isOutdoorMode = false
    private lateinit var switchOutdoor: SwitchCompat

    // Map
    private lateinit var mapView: MapView
    private var googleMap: GoogleMap? = null
    private val routePoints = mutableListOf<LatLng>()
    private var fusedLocationProvider: FusedLocationProviderClient? = null
    private var locCallback: LocationCallback? = null
    private val TAG = "MainActivity"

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
        val btnSettings = findViewById<Button>(R.id.btnSettings)

        // w onCreate:
        btnSettings.setOnClickListener {
            // Utwórz Intent poprawnie i zaloguj docelową klasę przed startem
            val intent = Intent(this, SettingsActivity::class.java)
            Log.d(TAG, "Starting SettingsActivity intent.component=${intent.component} ; class=${SettingsActivity::class.java}")

            try {
                startActivityForResult(intent, SETTINGS_REQUEST_CODE)
            } catch (e: ActivityNotFoundException) {
                Log.e(TAG, "Failed to start SettingsActivity", e)
                Toast.makeText(this, "Nie można uruchomić ustawień (brak aktywności).", Toast.LENGTH_LONG).show()
            }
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

        // Wczytaj wartości prefs raz podczas tworzenia i ustaw widok
        loadPrefsIntervals()
        resetTrainingView() // ustawienie początkowego widoku (wywoływane tylko raz przy onCreate)

        btnStart.setOnClickListener { startTraining() }
        btnPause.setOnClickListener { pauseTimer() }
        btnStop.setOnClickListener { stopTimer() }
        btnVoice.setOnClickListener { startVoiceRecognition() }
    }

    private fun loadPrefsIntervals() {
        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        restTime = prefs.getInt("rest_time", 10)
        rounds = prefs.getInt("rounds", 5)

        val intervalsJson = prefs.getString("work_intervals", null)
        if (intervalsJson != null) {
            try {
                val arr = JSONArray(intervalsJson)
                val intervals = mutableListOf<Int>()
                val names = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val dur = obj.optInt("duration", -1)
                    val name = obj.optString("name", "").ifBlank { "Work ${i + 1}" }
                    if (dur > 0) {
                        intervals.add(dur)
                        names.add(name)
                    }
                }
                if (intervals.isNotEmpty()) {
                    workIntervals = intervals
                    workNames = names
                    return
                }
            } catch (e: Exception) {
                // parsowanie nieudane — fallback do starego formatu
            }
        }

        // fallback: pojedynczy work_time (wsteczna kompatybilność)
        val single = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE).getInt("work_time", 30)
        workIntervals = mutableListOf(single)
        workNames = mutableListOf("Work")
    }

    @RequiresPermission(allOf = [Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION])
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
        // onResume nie resetuje stanu timera — tylko odświeża prefs jeśli trzeba (zachowując paused state)
        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        val newRest = prefs.getInt("rest_time", restTime)
        val newRounds = prefs.getInt("rounds", rounds)
        val wasIdle = !isRunning && !isPaused && remainingTime == 0L

        restTime = newRest
        rounds = newRounds

        // Spróbuj odczytać zaktualizowane intervals (Settings mogły zmienić listę)
        loadPrefsIntervals()

        if (currentWorkIndex >= workIntervals.size) currentWorkIndex = 0

        if (wasIdle) {
            remainingTime = workIntervals.getOrNull(0)?.times(1000L) ?: 30 * 1000L
            tvTimer.text = String.format("00:%02d", (remainingTime / 1000).toInt())
            tvPhaseInfo.text = "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound z $rounds"
        } else {
            tvPhaseInfo.text = "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound z $rounds"
        }

        mapView.onResume()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // najpierw obsłuż powrót z Settings
        if (requestCode == SETTINGS_REQUEST_CODE) {
            if (resultCode == Activity.RESULT_OK) {
                // użytkownik zapisał zmiany — przeładuj prefs i zaktualizuj widok
                loadPrefsIntervals()
                if (!isRunning && !isPaused) {
                    // jeśli idle, ustaw timer na pierwszy interwał
                    currentWorkIndex = 0
                    remainingTime = (workIntervals.getOrNull(0) ?: 30) * 1000L
                    tvTimer.text = String.format("00:%02d", (remainingTime / 1000).toInt())
                }
                // zaktualizuj informację phase (nazwa sekcji + rundy)
                tvPhaseInfo.text = "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound z $rounds"
            }
            return
        }

        // obsługa rozpoznawania mowy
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
        currentWorkIndex = 0
        remainingTime = (workIntervals.getOrNull(0) ?: 30) * 1000L
        tvTimer.text = String.format("00:%02d", ((remainingTime / 1000).toInt()))
        tvPhaseInfo.text = "${workNames.getOrNull(0) ?: "Work"} — Runda $currentRound z $rounds"
        isPaused = false
        isRunning = false

        if (isOutdoorMode) {
            routePoints.clear()
            googleMap?.clear()
        }
    }

    private fun startTraining() {
        if (isRunning) return

        // Jeśli jesteśmy po pauzie -> wznowienie bieżącej fazy
        if (isPaused) {
            isPaused = false
            if (isWorkPhase) {
                startWork(resume = true)
            } else {
                startRest(resume = true)
            }
            return
        }

        // Nowy trening (naciśnięcie Start na początku)
        currentRound = 1
        isWorkPhase = true
        currentWorkIndex = 0
        remainingTime = (workIntervals.getOrNull(currentWorkIndex) ?: 30) * 1000L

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

        // --- POPRAWKA: sprawdź uprawnienie przed wywołaniem requestLocationUpdates ---
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED
        ) {
            fusedLocationProvider?.requestLocationUpdates(
                request, locCallback!!, Looper.getMainLooper()
            )
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), LOCATION_REQUEST_CODE)
        }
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

    private fun startWork(resume: Boolean = false) {
        isRunning = true
        isWorkPhase = true
        isPaused = false

        // Jeśli wznawiamy, korzystamy z zachowanego remainingTime, w przeciwnym razie ustawiamy czas z aktualnej sekcji
        if (!resume) {
            remainingTime = (workIntervals.getOrNull(currentWorkIndex) ?: 30) * 1000L
        }

        tvPhaseInfo.text = "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound z $rounds"
        speak("Start pracy: ${workNames.getOrNull(currentWorkIndex) ?: "Praca"}")

        timer?.cancel()
        timer = object : CountDownTimer(remainingTime, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                remainingTime = millisUntilFinished
                val seconds = (remainingTime / 1000).toInt()
                tvTimer.text = String.format("00:%02d", seconds)
            }
            override fun onFinish() {
                isRunning = false
                vibrate()
                // jeśli są kolejne sekcje pracy w tej rundzie -> idź do następnej sekcji pracy
                if (currentWorkIndex < workIntervals.size - 1) {
                    currentWorkIndex++
                    startWork() // nowa sekcja pracy (pełny czas)
                } else {
                    // skończyła się sekwencja pracy -> odpoczynek (jeśli jest)
                    if (restTime > 0) {
                        speak("Czas odpoczynku!")
                        startRest()
                    } else {
                        finishRound()
                    }
                }
            }
        }.start()
    }

    private fun startRest(resume: Boolean = false) {
        isRunning = true
        isWorkPhase = false
        isPaused = false

        if (!resume) {
            remainingTime = restTime * 1000L
        }

        tvPhaseInfo.text = "Odpoczynek — Runda $currentRound z $rounds"
        speak("Odpoczynek! Runda $currentRound z $rounds")

        timer?.cancel()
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
            remainingTime = 0L
            isPaused = false
            currentWorkIndex = 0
        } else {
            // start next work sequence from beginning
            currentWorkIndex = 0
            startWork()
        }
    }

    private fun pauseTimer() {
        timer?.cancel()
        isRunning = false
        isPaused = true
        speak("Pauza")
        if (isOutdoorMode) stopOutdoorTracking()
    }

    private fun stopTimer() {
        timer?.cancel()
        isRunning = false
        isPaused = false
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

    private fun speak(text: String) {
        if (::tts.isInitialized) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "")
        }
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
                // Jeżeli był wymagany dostęp do lokalizacji przy rozpoczęciu treningu -> wznowienie
                if (!isRunning && !isPaused) {
                    startWork()
                }
            } else {
                Toast.makeText(this, "Brak zgody na lokalizację. Tryb outdoor nieaktywowany.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}