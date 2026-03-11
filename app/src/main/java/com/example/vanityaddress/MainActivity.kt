package com.example.vanityaddress

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.vanityaddress.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.pow

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var generationJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnStartStop.setOnClickListener {
            if (generationJob?.isActive == true) stopGeneration() else startGeneration()
        }

        binding.btnCopyAddress.setOnClickListener {
            copyText(binding.tvAddressValue.text?.toString().orEmpty())
        }

        binding.btnCopyPrivateKey.setOnClickListener {
            copyText(binding.tvPrivateKeyValue.text?.toString().orEmpty())
        }

        renderIdle()
    }

    override fun onDestroy() {
        generationJob?.cancel()
        super.onDestroy()
    }

    private fun startGeneration() {
        val suffix = normalizeSuffix(binding.etSuffix.text?.toString().orEmpty())
        when {
            suffix.isEmpty() -> {
                binding.tvStatus.text = getString(R.string.status_error, getString(R.string.error_suffix_empty))
                setMetricsHighlight(false)
                return
            }
            !suffix.matches(Regex("^[0-9a-f]+$")) -> {
                binding.tvStatus.text = getString(R.string.status_error, getString(R.string.error_suffix_hex))
                setMetricsHighlight(false)
                return
            }
            suffix.length > 40 -> {
                binding.tvStatus.text = getString(R.string.status_error, getString(R.string.error_suffix_length))
                setMetricsHighlight(false)
                return
            }
        }

        generationJob?.cancel()

        val expectedAttempts = 16.0.pow(suffix.length.toDouble())
        binding.btnStartStop.text = getString(R.string.stop)
        binding.tvStatus.text = getString(R.string.status_running)
        setMetricsHighlight(true)
        binding.tvAddressValue.text = "-"
        binding.tvPrivateKeyValue.text = "-"
        binding.tvExpected.text = getString(
            R.string.expected_format,
            formatLargeNumber(expectedAttempts),
            formatEta(expectedAttempts)
        )
        binding.tvEta.text = getString(R.string.eta_default)

        generationJob = lifecycleScope.launch {
            var lastUiUpdateMs = 0L

            val outcome = runCatching {
                withContext(Dispatchers.Default) {
                    VanityGenerator.findBySuffix(
                        suffix = suffix,
                        threadCount = maxOf(1, Runtime.getRuntime().availableProcessors()),
                        shouldStop = { !isActive },
                        onProgress = { attempts, elapsedMs ->
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastUiUpdateMs < 200L) return@findBySuffix
                            lastUiUpdateMs = now

                            val elapsedSec = elapsedMs / 1000.0
                            val speed = if (elapsedSec > 0.0) attempts / elapsedSec else 0.0
                            val etaSec = if (speed > 0.0) expectedAttempts / speed else Double.POSITIVE_INFINITY

                            runOnUiThread {
                                binding.tvAttempts.text = getString(R.string.attempts_format, attempts)
                                binding.tvSpeed.text = getString(R.string.speed_format, speed)
                                binding.tvEta.text = getString(R.string.eta_format, formatEta(etaSec))
                            }
                        }
                    )
                }
            }

            if (!isActive) return@launch

            outcome.onFailure { error ->
                renderStopped()
                binding.tvStatus.text = getString(R.string.status_error, error.message ?: "unknown")
            }

            outcome.getOrNull()?.let { found ->
                renderStopped()
                binding.tvStatus.text = getString(R.string.status_found, found.elapsedMs / 1000.0)
                binding.tvAttempts.text = getString(R.string.attempts_format, found.attempts)
                val speed = if (found.elapsedMs > 0) found.attempts * 1000.0 / found.elapsedMs else 0.0
                binding.tvSpeed.text = getString(R.string.speed_format, speed)
                binding.tvAddressValue.text = found.address
                binding.tvPrivateKeyValue.text = found.privateKey
                binding.tvEta.text = getString(R.string.eta_format, "0s")
            } ?: run {
                if (outcome.isSuccess) {
                    renderStopped()
                }
            }
        }
    }

    private fun stopGeneration() {
        generationJob?.cancel()
        generationJob = null
        renderStopped()
    }

    private fun renderIdle() {
        binding.btnStartStop.text = getString(R.string.generate)
        binding.tvStatus.text = getString(R.string.status_idle)
        setMetricsHighlight(false)
        binding.tvAttempts.text = getString(R.string.attempts_default)
        binding.tvSpeed.text = getString(R.string.speed_default)
        binding.tvExpected.text = getString(R.string.expected_default)
        binding.tvEta.text = getString(R.string.eta_default)
        binding.tvAddressValue.text = "-"
        binding.tvPrivateKeyValue.text = "-"
    }

    private fun renderStopped() {
        binding.btnStartStop.text = getString(R.string.generate)
        setMetricsHighlight(false)
        if (binding.tvStatus.text == getString(R.string.status_running)) {
            binding.tvStatus.text = getString(R.string.status_stopped)
        }
    }

    private fun copyText(value: String) {
        if (value.isBlank() || value == "-") {
            Toast.makeText(this, R.string.nothing_to_copy, Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("text", value))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun normalizeSuffix(value: String): String {
        val trimmed = value.trim().lowercase(Locale.US)
        return if (trimmed.startsWith("0x")) trimmed.drop(2) else trimmed
    }

    private fun formatEta(seconds: Double): String {
        if (!seconds.isFinite()) return "-"
        if (seconds < 1.0) return "<1s"
        if (seconds < 60.0) return String.format(Locale.US, "%.0fs", seconds)
        if (seconds < 3600.0) return String.format(Locale.US, "%.1fm", seconds / 60.0)
        if (seconds < 86400.0) return String.format(Locale.US, "%.1fh", seconds / 3600.0)
        return String.format(Locale.US, "%.1fd", seconds / 86400.0)
    }

    private fun formatLargeNumber(value: Double): String {
        return when {
            value >= 1e12 -> String.format(Locale.US, "%.1fT", value / 1e12)
            value >= 1e9 -> String.format(Locale.US, "%.1fB", value / 1e9)
            value >= 1e6 -> String.format(Locale.US, "%.1fM", value / 1e6)
            value >= 1e3 -> String.format(Locale.US, "%.1fK", value / 1e3)
            else -> String.format(Locale.US, "%.0f", value)
        }
    }

    private fun setMetricsHighlight(active: Boolean) {
        val color = if (active) getColor(R.color.primary) else getColor(R.color.border)
        val strokeDp = if (active) 2 else 1
        binding.cardMetrics.setStrokeColor(color)
        binding.cardMetrics.strokeWidth = dpToPx(strokeDp)
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}
