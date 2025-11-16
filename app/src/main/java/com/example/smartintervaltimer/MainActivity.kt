package com.example.smartintervaltimer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.*
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.util.*

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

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

    private var isOutdoorMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvPhaseInfo = findViewById(R.id.tvPhaseInfo)
        tvTimer = findViewById(R.id.tvTimer)
        layout = findViewById(R.id.mainLayout)

        val btnStart = findViewById<Button>(R.id.btnStart)
        val btnPause = findViewById<Button>(R.id.btnPause)
        val btnStop = findViewById<Button>(R.id.btnStop)
        val btnVoice = findViewById<Button>(R.id.btnVoice)
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        tts = TextToSpeech(this, this)

        btnStart.setOnClickListener { startTraining() }
        btnPause.setOnClickListener { pauseTimer() }
        btnStop.setOnClickListener { stopTimer() }
        btnVoice.setOnClickListener { startVoiceRecognition() }

        val rgMode = findViewById<RadioGroup>(R.id.rgMode)
        val rbIndoor = findViewById<RadioButton>(R.id.rbIndoor)
        val rbOutdoor = findViewById<RadioButton>(R.id.rbOutdoor)

        rgMode.setOnCheckedChangeListener { _, checkedId ->
            isOutdoorMode = checkedId == R.id.rbOutdoor
            if (isOutdoorMode) {
                Toast.makeText(this, "Tryb: Outdoor (GPS zostanie włączony przy starcie treningu)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Tryb: Indoor", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        workTime = prefs.getInt("work_time", 30)
        restTime = prefs.getInt("rest_time", 10)
        rounds = prefs.getInt("rounds", 8)
        resetTrainingView()
    }

    private fun resetTrainingView() {
        currentRound = 1
        isWorkPhase = true
        remainingTime = workTime * 1000L
        tvTimer.text = String.format("00:%02d", workTime)
        tvPhaseInfo.text = "Trening! Runda $currentRound z $rounds"
    }

    private fun startTraining() {
        if (isRunning) return
        currentRound = 1
        isWorkPhase = true
        startWork()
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
            isRunning = false
        } else {
            startWork()
        }
    }

    private fun pauseTimer() {
        timer?.cancel()
        isRunning = false
        speak("Pauza")
    }

    private fun stopTimer() {
        timer?.cancel()
        isRunning = false
        resetTrainingView()
        speak("Trening zakończony")
    }

    // --- TYLKO WIBRACJE ---
    private fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        if (v != null && v.hasVibrator()) {
            Toast.makeText(this, "Wibracja!", Toast.LENGTH_SHORT).show()
            // reszta funkcji...
        } else {
            Toast.makeText(this, "Brak wsparcia dla wibracji", Toast.LENGTH_SHORT).show()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v?.vibrate(VibrationEffect.createOneShot(800, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            v?.vibrate(350)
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

    override fun onDestroy() {
        tts.stop()
        tts.shutdown()
        super.onDestroy()
    }
}