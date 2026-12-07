package io.github.lukas0923xcv.phonelauncher.settings

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import io.github.lukas0923xcv.phonelauncher.R

class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { setText(R.string.open_launcher_settings) })
    }
}
