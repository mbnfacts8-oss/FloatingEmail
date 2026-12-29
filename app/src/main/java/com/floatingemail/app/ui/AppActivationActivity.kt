package com.floatingemail.app.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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
            val enteredKey = etKey.text.toString().trim().uppercase()
            if (enteredKey == "MIA-OWNER" || enteredKey.startsWith("MIA-OWNER-")) {
                showOwnerPinDialog(enteredKey, btnActivate)
                return@setOnClickListener
            }

            btnActivate.isEnabled = false; btnActivate.text = "VERIFYING..."
            val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
            lifecycleScope.launch {
                val res = LicenseManager.verifyAndActivateSuspend(this@AppActivationActivity, enteredKey, deviceId)
                btnActivate.isEnabled = true; btnActivate.text = "ACTIVATE APP"
                if (res.success) {
                    ToastHelper.showBranded(this@AppActivationActivity, res.message)
                    goToDashboard()
                } else {
                    Toast.makeText(this@AppActivationActivity, res.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showOwnerPinDialog(ownerKey: String, btnActivate: Button) {
        val input = EditText(this).apply {
            hint = "Enter Owner PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val container = LinearLayout(this).apply {
            setPadding(48, 24, 48, 0)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle("Owner Access")
            .setMessage("Verify PIN to open MIA Owner Admin Panel")
            .setView(container)
            .setPositiveButton("Unlock") { _, _ ->
                val pin = input.text.toString().trim()
                btnActivate.isEnabled = false; btnActivate.text = "VERIFYING..."
                lifecycleScope.launch {
                    val ok = LicenseManager.verifyOwnerKey(ownerKey, pin)
                    btnActivate.isEnabled = true; btnActivate.text = "ACTIVATE APP"
                    if (ok) {
                        startActivity(Intent(this@AppActivationActivity, OwnerAdminActivity::class.java))
                    } else {
                        Toast.makeText(this@AppActivationActivity, "Invalid Owner Key or PIN", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun goToDashboard() { startActivity(Intent(this, MainActivity::class.java)); finish() }
    companion object { const val EXTRA_LOGGED_OUT = "extra_logged_out" }
}
