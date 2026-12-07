package com.puneet.batteryguardian.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.puneet.batteryguardian.R
import androidx.activity.OnBackPressedCallback

/**
 * Hosts the [SettingsFragment]. Mirrors SettingsWindow.xaml in the Windows app.
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        registerBackHandling()

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settingsContainer, SettingsFragment())
                .commit()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        if (currentFragment()?.navigateBackToRoot() == true) return true
        finish()
        return true
    }

    /**
     * Back inside a section returns to the section list, the way every settings
     * screen behaves. Without this, opening a section and pressing Back would
     * close the whole window.
     *
     * Registered on the dispatcher rather than by overriding onBackPressed: with
     * predictive back enabled on API 33+, the system drives the dispatcher and an
     * override is simply never called, so Back closed the whole screen.
     */
    private fun registerBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentFragment()?.navigateBackToRoot() == true) return
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    private fun currentFragment(): SettingsFragment? =
        supportFragmentManager.findFragmentById(R.id.settingsContainer) as? SettingsFragment
}
