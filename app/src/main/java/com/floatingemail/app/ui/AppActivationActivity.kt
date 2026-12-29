package com.floatingemail.app.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.floatingemail.app.R
import com.floatingemail.app.data.AppPrefs
import com.floatingemail.app.data.LicenseManager
import kotlinx.coroutines.launch

class AppActivationActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (AppPrefs.isLicenseActive()) { goToDashboard(); return }
        setContentView(R.layout.activity_app_activation)
        if (intent.getBooleanExtra(EXTRA_LOGGED_OUT, false)) ToastHelper.showBranded(this, "Logged out successfully!")
        val etKey = findViewById<EditText>(R.id.et_license_key)
        val btnActivate = findViewById<Button>(R.id.btn_activate_app)
        btnActivate.setOnClickListener {
            btnActivate.isEnabled = false; btnActivate.text = "VERIFYING..."
            val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
            lifecycleScope.launch {
                lifecycleScope.launch { val res = LicenseManager.verifyAndActivateSuspend(this@AppActivationActivity, etKey.text.toString().trim(), deviceId)
                btnActivate.isEnabled = true; btnActivate.text = "ACTIVATE APP"
                if (res.success) { ToastHelper.showBranded(this@AppActivationActivity, res.message); goToDashboard() }
                else Toast.makeText(this@AppActivationActivity, res.message, Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun goToDashboard() { startActivity(Intent(this, MainActivity::class.java)); finish() }
    companion object { const val EXTRA_LOGGED_OUT = "extra_logged_out" }
}
