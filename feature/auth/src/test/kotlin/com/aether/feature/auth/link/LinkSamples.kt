package com.aether.feature.auth.link

/** Deterministic link-flow states for Compose tests and goldens (test source set only). */
object LinkSamples {
    val scanning = LinkDeviceUiState(approving = true, step = LinkStep.Scanning)
    val approved = LinkDeviceUiState(approving = true, step = LinkStep.Approved("204817"))
    private const val QR = "aether-link:AV4bD0wq2Xn7c1oLk3Y9pQz5rT8sU6vWx0aB2cD4eF6gH8iJ0kL2mN4"
    val showQr = LinkDeviceUiState(approving = false, step = LinkStep.ShowQr(QR))
    val confirm = LinkDeviceUiState(approving = false, step = LinkStep.Confirm("204817"))
    val failed = LinkDeviceUiState(approving = true, step = LinkStep.Failed(LinkFailure.NotALinkCode))

    fun actions(log: MutableList<String> = mutableListOf()) = LinkDeviceActions(
        onBack = { log += "back" },
        onConfirm = { log += "confirm" },
        onMismatch = { log += "mismatch" },
        onRetry = { log += "retry" },
        onDone = { log += "done" },
    )
}
