package com.floatingemail.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.floatingemail.app.R
import com.floatingemail.app.data.AppPrefs
import com.floatingemail.app.data.MailTmRepository
import com.floatingemail.app.service.FloatingWidgetService
import com.floatingemail.app.service.OtpAccessibilityService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var tvHeroStatus: TextView
    private lateinit var tvRunningBadge: TextView
    private lateinit var tvMailCount: TextView
    private lateinit var tvTotalAccounts: TextView
    private lateinit var tvActiveEmail: TextView
    private lateinit var tvActiveEmailStatus: TextView
    private lateinit var tvAccountAvatar: TextView
    private lateinit var btnStartFloating: Button
    private lateinit var btnEnableAccessibility: TextView
    private lateinit var ivAccessibilityIcon: ImageView
    private lateinit var btnPosLeft: TextView
    private lateinit var btnPosCenter: TextView
    private lateinit var btnPosRight: TextView

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            proceedStartFloating()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupListeners()
        observeState()

        if (MailTmRepository.state.value.account == null) {
            generateTempMail()
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()
        updateAlignmentUi(AppPrefs.barAlignment)
    }

    private fun bindViews() {
        findViewById<TextView>(R.id.tv_license_masked).text = AppPrefs.maskedLicense()
        tvHeroStatus = findViewById(R.id.tv_hero_status)
        tvRunningBadge = findViewById(R.id.tv_running_badge)
        tvMailCount = findViewById(R.id.tv_mail_count)
        tvTotalAccounts = findViewById(R.id.tv_total_accounts)
        tvActiveEmail = findViewById(R.id.tv_active_email)
        tvActiveEmailStatus = findViewById(R.id.tv_active_email_status)
        tvAccountAvatar = findViewById(R.id.tv_account_avatar)
        btnStartFloating = findViewById(R.id.btn_start_floating)
        btnEnableAccessibility = findViewById(R.id.btn_enable_accessibility)
        ivAccessibilityIcon = findViewById(R.id.iv_accessibility_icon)
        btnPosLeft = findViewById(R.id.btn_pos_left)
        btnPosCenter = findViewById(R.id.btn_pos_center)
        btnPosRight = findViewById(R.id.btn_pos_right)

        val switchSound = findViewById<SwitchCompat>(R.id.switch_otp_sound)
        switchSound.isChecked = AppPrefs.soundEnabled
        switchSound.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.soundEnabled = isChecked
        }
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btn_profile_logout).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("License Account")
                .setMessage("${AppPrefs.maskedLicense()}\n\nDo you want to log out of this license?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Log Out") { _, _ ->
                    stopService(Intent(this, FloatingWidgetService::class.java))
                    AppPrefs.clearLicense()
                    val i = Intent(this, AppActivationActivity::class.java)
                        .putExtra(AppActivationActivity.EXTRA_LOGGED_OUT, true)
                    startActivity(i)
                    finish()
                }
                .show()
        }

        btnPosLeft.setOnClickListener { selectAlignment(AppPrefs.ALIGN_LEFT) }
        btnPosCenter.setOnClickListener { selectAlignment(AppPrefs.ALIGN_CENTER) }
        btnPosRight.setOnClickListener { selectAlignment(AppPrefs.ALIGN_RIGHT) }

        findViewById<android.view.View>(R.id.layout_open_inbox).setOnClickListener {
            startActivity(Intent(this, InboxActivity::class.java))
        }
        findViewById<android.view.View>(R.id.row_active_account).setOnClickListener {
            startActivity(Intent(this, InboxActivity::class.java))
        }

        findViewById<Button>(R.id.btn_add_mail_account).setOnClickListener {
            generateTempMail()
        }

        findViewById<Button>(R.id.btn_add_number).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Virtual Numbers (SMS)")
                .setMessage("Virtual number OTP requires an SMS provider API. Once added in code, numbers will appear here and work with the NU button.")
                .setPositiveButton("OK", null)
                .show()
        }

        btnStartFloating.setOnClickListener {
            if (MailTmRepository.isFloatingRunning.value) {
                stopService(Intent(this, FloatingWidgetService::class.java))
            } else {
                startFloatingFlow()
            }
        }

        btnEnableAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<TextView>(R.id.btn_fix_restricted).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Allow Restricted Settings")
                .setMessage("On Android 13+, sideloaded APKs lock Accessibility until you allow it:\n\n1. Tap Open App Info below\n2. Tap 3 dots (⋮)\n3. Tap 'Allow restricted settings'")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open App Info") { _, _ ->
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", packageName, null)
                        }
                    )
                }
                .show()
        }

        findViewById<TextView>(R.id.btn_check_updates).setOnClickListener {
            Toast.makeText(this, "You're up to date (v1.0.0)", Toast.LENGTH_SHORT).show()
        }

        findViewById<TextView>(R.id.btn_telegram).setOnClickListener { openLink(getString(R.string.support_telegram_url)) }
        findViewById<TextView>(R.id.btn_youtube).setOnClickListener { openLink(getString(R.string.support_youtube_url)) }
        findViewById<TextView>(R.id.btn_facebook).setOnClickListener { openLink(getString(R.string.support_facebook_url)) }
    }

    private fun observeState() {
        lifecycleScope.launch {
            MailTmRepository.isFloatingRunning.collect { running ->
                if (running) {
                    tvHeroStatus.text = "Your floating service is ready"
                    tvRunningBadge.text = "▶ Running"
                    tvRunningBadge.setBackgroundResource(R.drawable.bg_pill_green_solid)
                    btnStartFloating.text = "■  Stop Floating Email"
                } else {
                    tvHeroStatus.text = "Floating service is paused"
                    tvRunningBadge.text = "■ Stopped"
                    tvRunningBadge.setBackgroundResource(R.drawable.bg_pill_red_solid)
                    btnStartFloating.text = "▶  Start Floating Email"
                }
            }
        }

        lifecycleScope.launch {
            MailTmRepository.state.collect { state ->
                val account = state.account
                val count = if (account != null) 1 else 0
                tvMailCount.text = count.toString()
                tvTotalAccounts.text = "Total: $count"

                if (account != null) {
                    tvActiveEmail.text = account.address
                    tvAccountAvatar.text = account.address.firstOrNull()?.uppercase() ?: "M"
                    val otpPart = state.latestOtp?.let { " • OTP: $it" } ?: " • Connected (${state.messages.size} mail)"
                    tvActiveEmailStatus.text = "• Mail.tm$otpPart"
                    tvActiveEmailStatus.setTextColor(Color.parseColor("#15803D"))
                } else {
                    tvActiveEmail.text = if (state.isLoading) "Generating Mail.tm..." else "No Temp Mail active"
                    tvActiveEmailStatus.text = "• Tap button below to generate"
                    tvActiveEmailStatus.setTextColor(Color.parseColor("#6B7280"))
                }
            }
        }
    }

    private fun generateTempMail() {
        lifecycleScope.launch {
            try {
                val created = MailTmRepository.generateNewIdentity(deleteOld = true)
                ToastHelper.showBranded(this@MainActivity, "New email: ${created.address}")
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Mail.tm error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun selectAlignment(alignment: String) {
        AppPrefs.barAlignment = alignment
        updateAlignmentUi(alignment)
        if (MailTmRepository.isFloatingRunning.value) {
            startService(
                Intent(this, FloatingWidgetService::class.java)
                    .putExtra(FloatingWidgetService.EXTRA_ALIGNMENT, alignment)
            )
        }
    }

    private fun updateAlignmentUi(alignment: String) {
        val views = listOf(
            btnPosLeft to AppPrefs.ALIGN_LEFT,
            btnPosCenter to AppPrefs.ALIGN_CENTER,
            btnPosRight to AppPrefs.ALIGN_RIGHT
        )
        for ((tv, value) in views) {
            if (value == alignment) {
                tv.setBackgroundResource(R.drawable.bg_pill_purple_solid)
                tv.setTextColor(Color.WHITE)
            } else {
                tv.background = null
                tv.setTextColor(Color.parseColor("#1A1A2E"))
            }
        }
    }

    private fun updatePermissionUi() {
        val enabled = OtpAccessibilityService.isEnabledInSettings(this)
        if (enabled) {
            btnEnableAccessibility.text = "✓ Enabled"
            btnEnableAccessibility.setBackgroundResource(R.drawable.bg_pill_green_soft)
            btnEnableAccessibility.setTextColor(Color.parseColor("#15803D"))
            ivAccessibilityIcon.setColorFilter(Color.parseColor("#22C55E"))
        } else {
            btnEnableAccessibility.text = "Enable"
            btnEnableAccessibility.setBackgroundResource(R.drawable.bg_pill_amber_outline)
            btnEnableAccessibility.setTextColor(Color.parseColor("#B45309"))
            ivAccessibilityIcon.setColorFilter(Color.parseColor("#F59E0B"))
        }
    }

    private fun startFloatingFlow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        proceedStartFloating()
    }

    private fun proceedStartFloating() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Enable 'Display over other apps' first", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }

        val intent = Intent(this, FloatingWidgetService::class.java)
            .putExtra(FloatingWidgetService.EXTRA_ALIGNMENT, AppPrefs.barAlignment)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun openLink(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(this, "No app found to open link", Toast.LENGTH_SHORT).show() }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val label = if (AppPrefs.darkMode) "Light Mode" else "Dark Mode"
        menu.add(0, 9001, 0, label).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == 9001) {
            val nextDark = !AppPrefs.darkMode
            AppPrefs.darkMode = nextDark
            AppCompatDelegate.setDefaultNightMode(
                if (nextDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
            recreate()
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
