package com.smart.smartintervaltimer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.widget.Button
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import java.util.*
import android.content.ActivityNotFoundException
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines. Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener, OnMapReadyCallback {

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var continuousListening = false
    private lateinit var tvVoiceStatus:  TextView
    private lateinit var tvPhaseInfo: TextView
    private lateinit var tvTimer: TextView
    private lateinit var tvTotalTime: TextView
    private lateinit var layout: LinearLayout
    private lateinit var tts: TextToSpeech
    private var timer: CountDownTimer? = null
    private var isRunning = false
    private var isPaused = false
    private var restAfterEachInterval: Boolean = false
    private var workIntervals: MutableList<Int> = mutableListOf(30) // sekundy
    private var workNames: MutableList<String> = mutableListOf("Work")
    private var restTime = 10
    private var rounds = 3
    private var currentRound = 1
    private var isWorkPhase = true
    private var remainingTime = 0L
    private var currentWorkIndex = 0
    private val SPEECH_REQUEST_CODE = 100
    private val SETTINGS_REQUEST_CODE = 500

    private var trainingStartTime: Long = 0L
    private var pauseStartTime: Long = 0L
    private var pausedAccumulated: Long = 0L

    private var totalDistanceMeters: Double = 0.0
    private var previousLocation: android.location.Location? = null
    private lateinit var tvLiveDistance: TextView

    // Outdoor
    private var isOutdoorMode = false
    private lateinit var switchOutdoor: SwitchCompat

    // Map
    private lateinit var mapView: MapView
    private lateinit var mapCard: com.google.android.material.card.MaterialCardView
    private var googleMap: GoogleMap? = null
    private val routePoints = mutableListOf<LatLng>()
    private var fusedLocationProvider: FusedLocationProviderClient? = null
    private var locCallback: LocationCallback? = null
    private var backPressedTime: Long = 0
    private val BACK_PRESS_INTERVAL = 2000L
    private val TAG = "MainActivity"

    private var timerServiceIntent: Intent? = null
    private val timerBroadcastReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "TIMER_ACTION_PAUSE" -> pauseTimer()
                "TIMER_ACTION_RESUME" -> if (isPaused) startTraining()
                "TIMER_ACTION_STOP" -> stopTimer()
            }
        }
    }

    companion object {
        private const val LOCATION_REQUEST_CODE = 222
        private const val MAPVIEW_BUNDLE_KEY = "MapViewBundleKey"
        private const val NOTIFICATION_PERMISSION_CODE = 333
        private const val AUDIO_PERMISSION_CODE = 444
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setupContinuousVoiceRecognition()

        lifecycleScope.launch {
            try {
                Log.d("MIGRATE", "Starting prefs->Room migration")
                com.smart.smartintervaltimer.data.MigrationHelper.importPrefsToRoomIfNeeded(
                    applicationContext
                )
                Log.d("MIGRATE", "Migration finished")
            } catch (e: Exception) {
                Log.e("MIGRATE", "Migration failed", e)
            }
        }

        tvLiveDistance = findViewById(R.id.tvLiveDistance)
        tvPhaseInfo = findViewById(R.id.tvPhaseInfo)
        tvTimer = findViewById(R.id.tvTimer)
        tvTotalTime = findViewById(R.id.tvTotalTime)
        layout = findViewById(R.id.mainLayout)
        switchOutdoor = findViewById(R.id.switchOutdoor)
        mapView = findViewById(R.id.mapView)
        mapCard = findViewById(R.id.mapCard)
        tvVoiceStatus = findViewById(R.id.tvVoiceStatus)

        val btnStart = findViewById<Button>(R.id.btnStart)
        val btnPause = findViewById<Button>(R.id.btnPause)
        val btnStop = findViewById<Button>(R.id.btnStop)
        val btnVoice = findViewById<Button>(R.id.btnVoice)
        val btnHistory = findViewById<Button>(R.id.btnHistory)
        val btnSettings = findViewById<Button>(R.id.btnSettings)
        val btnAbout = findViewById<Button>(R.id.btnAbout)

        val filter = android.content.IntentFilter().apply {
            addAction("TIMER_ACTION_PAUSE")
            addAction("TIMER_ACTION_RESUME")
            addAction("TIMER_ACTION_STOP")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(timerBroadcastReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(timerBroadcastReceiver, filter)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ActivityCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS
                )
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    NOTIFICATION_PERMISSION_CODE
                )
            }
        }

        btnSettings.setOnClickListener {
            val intent = Intent(this, SettingsActivity::class.java)
            Log.d(
                TAG,
                "Starting SettingsActivity intent.component=${intent.component} ; class=${SettingsActivity::class.java}"
            )

            try {
                startActivityForResult(intent, SETTINGS_REQUEST_CODE)
            } catch (e: ActivityNotFoundException) {
                Log.e(TAG, "Failed to start SettingsActivity", e)
                Toast.makeText(
                    this,
                    "Nie można uruchomić ustawień (brak aktywności).",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        btnHistory.setOnClickListener {
            try {
                startActivity(Intent(this, HistoryActivity::class.java))
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "Nie można otworzyć historii: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        btnAbout.setOnClickListener {
            try {
                startActivity(Intent(this, AboutActivity::class.java))
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "Nie można otworzyć informacji o aplikacji: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        tts = TextToSpeech(this, this)

        // Obsługa trybu
        switchOutdoor.setOnCheckedChangeListener { _, isChecked ->
            isOutdoorMode = isChecked
            if (isOutdoorMode) {
                mapCard.visibility = View.VISIBLE
                tvLiveDistance.visibility = View.VISIBLE
            } else {
                mapCard.visibility = View.GONE
                tvLiveDistance.visibility = View.GONE
            }
        }

        // Inicjalizacja mapy
        var mapViewBundle: Bundle? = null
        if (savedInstanceState != null) {
            mapViewBundle = savedInstanceState.getBundle(MAPVIEW_BUNDLE_KEY)
        }
        mapView.onCreate(mapViewBundle)
        mapView.getMapAsync(this)

        mapView.setOnTouchListener { v, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN,
                android.view.MotionEvent.ACTION_MOVE -> {
                    // Blokuj ScrollView gdy użytkownik dotyka mapy
                    findViewById<ScrollView>(R.id.scrollView)?.requestDisallowInterceptTouchEvent(true)
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    // Odblokuj ScrollView
                    findViewById<ScrollView>(R.id.scrollView)?.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }

        fusedLocationProvider = LocationServices.getFusedLocationProviderClient(this)

        // Wczytaj wartości prefs raz podczas tworzenia i ustaw widok
        loadPrefsIntervals()
        resetTrainingView() // ustawienie początkowego widoku (wywoływane tylko raz przy onCreate)

        btnStart.setOnClickListener {
            if (!isRunning) {
                // jeśli byliśmy w stanie paused -> startTraining() zajmie się wznowieniem lub nowym treningiem
                startTraining()
            } else {
                // jeśli running -> pauzuj
                pauseTimer()
            }
        }
        btnStop.setOnClickListener { stopTimer() }

        btnVoice.setOnClickListener {
            if (continuousListening) {
                // Wyłącz ciągłe nasłuchiwanie
                stopContinuousListening()
                Toast.makeText(this, "Nasłuchiwanie wyłączone", Toast.LENGTH_SHORT).show()
            } else {
                // Włącz ciągłe nasłuchiwanie
                continuousListening = true
                startContinuousListening()
                btnVoice.text = "Wyłącz nasłuchiwanie głosowe"
                tvVoiceStatus.visibility = View. VISIBLE
                tvVoiceStatus.text = "🎤 Uruchamianie..."
                Toast.makeText(this, "Nasłuchiwanie włączone.  Powiedz:  START, PAUZA, STOP", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadPrefsIntervals() {
        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        restTime = prefs.getInt("rest_time", 10)
        rounds = prefs.getInt("rounds", 5)
        restAfterEachInterval = prefs.getBoolean("rest_after_each_interval", false)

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
        val single =
            getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE).getInt("work_time", 30)
        workIntervals = mutableListOf(single)
        workNames = mutableListOf("Work")
    }

    @RequiresPermission(allOf = [Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION])
    override fun onMapReady(gMap: GoogleMap) {
        googleMap = gMap
        googleMap?.uiSettings?.isZoomControlsEnabled = true
        googleMap?.uiSettings?.isMyLocationButtonEnabled = true
        googleMap?.isMyLocationEnabled = false // włączamy tylko jeśli mamy zgodę

        // Gdy tryb Outdoor jest aktywny
        if (isOutdoorMode) {
            startOutdoorTracking()
        }
    }

    override fun onBackPressed() {
        if (backPressedTime + BACK_PRESS_INTERVAL > System.currentTimeMillis()) {
            // Drugie kliknięcie - wyjdź z aplikacji
            super.onBackPressed()
            finishAffinity() // Zamknij całą aplikację
        } else {
            // Pierwsze kliknięcie - pokaż komunikat
            Toast.makeText(
                this,
                "Kliknij ponownie, aby wyjść z aplikacji",
                Toast.LENGTH_SHORT
            ).show()
            backPressedTime = System.currentTimeMillis()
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
            tvTimer.text = formatTime(remainingTime / 1000)
            tvPhaseInfo.text =
                "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound z $rounds"
        } else {
            tvPhaseInfo.text =
                "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound z $rounds"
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
                    tvTimer.text = formatTime(remainingTime / 1000)
                }
                // zaktualizuj informację phase (nazwa sekcji + rundy)
                tvPhaseInfo.text =
                    "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound z $rounds"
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
        unregisterReceiver(timerBroadcastReceiver)
        stopTimerService()
        stopContinuousListening()
        speechRecognizer?.destroy()
        mapView. onDestroy()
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

    private fun formatTime(seconds: Long): String {
        val s = seconds % 60
        val m = (seconds / 60) % 60
        val h = seconds / 3600
        return if (h > 0) {
            String.format("%02d:%02d:%02d", h, m, s)
        } else {
            String.format("%02d:%02d", m, s)
        }
    }

    private fun resetTrainingView() {
        currentRound = 1
        isWorkPhase = true
        currentWorkIndex = 0
        remainingTime = (workIntervals.getOrNull(0) ?: 30) * 1000L
        tvTimer.text = formatTime(remainingTime / 1000)
        tvPhaseInfo.text = "${workNames.getOrNull(0) ?: "Work"} — Runda $currentRound z $rounds"
        isPaused = false
        isRunning = false

        tvTotalTime.visibility = View.GONE
        tvTotalTime.text = "Łącznie: 00:00"
        updateUIButtons()

        if (isOutdoorMode) {
            routePoints.clear()
            googleMap?.clear()
        }
    }

    private fun startTraining() {
        if (isRunning) return

        // Jeśli jesteśmy po pauzie -> wznowienie bieżącej fazy
        if (isPaused) {
            // skumuluj czas pauzy
            if (pauseStartTime > 0L) {
                pausedAccumulated += System.currentTimeMillis() - pauseStartTime
                pauseStartTime = 0L
            }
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

        trainingStartTime = System.currentTimeMillis()
        pausedAccumulated = 0L
        pauseStartTime = 0L
        totalDistanceMeters = 0.0
        previousLocation = null
        tvLiveDistance.text = formatDistance(totalDistanceMeters)
        tvTotalTime.visibility = View.VISIBLE
        startTimerService()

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
        updateUIButtons()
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
            interval = 5000
            fastestInterval = 2000
            smallestDisplacement = 5.0f
            priority = LocationRequest.PRIORITY_HIGH_ACCURACY
        }
        locCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
                val latLng = LatLng(location.latitude, location.longitude)

                // ignore poor accuracy readings
                val accuracy = location.accuracy // meters
                if (accuracy > 25.0f) {
                    // ignore very imprecise fixes (tweak threshold as necessary)
                    return
                } else {
                    val currentLoc = android.location.Location("curr")
                    currentLoc.latitude = location.latitude
                    currentLoc.longitude = location.longitude

                    previousLocation?.let { prev ->
                        val added = prev.distanceTo(currentLoc) // meters
                        // ignore very small jumps (GPS jitter) and unrealistic large jumps
                        val minAcceptable = 5.0f // meters
                        val maxAcceptable = 100.0f // meters per update (safety)
                        if (location.speed < 0.5f) return
                        if (added >= minAcceptable && added <= maxAcceptable) {
                            totalDistanceMeters += added.toDouble()
                        }
                    }
                    previousLocation = currentLoc
                    routePoints.add(latLng)
                }

                runOnUiThread {
                    tvLiveDistance.text = formatDistance(totalDistanceMeters)
                }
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
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                LOCATION_REQUEST_CODE
            )
        }
    }

    private fun stopOutdoorTracking() {
        fusedLocationProvider?.removeLocationUpdates(locCallback ?: return)
        locCallback = null
        previousLocation = null
    }


    // Rysowanie trasy na mapie
    private fun updateRouteOnMap() {
        googleMap ?: return
        if (routePoints.isEmpty()) return  // ← DODAJ TO

        googleMap!!.clear()

        if (routePoints.size == 1) {
            // Tylko jeden punkt - pokaż marker Start
            googleMap!!.addMarker(
                MarkerOptions().position(routePoints.first()).title("Start")
            )
            googleMap!!.moveCamera(CameraUpdateFactory.newLatLngZoom(routePoints.first(), 17f))
        } else {
            // Wiele punktów - rysuj trasę
            val polylineOptions = PolylineOptions()
                .addAll(routePoints)
                .color(0xFF2196F3.toInt())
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

    private fun updateUIButtons() {
        val btnStart = findViewById<Button>(R.id.btnStart)
        val btnStop = findViewById<Button>(R.id.btnStop)
        val btnHistory = findViewById<Button>(R.id.btnHistory)
        if (isRunning) {
            // gdy w trakcie treningu pokażemy GUIs odpowiednio
            btnStart.text = "PAUZA"
            // zablokuj możliwość zmiany trybu outdoor podczas trwania treningu
            switchOutdoor.isEnabled = false
        } else if (isPaused) {
            btnStart.text = "WZNÓW"
            // podczas pauzy również nie pozwalamy zmieniać trybu (by uniknąć problemów)
            switchOutdoor.isEnabled = false
        } else {
            btnStart.text = "START"
            // gdy idle, przywróć możliwość wyboru trybu
            switchOutdoor.isEnabled = true
        }
        // przycisk Pauza ukrywamy (jeśli istnieje) aby nie mylić użytkownika
        findViewById<Button?>(R.id.btnPause)?.visibility = View.GONE
    }

    private fun startWork(resume: Boolean = false) {
        isRunning = true
        isWorkPhase = true
        isPaused = false

        // Jeśli wznawiamy, korzystamy z zachowanego remainingTime, w przeciwnym razie ustawiamy czas z aktualnej sekcji
        if (!resume) {
            remainingTime = (workIntervals.getOrNull(currentWorkIndex) ?: 30) * 1000L
        }

        tvPhaseInfo.text =
            "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound z $rounds"
        speak("Start pracy, ${workNames.getOrNull(currentWorkIndex) ?: "Praca"}")

        updateUIButtons()

        timer?.cancel()
        timer = object : CountDownTimer(remainingTime, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                remainingTime = millisUntilFinished
                tvTimer.text = formatTime(remainingTime / 1000)

                val totalTime = calculateTotalTime()
                tvTotalTime.text = "Łącznie: $totalTime"
                tvTotalTime.visibility = View.VISIBLE
                updateNotification()
            }

            override fun onFinish() {
                isRunning = false
                vibrate()
                // jeśli są kolejne sekcje pracy w tej rundzie -> idź do następnej sekcji pracy
                if (currentWorkIndex < workIntervals.size - 1) {
                    if (restAfterEachInterval && restTime > 0) {
                        speak("Czas odpoczynku")
                        startRest()
                    } else {
                        currentWorkIndex++
                        startWork()
                    }
                } else {
                    if (restTime > 0) {
                        speak("Czas odpoczynku")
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

        updateUIButtons()

        timer?.cancel()
        timer = object : CountDownTimer(remainingTime, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                remainingTime = millisUntilFinished
                tvTimer.text = formatTime(remainingTime / 1000)

                val totalTime = calculateTotalTime()
                tvTotalTime.text = "Łącznie: $totalTime"
                tvTotalTime.visibility = View.VISIBLE
                updateNotification()
            }

            override fun onFinish() {
                isRunning = false
                vibrate()

                if (restAfterEachInterval && currentWorkIndex < workIntervals.size - 1) {
                    currentWorkIndex++
                    startWork()
                } else {
                    finishRound()
                }
            }
        }.start()
    }

    private fun finishRound() {
        currentRound++
        if (currentRound > rounds) {
            // --- stop tracking first (so ostatnie aktualizacje nie dorzucą punktów podczas przygotowywania podsumowania) ---
            if (isOutdoorMode) stopOutdoorTracking()

            // --- przygotuj metadane podsumowania ---
            val endTime = System.currentTimeMillis()
            val durationSec =
                ((endTime - trainingStartTime - pausedAccumulated) / 1000L).coerceAtLeast(0L)
            val distanceMeters = totalDistanceMeters
            val routeJson = org.json.JSONArray().apply {
                for (p in routePoints) {
                    val obj = org.json.JSONObject()
                    obj.put("lat", p.latitude)
                    obj.put("lng", p.longitude)
                    put(obj)
                }
            }.toString()

            // --- uruchom SummaryActivity z danymi ---
            val intent = Intent(this, SummaryActivity::class.java)
            intent.putExtra(SummaryActivity.EXTRA_DURATION_SEC, durationSec)
            intent.putExtra(SummaryActivity.EXTRA_DISTANCE_M, distanceMeters)
            intent.putExtra(SummaryActivity.EXTRA_ROUNDS, rounds)
            intent.putExtra(SummaryActivity.EXTRA_MODE, if (isOutdoorMode) "Outdoor" else "Indoor")
            intent.putExtra(SummaryActivity.EXTRA_ROUTE_JSON, routeJson)
            startActivity(intent)

            // --- dotychczasowa logika kończąca trening ---
            timer?.cancel()
            isRunning = false
            isPaused = false

            stopTimerService()
            resetTrainingView()

            speak("Koniec treningu!")
            vibrate()

            if (isOutdoorMode) {
                routePoints.clear()
                googleMap?.clear()
            }
            updateUIButtons()
        } else {
            currentWorkIndex = 0
            startWork()
        }
    }

    private fun pauseTimer() {
        if (!isPaused) {
            pauseStartTime = System.currentTimeMillis()
        }

        isPaused = true
        timer?.cancel()
        isRunning = false
        speak("Pauza")
        updateUIButtons()
        updateNotification()
        if (isOutdoorMode) stopOutdoorTracking()
    }

    private fun stopTimer() {
        if (!isRunning && !isPaused) {
            timer?.cancel()
            resetTrainingView()
            updateUIButtons()
            stopTimerService()
            tvTotalTime.visibility = View.GONE
            if (isOutdoorMode) stopOutdoorTracking()
            return
        }

        // WAŻNE: Zatrzymaj timer PRZED pokazaniem dialogu
        val wasRunning = isRunning
        val wasPaused = isPaused

        // Zatrzymaj timer
        timer?.cancel()
        isRunning = false

        // Zapisz stan na wypadek anulowania
        val savedRemainingTime = remainingTime
        val savedIsWorkPhase = isWorkPhase
        val savedCurrentRound = currentRound
        val savedCurrentWorkIndex = currentWorkIndex

        showSaveTrainingDialog(
            wasRunning = wasRunning,
            wasPaused = wasPaused,
            savedRemainingTime = savedRemainingTime,
            savedIsWorkPhase = savedIsWorkPhase,
            savedCurrentRound = savedCurrentRound,
            savedCurrentWorkIndex = savedCurrentWorkIndex
        )
    }

    private fun showSaveTrainingDialog(
        wasRunning: Boolean,
        wasPaused: Boolean,
        savedRemainingTime: Long,
        savedIsWorkPhase: Boolean,
        savedCurrentRound: Int,
        savedCurrentWorkIndex: Int
    ) {
        AlertDialog.Builder(this)
            .setTitle("Zakończenie treningu")
            .setMessage("Czy chcesz zapisać ten trening?")
            .setPositiveButton("Zapisz") { _, _ ->
                saveTrainingAndStop()
            }
            .setNegativeButton("Nie zapisuj") { _, _ ->
                finishTrainingWithoutSaving()
            }
            .setNeutralButton("Anuluj") { dialog, _ ->
                // Przywróć stan treningu
                remainingTime = savedRemainingTime
                isWorkPhase = savedIsWorkPhase
                currentRound = savedCurrentRound
                currentWorkIndex = savedCurrentWorkIndex

                if (wasRunning) {
                    // Wznów timer
                    if (isWorkPhase) {
                        startWork(resume = true)
                    } else {
                        startRest(resume = true)
                    }
                } else if (wasPaused) {
                    // Przywróć stan pauzy
                    isPaused = true
                    updateUIButtons()
                }

                dialog.dismiss()
            }
            .setCancelable(false) // Wymuś wybór jednej z opcji
            .show()
    }

    private fun finishTrainingWithoutSaving() {
        timer?.cancel()
        isRunning = false
        isPaused = false

        // Resetuj zmienne treningu
        trainingStartTime = 0L
        pausedAccumulated = 0L
        pauseStartTime = 0L
        totalDistanceMeters = 0.0
        previousLocation = null

        resetTrainingView()
        speak("Trening zakończony")
        updateUIButtons()
        stopTimerService()
        tvTotalTime.visibility = View.GONE

        if (isOutdoorMode) {
            stopOutdoorTracking()
            routePoints.clear()
            googleMap?. clear()
        }
    }

    private fun saveTrainingAndStop() {
        // Oblicz metadane treningu
        val endTime = System.currentTimeMillis()
        val durationSec = if (trainingStartTime > 0L) {
            ((endTime - trainingStartTime - pausedAccumulated) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }

        val distanceMeters = totalDistanceMeters
        val completedRounds = if (currentRound > rounds) rounds else currentRound

        // Przygotuj dane trasy (jeśli outdoor)
        val routeJson = if (isOutdoorMode && routePoints.isNotEmpty()) {
            org.json.JSONArray().apply {
                for (p in routePoints) {
                    val obj = org.json.JSONObject()
                    obj.put("lat", p. latitude)
                    obj.put("lng", p.longitude)
                    put(obj)
                }
            }. toString()
        } else {
            "[]"
        }

        // Zapisz do bazy Room
        lifecycleScope.launch {
            try {
                val repo = com.smart.smartintervaltimer.data.TrainingRepository. getInstance(applicationContext)

                val trainingRecord = com.smart.smartintervaltimer.data.TrainingRecord(
                    timestamp = System.currentTimeMillis(),
                    durationSec = durationSec,
                    distanceM = if (isOutdoorMode) distanceMeters else 0.0,
                    rounds = completedRounds,
                    mode = if (isOutdoorMode) "Outdoor" else "Indoor",
                    routeJson = routeJson
                )

                withContext(Dispatchers.IO) {
                    repo.insert(trainingRecord)
                }

                Toast.makeText(
                    this@MainActivity,
                    "Trening zapisany ✅",
                    Toast.LENGTH_SHORT
                ).show()

                speak("Trening zapisany")

            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Błąd zapisu:  ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }

            // Zakończ trening
            finishTrainingWithoutSaving()
        }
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
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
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

    private fun setupContinuousVoiceRecognition() {
        if (! SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Rozpoznawanie mowy niedostępne", Toast.LENGTH_SHORT).show()
            return
        }

        speechRecognizer = SpeechRecognizer. createSpeechRecognizer(this)

        speechRecognizer?. setRecognitionListener(object :  RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                runOnUiThread {
                    tvVoiceStatus.visibility = View.VISIBLE
                    tvVoiceStatus.text = "🎤 Nasłuchiwanie..."
                }
            }

            override fun onBeginningOfSpeech() {
                runOnUiThread {
                    tvVoiceStatus. text = "🎤 Rozpoznaję..."
                }
            }

            override fun onRmsChanged(rmsdB: Float) {}

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                isListening = false
                runOnUiThread {
                    tvVoiceStatus.text = "⏳ Przetwarzanie..."
                }
            }

            override fun onError(error: Int) {
                isListening = false
                runOnUiThread {
                    if (continuousListening) {
                        tvVoiceStatus.text = "🎤 Nasłuchiwanie..."
                    }
                }

                // Automatyczne restartowanie nasłuchiwania
                if (continuousListening) {
                    Handler(Looper.getMainLooper()).postDelayed({
                        if (continuousListening) {
                            startContinuousListening()
                        }
                    }, 1000)
                }
            }

            override fun onResults(results:  Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer. RESULTS_RECOGNITION)
                matches?.firstOrNull()?.let { command ->
                    runOnUiThread {
                        tvVoiceStatus.text = "✅ \"$command\""
                    }
                    processVoiceCommand(command)
                }

                // Automatyczne restartowanie nasłuchiwania
                if (continuousListening) {
                    Handler(Looper. getMainLooper()).postDelayed({
                        if (continuousListening) {
                            startContinuousListening()
                        }
                    }, 500)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                matches?.firstOrNull()?.let { partial ->
                    runOnUiThread {
                        tvVoiceStatus.text = "🎤 \"$partial.. .\""
                    }
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
    }

    private fun startContinuousListening() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission. RECORD_AUDIO)
            != PackageManager. PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest. permission.RECORD_AUDIO),
                AUDIO_PERMISSION_CODE
            )
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent. EXTRA_LANGUAGE, "pl-PL")
            putExtra(RecognizerIntent. EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        speechRecognizer?. startListening(intent)
    }

    private fun stopContinuousListening() {
        continuousListening = false
        speechRecognizer?.stopListening()
        speechRecognizer?.cancel()
        isListening = false

        findViewById<Button>(R.id.btnVoice)?.text = "Włącz nasłuchiwanie głosowe"
        tvVoiceStatus.visibility = View.GONE
    }

    private fun processVoiceCommand(command: String) {
        val cmd = command.lowercase(Locale.getDefault())

        when {
            cmd.contains("start") || cmd.contains("sztart") -> {
                speak("Start")
                startTraining()
            }
            cmd.contains("pauza") || cmd.contains("pauze") || cmd.contains("stop") -> {
                if (isRunning) {
                    speak("Pauza")
                    pauseTimer()
                } else if (isPaused) {
                    speak("Stop")
                    stopTimer()
                }
            }
            cmd. contains("wznów") || cmd.contains("kontynuuj") -> {
                if (isPaused) {
                    speak("Wznawiam")
                    startTraining()
                }
            }
            cmd.contains("zakończ") || cmd.contains("koniec") || cmd.contains("stop")-> {
                if (isRunning || isPaused) {
                    speak("Kończę trening")
                    stopTimer()
                }
            }
            else -> {
                // Nie ogłaszamy błędu
            }
        }
    }

    // --- Obsługa uprawnień lokalizacji ---
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == NOTIFICATION_PERMISSION_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Powiadomienia włączone ✅", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    this,
                    "Powiadomienia wyłączone - nie zobaczysz timera na ekranie blokady",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        if (requestCode == AUDIO_PERMISSION_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager. PERMISSION_GRANTED) {
                continuousListening = true
                startContinuousListening()
                Toast.makeText(this, "Nasłuchiwanie głosowe włączone ✅", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Bez uprawnień do mikrofonu komenda głosowa nie zadziała", Toast.LENGTH_LONG).show()
            }
        }

        if (requestCode == LOCATION_REQUEST_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
                if (isOutdoorMode) {
                    startOutdoorTracking()
                }
            // Jeśli czekaliśmy na zgodę przed startem treningu
            if (!isRunning && !isPaused && isOutdoorMode) {
                startTraining()
            }
        } else {
            // Zgoda odrzucona
            Toast.makeText(
                this,
                "Bez zgody na lokalizację tryb Outdoor nie będzie działać.",
                Toast.LENGTH_LONG
            ).show()
            // Automatycznie wyłącz tryb Outdoor
            switchOutdoor.isChecked = false
            isOutdoorMode = false
        }
    }
    private fun computeTotalDistanceMeters(points: List<com.google.android.gms.maps.model.LatLng>): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        val locA = android.location.Location("A")
        val locB = android.location.Location("B")
        for (i in 1 until points.size) {
            val p1 = points[i - 1]
            val p2 = points[i]
            locA.latitude = p1.latitude
            locA.longitude = p1.longitude
            locB.latitude = p2.latitude
            locB.longitude = p2.longitude
            total += locA.distanceTo(locB)
        }
        return total
    }

    private fun startTimerService() {
        timerServiceIntent = Intent(this, TimerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(timerServiceIntent)
        } else {
            startService(timerServiceIntent)
        }
    }

    private fun stopTimerService() {
        timerServiceIntent?.let {
            stopService(it)
            timerServiceIntent = null
        }
    }

    private fun updateNotification() {
        if (!isRunning && !isPaused) return

        val phase = if (isWorkPhase) {
            "${workNames.getOrNull(currentWorkIndex) ?: "Work"} — Runda $currentRound/$rounds"
        } else {
            "Odpoczynek — Runda $currentRound/$rounds"
        }

        val remainingTimeStr = formatTime(remainingTime / 1000)
        val totalTimeStr = calculateTotalTime()

        val intent = Intent(this, TimerService::class.java).apply {
            putExtra(TimerService.EXTRA_PHASE, phase)
            putExtra(TimerService.EXTRA_REMAINING_TIME, remainingTimeStr)
            putExtra(TimerService.EXTRA_TOTAL_TIME, totalTimeStr)
            putExtra(TimerService.EXTRA_IS_PAUSED, isPaused)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun calculateTotalTime(): String {
        if (trainingStartTime == 0L) return "00:00"
        val elapsed = if (isPaused) {
            trainingStartTime + pausedAccumulated - pauseStartTime
        } else {
            System.currentTimeMillis() - trainingStartTime - pausedAccumulated
        }
        return formatTime(elapsed / 1000)
    }
}

private fun formatDistance(meters: Double): String {
    return if (meters >= 1000.0) {
        String.format(Locale.getDefault(), "Dystans: %.2f km", meters / 1000.0)
    } else {
        String.format(Locale.getDefault(), "Dystans: %.0f m", meters)
    }
}
