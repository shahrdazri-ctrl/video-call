package com.aether.feature.auth.link

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.log.SafeLogger
import com.aether.core.crypto.CryptoException
import com.aether.core.sync.account.CompanionLink
import com.aether.core.sync.account.DeviceLinkManager
import com.aether.core.sync.account.PendingProvision
import com.aether.core.sync.history.HistoryTransferService
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The two sides of QR linking, as the screen drives them (bound to [DeviceLinkManager]). */
interface LinkFlow {
    /** Primary: approves the companion whose QR code was scanned; returns the 6-digit verification code. */
    suspend fun approve(qr: String): String

    /** Companion: a fresh QR code to show. */
    fun newCompanionQr(): String

    /** Companion: waits for the primary; the verification code, or null when the code expired. */
    suspend fun awaitCode(): String?

    /** Companion: the user confirmed both screens show the same code. */
    suspend fun confirm()
}

class ManagedLinkFlow @Inject constructor(private val manager: DeviceLinkManager, private val history: HistoryTransferService) : LinkFlow {
    private var link: CompanionLink? = null
    private var pending: PendingProvision? = null

    override suspend fun approve(qr: String): String {
        val approved = manager.approveCompanion(qr)
        history.startSending(approved.transferId)
        manager.refresh(alert = false)
        return approved.verificationCode
    }

    override fun newCompanionQr(): String = manager.startCompanionLink().also { link = it }.qrContent

    override suspend fun awaitCode(): String? {
        val current = checkNotNull(link) { "no companion QR code shown" }
        return manager.awaitProvision(current)?.also { pending = it }?.verificationCode
    }

    override suspend fun confirm() {
        val provision = checkNotNull(pending) { "nothing to confirm" }
        manager.completeCompanionLink(provision)
        history.startReceiving(provision.transferId)
    }
}

enum class LinkFailure { NotALinkCode, Network, Expired, Rejected }

@Immutable
sealed interface LinkStep {
    /** Primary: camera open, waiting for the companion's QR code. */
    data object Scanning : LinkStep

    data object Working : LinkStep

    /** Primary: approved; the companion must show the same [code]. */
    data class Approved(val code: String) : LinkStep

    /** Companion: show [qr] to the primary phone. */
    data class ShowQr(val qr: String) : LinkStep

    /** Companion: compare [code] with the primary's screen. */
    data class Confirm(val code: String) : LinkStep

    data object Linked : LinkStep

    data class Failed(val reason: LinkFailure) : LinkStep
}

@Immutable
data class LinkDeviceUiState(val approving: Boolean, val step: LinkStep)

/**
 * Phase 164 — QR companion linking. Opened from Linked Devices (`fromSettings = true`) this device is the primary and
 * scans; opened from onboarding it is the new companion and shows its QR code, then asks the user to compare codes.
 */
@HiltViewModel
class LinkDeviceViewModel @Inject constructor(private val flow: LinkFlow, savedState: SavedStateHandle) : ViewModel() {
    private val approving = savedState.get<Boolean>(KEY_FROM_SETTINGS) == true
    private val _state = MutableStateFlow(LinkDeviceUiState(approving, if (approving) LinkStep.Scanning else LinkStep.Working))
    val state: StateFlow<LinkDeviceUiState> = _state.asStateFlow()
    private var waiting: Job? = null

    init {
        if (!approving) showQr()
    }

    /** Scanner callback; true stops the camera. */
    fun onScanned(qr: String): Boolean {
        if (_state.value.step != LinkStep.Scanning) return true
        set(LinkStep.Working)
        viewModelScope.launch {
            set(
                try {
                    LinkStep.Approved(flow.approve(qr))
                } catch (e: CryptoException) {
                    SafeLogger.w(TAG, e) { "scanned code is not a link code" }
                    LinkStep.Failed(LinkFailure.NotALinkCode)
                } catch (e: IOException) {
                    SafeLogger.w(TAG, e) { "approval failed" }
                    LinkStep.Failed(LinkFailure.Network)
                },
            )
        }
        return true
    }

    fun onConfirm() {
        if (_state.value.step !is LinkStep.Confirm) return
        set(LinkStep.Working)
        viewModelScope.launch {
            set(
                try {
                    flow.confirm()
                    LinkStep.Linked
                } catch (e: IOException) {
                    SafeLogger.w(TAG, e) { "companion registration failed" }
                    LinkStep.Failed(LinkFailure.Network)
                },
            )
        }
    }

    /** The codes differ: someone may have swapped the QR code, so nothing is registered. */
    fun onMismatch() = set(LinkStep.Failed(LinkFailure.Rejected))

    fun onRetry() = if (approving) set(LinkStep.Scanning) else showQr()

    private fun showQr() {
        waiting?.cancel()
        set(LinkStep.ShowQr(flow.newCompanionQr()))
        waiting = viewModelScope.launch {
            set(
                try {
                    flow.awaitCode()?.let(LinkStep::Confirm) ?: LinkStep.Failed(LinkFailure.Expired)
                } catch (e: CryptoException) {
                    SafeLogger.w(TAG, e) { "provisioning envelope rejected" }
                    LinkStep.Failed(LinkFailure.Rejected)
                } catch (e: IOException) {
                    SafeLogger.w(TAG, e) { "waiting for the primary failed" }
                    LinkStep.Failed(LinkFailure.Network)
                },
            )
        }
    }

    private fun set(step: LinkStep) {
        _state.value = _state.value.copy(step = step)
    }

    private companion object {
        const val TAG = "LinkDevice"
        const val KEY_FROM_SETTINGS = "fromSettings"
    }
}
