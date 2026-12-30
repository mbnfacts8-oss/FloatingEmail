package com.floatingemail.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.floatingemail.app.R
import com.floatingemail.app.data.AppPrefs
import com.floatingemail.app.data.MailTmRepository
import com.floatingemail.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

class FloatingWidgetService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var floatingView: View? = null
    private var tvStatus: TextView? = null
    private var currentAlignment: String = AppPrefs.ALIGN_LEFT
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pollingJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        currentAlignment = AppPrefs.barAlignment
        attachWidget(currentAlignment)
        MailTmRepository.setFloatingRunning(true)
        observeMailState()
        startPollingLoop()
        if (MailTmRepository.state.value.account == null) generateEmail(false, false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_ALIGNMENT)?.let { req ->
            if (req != currentAlignment) { currentAlignment = req; detachWidget(); attachWidget(currentAlignment) }
        }
        return START_STICKY
    }

    private fun startAsForeground() {
        val cid = "floating_email_service"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(cid, "Floating Email Service", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, cid)
            .setContentTitle("Floating Email Running").setContentText("Your floating service is ready")
            .setSmallIcon(R.drawable.ic_stat_mail).setContentIntent(pending).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, n)
    }

    private fun attachWidget(alignment: String) {
        val view = LayoutInflater.from(this).inflate(if (alignment == AppPrefs.ALIGN_CENTER) R.layout.layout_floating_horizontal else R.layout.layout_floating_vertical, null)
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = when (alignment) {
                AppPrefs.ALIGN_CENTER -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
                AppPrefs.ALIGN_RIGHT -> Gravity.CENTER_VERTICAL or Gravity.END
                else -> Gravity.CENTER_VERTICAL or Gravity.START
            }
            x = 0; y = if (alignment == AppPrefs.ALIGN_CENTER) 120 else 0
        }
        tvStatus = view.findViewById(R.id.tv_otp_status)
        updateStatusUi(MailTmRepository.state.value.statusText, MailTmRepository.state.value.latestOtp != null, MailTmRepository.state.value.isError)
        view.findViewById<View>(R.id.btn_tem).setOnClickListener {
            val email = MailTmRepository.state.value.account?.address
            if (email.isNullOrBlank()) generateEmail(false, true) else fillOrCopy(email, "Email")
        }
        view.findViewById<View>(R.id.btn_chg).setOnClickListener { generateEmail(true, true) }
        view.findViewById<View>(R.id.btn_ref).setOnClickListener { manualRefreshInbox() }
        view.findViewById<View>(R.id.btn_nu).setOnClickListener { Toast.makeText(this, "SMS Number API not configured yet", Toast.LENGTH_SHORT).show() }
        view.findViewById<View>(R.id.btn_close).setOnClickListener { stopSelf() }
        enableDrag(view.findViewById(R.id.btn_drag_handle))
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        barY?.let { params.y = if (alignment == AppPrefs.ALIGN_CENTER) it else it - resources.displayMetrics.heightPixels / 2 + dp(28) }
        view.setOnTouchListener { v, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) { v.post { if (floatingView === v) showBubble() }; true } else false }
        showBarEmail(view, MailTmRepository.state.value.account?.address)
        floatingView = view
        try { windowManager.addView(view, params) } catch (_: Exception) { Toast.makeText(this, "Overlay permission required", Toast.LENGTH_SHORT).show(); stopSelf() }
    }

    private fun detachWidget() { hideTarget(); floatingView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }; floatingView = null; tvStatus = null }

    private var closeTarget: View? = null
    private var barY: Int? = null

    private fun showBarEmail(root: View?, email: String?) {
        root?.findViewById<android.widget.TextView>(R.id.tv_bar_email)?.apply {
            if (text.toString() != (email ?: "")) text = email ?: ""
            isSelected = true
        }
    }

    private fun hideTarget() { closeTarget?.let { runCatching { windowManager.removeView(it) } }; closeTarget = null }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun circle(color: String) = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.parseColor(color))
    }

    private fun overlay(size: Int, px: Int, py: Int) = WindowManager.LayoutParams(size, size, params.type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START; x = px; y = py
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val loc = IntArray(2)
        floatingView?.getLocationOnScreen(loc)
        detachWidget()
        val screen = resources.displayMetrics
        val bubble = android.widget.ImageView(this).apply {
            setImageResource(R.mipmap.ic_mia_launcher)
        }
        val lp = overlay(dp(56), dp(8), if (loc[1] > 0) loc[1] - dp(30) else screen.heightPixels / 3)
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
        fun onTarget(e: MotionEvent) = e.rawY > screen.heightPixels * 0.82f && abs(e.rawX - screen.widthPixels / 2f) < screen.widthPixels * 0.2f
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - tx) > dp(6) || abs(e.rawY - ty) > dp(6)) moved = true
                    if (moved) {
                        lp.x = sx + (e.rawX - tx).toInt(); lp.y = sy + (e.rawY - ty).toInt()
                        runCatching { windowManager.updateViewLayout(bubble, lp) }
                        if (closeTarget == null) {
                            val x = android.widget.TextView(this).apply { text = "✕"; textSize = 24f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = circle("#CC1F1D2E") }
                            runCatching { windowManager.addView(x, overlay(dp(64), screen.widthPixels / 2 - dp(32), (screen.heightPixels * 0.85f).toInt())); closeTarget = x }
                        }
                        closeTarget?.let {
                            val over = onTarget(e)
                            it.background = circle(if (over) "#EF4444" else "#CC1F1D2E")
                            it.scaleX = if (over) 1.25f else 1f; it.scaleY = it.scaleX
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    hideTarget()
                    if (moved && onTarget(e)) stopSelf()
                    else if (!moved) bubble.post { barY = lp.y; detachWidget(); attachWidget(currentAlignment) }
                }
                MotionEvent.ACTION_CANCEL -> hideTarget()
            }
            true
        }
        floatingView = bubble
        runCatching { windowManager.addView(bubble, lp) }.onFailure { stopSelf() }
    }

    private fun observeMailState() { scope.launch { MailTmRepository.state.collect { showBarEmail(floatingView, it.account?.address); updateStatusUi(it.statusText, it.latestOtp != null, it.isError) } } }

    private fun updateStatusUi(text: String, hasOtp: Boolean, isError: Boolean) {
        tvStatus?.apply { this.text = text; setTextColor(Color.parseColor(when { hasOtp -> "#22C55E"; isError -> "#EF4444"; else -> "#FDE68A" })) }
    }

    private fun startPollingLoop() {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                if (MailTmRepository.state.value.account != null) runCatching {
                    val res = MailTmRepository.refreshInbox()
                    if ((res.newOtpFound != null || res.newMessageArrived) && AppPrefs.soundEnabled) playSound()
                    if (res.newOtpFound != null) fillOrCopy(res.newOtpFound, "OTP")
                }
                delay(MailTmRepository.POLL_INTERVAL_MS)
            }
        }
    }

    private fun generateEmail(deleteOld: Boolean, autoFillAfter: Boolean) {
        updateStatusUi("Generating...", false, false)
        scope.launch {
            try { val c = MailTmRepository.generateNewIdentity(deleteOld); if (autoFillAfter) fillOrCopy(c.address, "Temp Mail") }
            catch (_: Exception) { updateStatusUi("Failed! Try Again", false, true) }
        }
    }

    private fun manualRefreshInbox() {
        if (MailTmRepository.state.value.account == null) { generateEmail(false, false); return }
        updateStatusUi("Checking OTP...", false, false)
        scope.launch {
            try {
                val res = MailTmRepository.refreshInbox()
                val otp = MailTmRepository.state.value.latestOtp
                if (!otp.isNullOrBlank()) { if (res.newOtpFound != null && AppPrefs.soundEnabled) playSound(); fillOrCopy(otp, "OTP") }
                else if (res.newMessageArrived && AppPrefs.soundEnabled) playSound()
            } catch (_: Exception) { updateStatusUi("Failed! Try Again", false, true) }
        }
    }

    private fun fillOrCopy(value: String, label: String) {
        val filled = OtpAccessibilityService.instance?.autoFillFocusedField(value) ?: false
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, if (filled) "$label auto-filled: $value" else "$label copied: $value", Toast.LENGTH_SHORT).show()
    }

    private fun playSound() { runCatching { RingtoneManager.getRingtone(applicationContext, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play() } }

    @SuppressLint("ClickableViewAccessibility")
    private fun enableDrag(handle: View) {
        var ix = 0; var iy = 0; var tx = 0f; var ty = 0f
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { ix = params.x; iy = params.y; tx = e.rawX; ty = e.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (abs(dx) > 2 || abs(dy) > 2) {
                        params.x = ix + if (currentAlignment == AppPrefs.ALIGN_RIGHT) -dx else dx; params.y = iy + dy
                        floatingView?.let { try { windowManager.updateViewLayout(it, params) } catch (_: Exception) {} }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> { if (abs(e.rawX - tx) < 12 && abs(e.rawY - ty) < 12) handle.post { showBubble() }; true }
                else -> false
            }
        }
    }

    override fun onDestroy() { pollingJob?.cancel(); scope.cancel(); detachWidget(); MailTmRepository.setFloatingRunning(false); super.onDestroy() }
    companion object { const val NOTIFICATION_ID = 1001; const val EXTRA_ALIGNMENT = "extra_alignment" }
}
