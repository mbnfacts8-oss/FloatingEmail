package com.floatingemail.app.ui

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.floatingemail.app.R
import com.floatingemail.app.data.AppPrefs
import com.floatingemail.app.data.LicenseManager
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OwnerAdminActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_owner_admin)

        val etDays = findViewById<EditText>(R.id.et_gen_days)
        val btnGen = findViewById<Button>(R.id.btn_generate_key)
        val tvGenerated = findViewById<TextView>(R.id.tv_generated_key)
        val etTargetKey = findViewById<EditText>(R.id.et_target_key)
        val btnBlock = findViewById<Button>(R.id.btn_block_key)
        val btnReset = findViewById<Button>(R.id.btn_reset_device)
        val etVerCode = findViewById<EditText>(R.id.et_ver_code)
        val etVerName = findViewById<EditText>(R.id.et_ver_name)
        val etApkUrl = findViewById<EditText>(R.id.et_apk_url)
        val btnPushUpdate = findViewById<Button>(R.id.btn_push_update)
        val tvUsers = findViewById<TextView>(R.id.tv_users_list)
        val btnRefresh = findViewById<Button>(R.id.btn_refresh_users)

        fun refreshUsers() {
            lifecycleScope.launch {
                val list = LicenseManager.getAllLicenses()
                val now = System.currentTimeMillis()
                val sdf = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
                val activeCount = list.count { it.active && it.deviceId.isNotBlank() && (it.expiresAt == 0L || now < it.expiresAt) }
                val sb = StringBuilder("Total Keys: ${list.size} | Active Users: $activeCount\n\n")
                for (r in list) {
                    val leftDays = if (r.expiresAt > now) ((r.expiresAt - now) / 86_400_000L) else 0L
                    val expText = if (r.expiresAt > 0L) "${sdf.format(Date(r.expiresAt))} (${leftDays}d left)" else "Not activated"
                    sb.append("${r.key} | active=${r.active} | days=${r.days} | dev=${r.deviceId.ifBlank { "-" }} | $expText\n")
                }
                tvUsers.text = sb.toString()
            }
        }

        btnGen.setOnClickListener {
            val days = etDays.text.toString().trim().toLongOrNull() ?: 7L
            val code = (1..6).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".random() }.joinToString("")
            val newKey = "MIA-${days}D-$code"
            lifecycleScope.launch {
                val ok = LicenseManager.createLicenseKey(newKey, days)
                if (ok) {
                    tvGenerated.text = "Generated: $newKey ($days days)"
                    etTargetKey.setText(newKey)
                    refreshUsers()
                } else {
                    Toast.makeText(this@OwnerAdminActivity, "Failed to generate key", Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnBlock.setOnClickListener {
            val target = etTargetKey.text.toString().trim().uppercase()
            if (target.isBlank()) return@setOnClickListener
            lifecycleScope.launch {
                val ok = LicenseManager.setLicenseActive(target, false)
                Toast.makeText(this@OwnerAdminActivity, if (ok) "Revoked $target" else "Failed", Toast.LENGTH_SHORT).show()
                refreshUsers()
            }
        }

        btnReset.setOnClickListener {
            val target = etTargetKey.text.toString().trim().uppercase()
            if (target.isBlank()) return@setOnClickListener
            lifecycleScope.launch {
                val ok = LicenseManager.resetLicenseDevice(target)
                Toast.makeText(this@OwnerAdminActivity, if (ok) "Device reset for $target" else "Failed", Toast.LENGTH_SHORT).show()
                refreshUsers()
            }
        }

        btnPushUpdate.setOnClickListener {
            val verCode = etVerCode.text.toString().trim().toIntOrNull() ?: 2
            val verName = etVerName.text.toString().trim().ifBlank { "1.1" }
            val apkUrl = etApkUrl.text.toString().trim()
            if (apkUrl.isBlank()) {
                Toast.makeText(this, "Enter APK URL", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val ok = LicenseManager.pushUpdateInfo(verCode, verName, apkUrl, "New MIA update available", false)
                Toast.makeText(this@OwnerAdminActivity, if (ok) "Update pushed!" else "Failed", Toast.LENGTH_SHORT).show()
            }
        }

        
        val etMailUrl = findViewById<EditText>(R.id.et_mail_api_url)
        val etMailKey = findViewById<EditText>(R.id.et_mail_api_key)
        val btnSaveMail = findViewById<Button>(R.id.btn_save_mail_config)
        etMailUrl.setText(AppPrefs.customMailBaseUrl)
        etMailKey.setText(AppPrefs.customMailApiKey)
        btnSaveMail.setOnClickListener {
            val url = etMailUrl.text.toString().trim()
            val key = etMailKey.text.toString().trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                Toast.makeText(this, "Enter valid http(s) API URL", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val ok = LicenseManager.saveMailConfig(url, key)
                Toast.makeText(
                    this@OwnerAdminActivity,
                    if (ok) "Mail API saved to Firebase!" else "Failed to save Mail API",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        btnRefresh.setOnClickListener { refreshUsers() }
        refreshUsers()
    }
}
