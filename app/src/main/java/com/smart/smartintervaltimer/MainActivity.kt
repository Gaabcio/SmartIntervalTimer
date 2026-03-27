package com.smart.smartintervaltimer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.widget.Button
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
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
import androidx.activity.OnBackPressedCallback

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener, OnMapReadyCallback {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var continuousListening = false
    private lateinit var tvVoiceStatus:  TextView
    private lateinit var tvPhaseInfo: TextView
    private lateinit var tvTimer: TextView
    private lateinit var tvTotalTime: TextView
    private lateinit var layout: LinearLayout
    private lateinit var tts: TextToSpeech
    private lateinit var spinnerLanguage: Spinner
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
    private var backPressedTime: Long = 0
    private val BACK_PRESS_INTERVAL = 2000L
    private val TAG = "MainActivity"

    // LocationService for background GPS tracking
    private var locationService: LocationService? = null
    private var isLocationServiceBound = false
    private val locationServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as LocationService.LocalBinder
            locationService = binder.getService()
            isLocationServiceBound = true
            locationService?.setLocationListener(locationUpdateListener)
            Log.d(TAG, "LocationService connected")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            locationService = null
            isLocationServiceBound = false
            Log.d(TAG, "LocationService disconnected")
        }
    }

    private val locationUpdateListener = object : LocationService.LocationUpdateListener {
        override fun onLocationUpdate(latLng: LatLng, totalDistance: Double) {
            runOnUiThread {
                totalDistanceMeters = totalDistance
                tvLiveDistance.text = formatDistance(totalDistanceMeters)
            }
        }

        override fun onRoutePointsUpdate(points: List<LatLng>) {
            runOnUiThread {
                routePoints.clear()
                routePoints.addAll(points)
                updateRouteOnMap()
            }
        }
    }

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

    private val onBackPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (backPressedTime + BACK_PRESS_INTERVAL > System.currentTimeMillis()) {
                finishAffinity()
            } else {
                Toast.makeText(this@MainActivity, getString(R.string.main_toast_exit), Toast.LENGTH_SHORT).show()
                backPressedTime = System.currentTimeMillis()
            }
        }
    }

    companion object {
        private const val LOCATION_REQUEST_CODE = 222
        private const val BACKGROUND_LOCATION_REQUEST_CODE = 223
        private const val MAPVIEW_BUNDLE_KEY = "MapViewBundleKey"
        private const val NOTIFICATION_PERMISSION_CODE = 333
        private const val AUDIO_PERMISSION_CODE = 444
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setupContinuousVoiceRecognition()

        onBackPressedDispatcher.addCallback(this, onBackPressedCallback)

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
        spinnerLanguage = findViewById(R.id.spinnerLanguage)

        // Setup language spinner
        setupLanguageSpinner()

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

        // Obsługa trybu Outdoor:
        // - samo przełączenie NIE startuje śledzenia trasy ani liczenia dystansu
        // - ma jedynie pokazać mapę i (jeśli są uprawnienia) wycentrować ją na obecnej lokalizacji
        switchOutdoor.setOnCheckedChangeListener { _, isChecked ->
            isOutdoorMode = isChecked
            if (isOutdoorMode) {
                mapCard.visibility = View.VISIBLE
                tvLiveDistance.visibility = View.VISIBLE

                // Jeśli mamy już zgodę na lokalizację i zainicjalizowaną mapę,
                // tylko wycentruj kamerę na bieżącym położeniu (bez rozpoczęcia śledzenia).
                if (ActivityCompat.checkSelfPermission(
                        this,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    centerMapOnCurrentLocation()
                }
            } else {
                mapCard.visibility = View.GONE
                tvLiveDistance.visibility = View.GONE
                // Jeśli trwa trening outdoor, zatrzymaj GPS;
                // jeśli trening nie trwa, to i tak śledzenie nie jest aktywne.
                stopOutdoorTracking()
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

        loadPrefsIntervals()
        resetTrainingView()

        btnStart.setOnClickListener {
            if (!isRunning) {
                startTraining()
            } else {

                pauseTimer()
            }
        }
        btnStop.setOnClickListener { stopTimer() }

        btnVoice.setOnClickListener {
            if (continuousListening) {
                // Wyłącz ciągłe nasłuchiwanie
                stopContinuousListening()
                Toast.makeText(this, getString(R.string.main_toast_voice_disabled), Toast.LENGTH_SHORT).show()
            } else {
                // Włącz ciągłe nasłuchiwanie
                continuousListening = true
                startContinuousListening()
                btnVoice.text = getString(R.string.main_btn_voice_disable)
                tvVoiceStatus.visibility = View. VISIBLE
                tvVoiceStatus.text = getString(R.string.main_voice_status_starting)
                Toast.makeText(this, getString(R.string.main_toast_voice_enabled), Toast.LENGTH_LONG).show()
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
                    val name = obj.optString("name", "").ifBlank { getString(R.string.main_work_default) + " ${i + 1}" }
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
        workNames = mutableListOf(getString(R.string.main_work_default))
    }

    private fun setupLanguageSpinner() {
        val languages = arrayOf(getString(R.string.language_pl), getString(R.string.language_en))
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, languages)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerLanguage.adapter = adapter

        // Set current language
        val currentLang = LocaleHelper.getCurrentLang(this)
        val currentPosition = if (currentLang.startsWith("pl", ignoreCase = true)) 0 else 1
        
        var isInitializing = true
        spinnerLanguage.setSelection(currentPosition)

        // Handle language change
        spinnerLanguage.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isInitializing) {
                    isInitializing = false
                    return
                }
                
                val newLang = if (position == 0) "pl" else "en"
                if (LocaleHelper.getCurrentLang(this@MainActivity) != newLang) {
                    LocaleHelper.setLocale(this@MainActivity, newLang)
                    val langName = if (newLang == "pl") "Polski" else "English"
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.language_changed, langName),
                        Toast.LENGTH_SHORT
                    ).show()
                    recreate()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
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
            tvPhaseInfo.text = getString(
                R.string.main_phase_info,
                workNames.getOrNull(currentWorkIndex) ?: getString(R.string.main_work_default),
                currentRound,
                rounds
            )
        } else {
            tvPhaseInfo.text = getString(
                R.string.main_phase_info,
                workNames.getOrNull(currentWorkIndex) ?: getString(R.string.main_work_default),
                currentRound,
                rounds
            )
        }

        mapView.onResume()
        
        // Update UI with latest data from LocationService when returning to app
        if (isLocationServiceBound && locationService != null && isOutdoorMode) {
            totalDistanceMeters = locationService!!.getTotalDistance()
            tvLiveDistance.text = formatDistance(totalDistanceMeters)
            
            val servicePoints = locationService!!.getRoutePoints()
            routePoints.clear()
            routePoints.addAll(servicePoints)
            updateRouteOnMap()
        }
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
                else -> speak(getString(R.string.main_speak_command_not_recognized))
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
        
        // Rebind to LocationService if we're tracking outdoor
        if (isOutdoorMode && (isRunning || isPaused) && !isLocationServiceBound) {
            bindService(
                Intent(this, LocationService::class.java),
                locationServiceConnection,
                Context.BIND_AUTO_CREATE
            )
        }
    }

    override fun onStop() {
        super.onStop()
        mapView.onStop()
        // Note: We don't unbind here - let the service continue tracking in background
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
        
        // Unbind from LocationService but don't stop it (it will stop when training ends)
        if (isLocationServiceBound) {
            locationService?.setLocationListener(null)
            unbindService(locationServiceConnection)
            isLocationServiceBound = false
        }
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
        tvPhaseInfo.text = getString(
            R.string.main_phase_info,
            workNames.getOrNull(0) ?: getString(R.string.main_work_default),
            currentRound,
            rounds
        )
        isPaused = false
        isRunning = false

        tvTotalTime.visibility = View.GONE
        tvTotalTime.text = getString(R.string.main_total_time_label, "00:00")
        updateUIButtons()

        if (isOutdoorMode) {
            routePoints.clear()
            googleMap?.clear()
            locationService?.clearRouteData()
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
            // Resume GPS tracking if outdoor mode
            if (isOutdoorMode) resumeOutdoorTracking()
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
            // Start śledzenia OUTDOOR tylko przy starcie treningu.
            // Jeśli nie ma zgody — poproś użytkownika i wyjdź,
            // a po udzieleniu zgody onRequestPermissionsResult ponownie uruchomi trening.
            if (
                ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                    LOCATION_REQUEST_CODE
                )
                return
            }
            startOutdoorTracking()
        }
        startWork()
        updateUIButtons()
    }

    // Outdoor obsługa GPS - now uses LocationService for background tracking
    private fun startOutdoorTracking() {
        // Check and request background location permission on Android 10+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) {
                // Show explanation and request permission
                AlertDialog.Builder(this)
                    .setTitle("Uprawnienie do lokalizacji w tle")
                    .setMessage("Aby śledzić trasę gdy ekran jest wyłączony lub aplikacja w tle, potrzebne jest uprawnienie 'Zezwalaj cały czas' dla lokalizacji.")
                    .setPositiveButton("OK") { _, _ ->
                        ActivityCompat.requestPermissions(
                            this,
                            arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                            BACKGROUND_LOCATION_REQUEST_CODE
                        )
                    }
                    .setNegativeButton("Anuluj", null)
                    .show()
            }
        }

        // Enable location layer on map
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED
        ) {
            googleMap?.isMyLocationEnabled = true
        }

        // Clear previous route data
        routePoints.clear()
        totalDistanceMeters = 0.0
        previousLocation = null

        // Start LocationService for background GPS tracking
        val serviceIntent = Intent(this, LocationService::class.java).apply {
            action = LocationService.ACTION_START_TRACKING
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        // Bind to service to receive location updates
        bindService(
            Intent(this, LocationService::class.java),
            locationServiceConnection,
            Context.BIND_AUTO_CREATE
        )

        Log.d(TAG, "Started outdoor tracking via LocationService")
    }

    private fun stopOutdoorTracking() {
        // Stop the LocationService
        val serviceIntent = Intent(this, LocationService::class.java).apply {
            action = LocationService.ACTION_STOP_TRACKING
        }
        startService(serviceIntent)

        // Unbind from service
        if (isLocationServiceBound) {
            locationService?.setLocationListener(null)
            unbindService(locationServiceConnection)
            isLocationServiceBound = false
        }
        locationService = null

        Log.d(TAG, "Stopped outdoor tracking")
    }

    private fun pauseOutdoorTracking() {
        val serviceIntent = Intent(this, LocationService::class.java).apply {
            action = LocationService.ACTION_PAUSE_TRACKING
        }
        startService(serviceIntent)
        Log.d(TAG, "Paused outdoor tracking")
    }

    private fun resumeOutdoorTracking() {
        val serviceIntent = Intent(this, LocationService::class.java).apply {
            action = LocationService.ACTION_RESUME_TRACKING
        }
        startService(serviceIntent)
        Log.d(TAG, "Resumed outdoor tracking")
    }

    // Jednorazowe wycentrowanie mapy na bieżącej lokalizacji (bez śledzenia trasy i liczenia dystansu)
    @SuppressLint("MissingPermission")
    private fun centerMapOnCurrentLocation() {
        val map = googleMap ?: return
        val provider = fusedLocationProvider ?: return

        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        provider.lastLocation
            .addOnSuccessListener { location ->
                val loc = location ?: return@addOnSuccessListener
                val target = LatLng(loc.latitude, loc.longitude)
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(target, 17f))
            }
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

        tvPhaseInfo.text = getString(
            R.string.main_phase_info,
            workNames.getOrNull(currentWorkIndex) ?: getString(R.string.main_work_default),
            currentRound,
            rounds
        )
        speak(getString(
            R.string.main_speak_work_start,
            workNames.getOrNull(currentWorkIndex) ?: getString(R.string.main_work_default)
        ))

        updateUIButtons()

        timer?.cancel()
        timer = object : CountDownTimer(remainingTime, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                remainingTime = millisUntilFinished
                tvTimer.text = formatTime(remainingTime / 1000)

                val totalTime = calculateTotalTime()
                tvTotalTime.text = getString(R.string.main_total_time_label, totalTime)
                tvTotalTime.visibility = View.VISIBLE
                updateNotification()
            }

            override fun onFinish() {
                isRunning = false
                vibrate()
                if (currentWorkIndex < workIntervals.size - 1) {
                    if (restAfterEachInterval && restTime > 0) {
                        speak(getString(R.string.main_speak_rest_time))
                        startRest()
                    } else {
                        currentWorkIndex++
                        startWork()
                    }
                } else {
                    if (restTime > 0) {
                        speak(getString(R.string.main_speak_rest_time))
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

        tvPhaseInfo.text = getString(R.string.main_phase_rest, currentRound, rounds)
        speak(getString(R.string.main_speak_rest_round, currentRound, rounds))

        updateUIButtons()

        timer?.cancel()
        timer = object : CountDownTimer(remainingTime, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                remainingTime = millisUntilFinished
                tvTimer.text = formatTime(remainingTime / 1000)

                val totalTime = calculateTotalTime()
                tvTotalTime.text = getString(R.string.main_total_time_label, totalTime)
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
            if (isOutdoorMode) stopOutdoorTracking()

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

            val intent = Intent(this, SummaryActivity::class.java)
            intent.putExtra(SummaryActivity.EXTRA_DURATION_SEC, durationSec)
            intent.putExtra(SummaryActivity.EXTRA_DISTANCE_M, distanceMeters)
            intent.putExtra(SummaryActivity.EXTRA_ROUNDS, rounds)
            intent.putExtra(SummaryActivity.EXTRA_MODE, if (isOutdoorMode) "Outdoor" else "Indoor")
            intent.putExtra(SummaryActivity.EXTRA_ROUTE_JSON, routeJson)
            startActivity(intent)

            timer?.cancel()
            isRunning = false
            isPaused = false

            stopTimerService()
            resetTrainingView()

            speak(getString(R.string.main_speak_training_end))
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
        speak(getString(R.string.main_speak_pause))
        updateUIButtons()
        updateNotification()
        // Don't stop GPS tracking on pause - just pause it so we continue collecting points
        if (isOutdoorMode) pauseOutdoorTracking()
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

        val wasRunning = isRunning
        val wasPaused = isPaused

        timer?.cancel()
        isRunning = false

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
            .setTitle(getString(R.string.main_dialog_finish_title))
            .setMessage(getString(R.string.main_dialog_finish_message))
            .setPositiveButton(getString(R.string.main_dialog_save)) { _, _ ->
                saveTrainingAndStop()
            }
            .setNegativeButton(getString(R.string.main_dialog_dont_save)) { _, _ ->
                finishTrainingWithoutSaving()
            }
            .setNeutralButton(getString(R.string.settings_btn_cancel)) { dialog, _ ->
                // Przywróć stan treningu
                remainingTime = savedRemainingTime
                isWorkPhase = savedIsWorkPhase
                currentRound = savedCurrentRound
                currentWorkIndex = savedCurrentWorkIndex

                if (wasRunning) {
                    if (isWorkPhase) {
                        startWork(resume = true)
                    } else {
                        startRest(resume = true)
                    }
                } else if (wasPaused) {
                    isPaused = true
                    updateUIButtons()
                }

                dialog.dismiss()
            }
            .setCancelable(false)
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
        speak(getString(R.string.main_speak_training_finished))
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
            val currentLang = LocaleHelper.getCurrentLang(this)
            tts.language = if (currentLang.startsWith("pl", ignoreCase = true)) {
                Locale("pl", "PL")
            } else {
                Locale.US
            }
        }
    }

    private fun setupContinuousVoiceRecognition() {
        if (! SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, getString(R.string.main_toast_voice_unavailable), Toast.LENGTH_SHORT).show()
            return
        }

        speechRecognizer = SpeechRecognizer. createSpeechRecognizer(this)

        speechRecognizer?. setRecognitionListener(object :  RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                runOnUiThread {
                    tvVoiceStatus.visibility = View.VISIBLE
                    tvVoiceStatus.text = getString(R.string.main_voice_status_listening)
                }
            }

            override fun onBeginningOfSpeech() {
                runOnUiThread {
                    tvVoiceStatus. text = getString(R.string.main_voice_status_recognizing)
                }
            }

            override fun onRmsChanged(rmsdB: Float) {}

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                isListening = false
                runOnUiThread {
                    tvVoiceStatus.text = getString(R.string.main_voice_status_processing)
                }
            }

            override fun onError(error: Int) {
                isListening = false
                runOnUiThread {
                    if (continuousListening) {
                        tvVoiceStatus.text = getString(R.string.main_voice_status_listening)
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
                        tvVoiceStatus.text = getString(R.string.main_voice_status_command, command)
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
                        tvVoiceStatus.text = getString(R.string.main_voice_status_partial, partial)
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

        findViewById<Button>(R.id.btnVoice)?.text = getString(R.string.main_btn_voice_enable)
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
                Toast.makeText(this, getString(R.string.main_toast_notifications_enabled), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.main_toast_notifications_disabled),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        if (requestCode == AUDIO_PERMISSION_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager. PERMISSION_GRANTED) {
                continuousListening = true
                startContinuousListening()
                Toast.makeText(this, getString(R.string.main_toast_audio_permission_granted), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, getString(R.string.main_toast_audio_permission_denied), Toast.LENGTH_LONG).show()
            }
        }

        if (requestCode == LOCATION_REQUEST_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (isOutdoorMode) {
                    // Jeśli trening już wystartował (lub wznawiamy) – zacznij śledzić trasę
                    if (isRunning || isPaused) {
                        startOutdoorTracking()
                    } else {
                        // Jeśli zgoda była wymagana przy starcie treningu (przycisk START),
                        // startTraining został przerwany wcześniej i trzeba go wznowić.
                        startTraining()
                    }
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
            getString(
                R.string.main_notification_phase_work,
                workNames.getOrNull(currentWorkIndex) ?: getString(R.string.main_work_default),
                currentRound,
                rounds
            )
        } else {
            getString(R.string.main_notification_phase_rest, currentRound, rounds)
        }

        val remainingTimeStr = formatTime(remainingTime / 1000)
        val totalTimeStr = calculateTotalTime()
        
        // Sformatuj powiadomienie z poprawnym lokalem
        val notificationText = getString(R.string.timer_service_notification_text, remainingTimeStr, totalTimeStr)

        val intent = Intent(this, TimerService::class.java).apply {
            putExtra(TimerService.EXTRA_PHASE, phase)
            putExtra(TimerService.EXTRA_REMAINING_TIME, remainingTimeStr)
            putExtra(TimerService.EXTRA_TOTAL_TIME, totalTimeStr)
            putExtra(TimerService.EXTRA_NOTIFICATION_TEXT, notificationText)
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

    private fun formatDistance(meters: Double): String {
        return if (meters >= 1000.0) {
            String.format(Locale.getDefault(), getString(R.string.main_distance_format_km), meters / 1000.0)
        } else {
            String.format(Locale.getDefault(), getString(R.string.main_distance_format_m), meters)
        }
    }
}
