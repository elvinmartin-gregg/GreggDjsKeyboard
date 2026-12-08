package com.greggdjs.keyboard

import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import com.greggdjs.keyboard.prefs.KeyboardPreferences

/**
 * Gboard-modeled Handwriting Settings screen for Gregg Shorthand (Diamond Jubilee Series).
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val prefs = KeyboardPreferences(this)

        val tvDwellValue: TextView = findViewById(R.id.tvDwellValue)
        val seekDwell: SeekBar = findViewById(R.id.seekDwellDelay)

        val tvScaleValue: TextView = findViewById(R.id.tvScaleValue)
        val seekScale: SeekBar = findViewById(R.id.seekStrokeScale)

        val tvInkWidthValue: TextView = findViewById(R.id.tvInkWidthValue)
        val seekInkWidth: SeekBar = findViewById(R.id.seekInkWidth)

        val swAutoSpace: SwitchMaterial = findViewById(R.id.swAutoSpace)
        val swAutoCap: SwitchMaterial = findViewById(R.id.swAutoCap)
        val swDoubleSpacePeriod: SwitchMaterial = findViewById(R.id.swDoubleSpacePeriod)
        val swShowBreakdown: SwitchMaterial = findViewById(R.id.swShowBreakdown)
        val swHaptic: SwitchMaterial = findViewById(R.id.swHaptic)
        val btnDone: Button = findViewById(R.id.btnSettingsDone)

        // 1. Auto-commit dwell speed (0 = manual, 300..2000 ms)
        fun updateDwellLabel(ms: Int) {
            tvDwellValue.text = if (ms == 0) "Manual (Tap Space or Candidate)" else "${ms} ms"
        }
        seekDwell.max = 2000
        seekDwell.progress = prefs.autoCommitDelayMs
        updateDwellLabel(prefs.autoCommitDelayMs)
        seekDwell.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val snapped = if (progress < 250) 0 else (progress / 50) * 50
                prefs.autoCommitDelayMs = snapped
                updateDwellLabel(snapped)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // 2. Proportional 1U Stroke Scale (65% .. 145%)
        fun updateScaleLabel(mult: Float) {
            tvScaleValue.text = "${(mult * 100).toInt()}%"
        }
        seekScale.max = 80 // maps 0..80 -> 0.65..1.45
        seekScale.progress = ((prefs.strokeScaleMultiplier - 0.65f) * 100f).toInt().coerceIn(0, 80)
        updateScaleLabel(prefs.strokeScaleMultiplier)
        seekScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val mult = 0.65f + (progress / 100f)
                prefs.strokeScaleMultiplier = mult
                updateScaleLabel(mult)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // 3. Ink Width (2.0 dp .. 6.5 dp)
        fun updateInkLabel(dp: Float) {
            tvInkWidthValue.text = "${String.format(java.util.Locale.US, "%.1f", dp)} dp"
        }
        seekInkWidth.max = 45
        seekInkWidth.progress = ((prefs.inkStrokeWidthDp - 2.0f) * 10f).toInt().coerceIn(0, 45)
        updateInkLabel(prefs.inkStrokeWidthDp)
        seekInkWidth.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val dp = 2.0f + (progress / 10f)
                prefs.inkStrokeWidthDp = dp
                updateInkLabel(dp)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        swAutoSpace.isChecked = prefs.autoSpaceAfterCommit
        swAutoSpace.setOnCheckedChangeListener { _, checked -> prefs.autoSpaceAfterCommit = checked }

        swAutoCap.isChecked = prefs.autoCapitalize
        swAutoCap.setOnCheckedChangeListener { _, checked -> prefs.autoCapitalize = checked }

        swDoubleSpacePeriod.isChecked = prefs.doubleSpacePeriod
        swDoubleSpacePeriod.setOnCheckedChangeListener { _, checked -> prefs.doubleSpacePeriod = checked }

        swShowBreakdown.isChecked = prefs.showStrokeBreakdown
        swShowBreakdown.setOnCheckedChangeListener { _, checked -> prefs.showStrokeBreakdown = checked }

        swHaptic.isChecked = prefs.hapticFeedback
        swHaptic.setOnCheckedChangeListener { _, checked -> prefs.hapticFeedback = checked }

        btnDone.setOnClickListener { finish() }
    }
}
