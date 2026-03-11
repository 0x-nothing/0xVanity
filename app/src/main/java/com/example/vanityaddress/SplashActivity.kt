package com.example.vanityaddress

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class SplashActivity : AppCompatActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val splashText = "0xVanity"
    private var typeIndex = 0
    private var cursorVisible = true
    private var typeRunnable: Runnable? = null
    private var cursorRunnable: Runnable? = null
    private var launchRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        val textView = findViewById<TextView>(R.id.tvSplashText)
        val cursorView = findViewById<TextView>(R.id.tvSplashCursor)

        typeRunnable = object : Runnable {
            override fun run() {
                if (typeIndex <= splashText.length) {
                    textView.text = splashText.substring(0, typeIndex)
                    typeIndex += 1
                    handler.postDelayed(this, 80L)
                }
            }
        }

        cursorRunnable = object : Runnable {
            override fun run() {
                cursorVisible = !cursorVisible
                cursorView.text = if (cursorVisible) "_" else " "
                handler.postDelayed(this, 350L)
            }
        }

        handler.post(typeRunnable!!)
        handler.post(cursorRunnable!!)

        val totalMs = 80L * splashText.length + 400L
        launchRunnable = Runnable {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
        handler.postDelayed(launchRunnable!!, totalMs)
    }

    override fun onDestroy() {
        typeRunnable?.let { handler.removeCallbacks(it) }
        cursorRunnable?.let { handler.removeCallbacks(it) }
        launchRunnable?.let { handler.removeCallbacks(it) }
        super.onDestroy()
    }
}
