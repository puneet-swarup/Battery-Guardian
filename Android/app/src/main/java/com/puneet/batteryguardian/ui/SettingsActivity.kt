package com.puneet.batteryguardian.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.puneet.batteryguardian.R

/**
 * Hosts the [SettingsFragment]. Mirrors SettingsWindow.xaml in the Windows app.
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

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
     */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (currentFragment()?.navigateBackToRoot() == true) return
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun currentFragment(): SettingsFragment? =
        supportFragmentManager.findFragmentById(R.id.settingsContainer) as? SettingsFragment
}
