package com.floatingemail.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class InboxRefreshResult(val messages: List<MailSummary>, val newMessageArrived: Boolean, val newOtpFound: String?)

object MailTmRepository {
    const val POLL_INTERVAL_MS = 5000L
    private val api = MailTmApi()
    private val mutex = Mutex()
    private val knownIds = HashSet<String>()
    private val cache = HashMap<String, MailDetail>()
    private val _state = MutableStateFlow(MailState())
    val state: StateFlow<MailState> = _state.asStateFlow()
    private val _isFloatingRunning = MutableStateFlow(false)
    val isFloatingRunning: StateFlow<Boolean> = _isFloatingRunning.asStateFlow()
    fun setFloatingRunning(running: Boolean) { _isFloatingRunning.value = running }

    fun restoreSession() {
        val a = AppPrefs.mailAddress; val p = AppPrefs.mailPassword; val t = AppPrefs.mailToken; val id = AppPrefs.mailAccountId
        if (!a.isNullOrBlank() && !t.isNullOrBlank()) _state.value = MailState(TempAccount(a, p.orEmpty(), t, id.orEmpty()), statusText = "Ready: ${a.take(12)}...")
    }

    suspend fun generateNewIdentity(deleteOld: Boolean = true): TempAccount = mutex.withLock {
        val old = _state.value.account
        _state.value = _state.value.copy(isLoading = true, isError = false, statusText = "Generating...")
        try {
            if (deleteOld && old != null) runCatching { api.deleteAccount(old.token, old.accountId) }
            knownIds.clear(); cache.clear()
            val created = api.createAccount()
            AppPrefs.saveMailSession(created.address, created.password, created.token, created.accountId)
            _state.value = MailState(created, emptyList(), null, false, "Ready: ${created.address.take(12)}...", false)
            created
        } catch (e: Exception) {
            _state.value = _state.value.copy(isLoading = false, isError = true, statusText = "Failed! Try Again")
            throw e
        }
    }

    suspend fun refreshInbox(): InboxRefreshResult = mutex.withLock {
        val acc = _state.value.account ?: return@withLock InboxRefreshResult(emptyList(), false, null)
        val prevOtp = _state.value.latestOtp
        try {
            val msgs = api.getMessages(acc.token)
            var newMsg = false; var newestOtp: String? = null
            for (m in msgs) if (knownIds.add(m.id)) {
                newMsg = true
                val d = runCatching { api.getMessageContent(acc.token, m.id) }.getOrNull()
                if (d != null) { cache[m.id] = d; if (newestOtp == null && !d.extractedOtp.isNullOrBlank()) newestOtp = d.extractedOtp }
                else if (newestOtp == null) OtpExtractor.extract(m.subject, m.intro)?.let { newestOtp = it }
            }
            val discovered = newestOtp ?: prevOtp
            _state.value = _state.value.copy(messages = msgs, latestOtp = discovered, isLoading = false, statusText = discovered?.let { "OTP: $it" } ?: "OTP: Not Found", isError = discovered == null)
            InboxRefreshResult(msgs, newMsg, if (newestOtp != null && newestOtp != prevOtp) newestOtp else null)
        } catch (e: Exception) {
            _state.value = _state.value.copy(isLoading = false, statusText = if (e.message == "UNAUTHORIZED") "Session Expired" else "Failed! Try Again", isError = true)
            throw e
        }
    }

    suspend fun getMessageDetail(id: String): MailDetail? {
        cache[id]?.let { return it }
        val acc = _state.value.account ?: return null
        return api.getMessageContent(acc.token, id).also { cache[id] = it }
    }
}
