package com.floatingemail.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.floatingemail.app.R
import com.floatingemail.app.data.MailSummary
import com.floatingemail.app.data.MailTmApi
import com.floatingemail.app.data.MailTmRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class InboxActivity : AppCompatActivity() {

    private lateinit var tvEmail: TextView
    private lateinit var tvOtp: TextView
    private lateinit var tvCountLabel: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var adapter: MessageAdapter
    private var pollJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_inbox)

        tvEmail = findViewById(R.id.tv_inbox_email)
        tvOtp = findViewById(R.id.tv_inbox_otp)
        tvCountLabel = findViewById(R.id.tv_inbox_count_label)
        tvEmpty = findViewById(R.id.tv_inbox_empty)

        val rv = findViewById<RecyclerView>(R.id.rv_messages)
        adapter = MessageAdapter { openMessage(it) }
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter

        findViewById<ImageButton>(R.id.btn_inbox_back).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btn_inbox_refresh).setOnClickListener { refreshNow() }
        findViewById<Button>(R.id.btn_inbox_copy).setOnClickListener {
            val email = MailTmRepository.state.value.account?.address ?: return@setOnClickListener
            copyToClipboard("Email", email)
        }
        findViewById<Button>(R.id.btn_inbox_new).setOnClickListener { generateNew() }
        findViewById<Button>(R.id.btn_inbox_qr).setOnClickListener { showQrDialog() }

        observeState()
        if (MailTmRepository.state.value.account == null) {
            generateNew()
        }
    }

    override fun onStart() {
        super.onStart()
        pollJob = lifecycleScope.launch {
            while (isActive) {
                if (MailTmRepository.state.value.account != null) {
                    runCatching { MailTmRepository.refreshInbox() }
                }
                delay(MailTmRepository.POLL_INTERVAL_MS)
            }
        }
    }

    override fun onStop() {
        pollJob?.cancel()
        super.onStop()
    }

    private fun observeState() {
        lifecycleScope.launch {
            MailTmRepository.state.collect { state ->
                tvEmail.text = state.account?.address ?: if (state.isLoading) "Generating..." else "No address"
                tvOtp.text = "Latest OTP: ${state.latestOtp ?: "Not Found"}"
                tvCountLabel.text = "Messages (${state.messages.size}) • Auto-polling every 5s"
                tvEmpty.visibility = if (state.messages.isEmpty()) View.VISIBLE else View.GONE
                adapter.submitList(state.messages)
            }
        }
    }

    private fun generateNew() {
        lifecycleScope.launch {
            try {
                val created = MailTmRepository.generateNewIdentity(deleteOld = true)
                ToastHelper.showBranded(this@InboxActivity, "New Identity Active")
                copyToClipboard("Temp Email", created.address)
            } catch (e: Exception) {
                Toast.makeText(this@InboxActivity, "Connection Failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshNow() {
        lifecycleScope.launch {
            try {
                val res = MailTmRepository.refreshInbox()
                if (res.newMessageArrived) {
                    ToastHelper.showBranded(this@InboxActivity, "New Message!")
                } else {
                    Toast.makeText(this@InboxActivity, "Inbox checked", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this@InboxActivity, "Connection Failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openMessage(summary: MailSummary) {
        lifecycleScope.launch {
            try {
                val detail = MailTmRepository.getMessageDetail(summary.id) ?: return@launch
                val container = LinearLayout(this@InboxActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(24, 16, 24, 8)
                }

                val meta = TextView(this@InboxActivity).apply {
                    val otpLine = detail.extractedOtp?.let { "\nDetected OTP: $it" } ?: ""
                    text = "From: ${detail.fromAddress}\nTime: ${detail.createdAt}$otpLine"
                    textSize = 12f
                }
                container.addView(meta)

                val webView = WebView(this@InboxActivity).apply {
                    settings.javaScriptEnabled = false
                    val bodyHtml = if (detail.htmlBody.isNotBlank()) {
                        detail.htmlBody
                    } else {
                        "<pre style='white-space:pre-wrap;font-family:sans-serif;'>${android.text.TextUtils.htmlEncode(detail.textBody)}</pre>"
                    }
                    loadDataWithBaseURL(null, bodyHtml, "text/html", "UTF-8", null)
                }
                container.addView(webView, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 700
                ))

                val builder = AlertDialog.Builder(this@InboxActivity)
                    .setTitle(detail.subject)
                    .setView(container)
                    .setNegativeButton("Close", null)

                if (!detail.extractedOtp.isNullOrBlank()) {
                    builder.setPositiveButton("Copy OTP (${detail.extractedOtp})") { _, _ ->
                        copyToClipboard("OTP", detail.extractedOtp)
                    }
                }
                builder.show()
            } catch (e: Exception) {
                Toast.makeText(this@InboxActivity, "Could not load message", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showQrDialog() {
        val email = MailTmRepository.state.value.account?.address ?: return
        val qrUrl = MailTmApi.qrCodeUrlFor(email)
        val webView = WebView(this).apply {
            settings.javaScriptEnabled = false
            val html = "<html><body style='text-align:center;margin:20px;'>" +
                "<img src='$qrUrl' width='180' height='180'/><br/><br/>" +
                "<p style='font-family:sans-serif;font-size:13px;color:#333;'>Scan to open on mobile</p>" +
                "</body></html>"
            loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        }
        AlertDialog.Builder(this)
            .setTitle("QR Code")
            .setView(webView)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        ToastHelper.showBranded(this, "$label Copied!")
    }
}
