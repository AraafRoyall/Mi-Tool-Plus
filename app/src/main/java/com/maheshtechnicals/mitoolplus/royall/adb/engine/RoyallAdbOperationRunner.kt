package com.maheshtechnicals.mitoolplus.royall.adb.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RoyallAdbOperationState(
    val isRunning: Boolean = false,
    val title: String = "",
    val isCancelling: Boolean = false
)

/**
 * Owns the lifecycle of one ADB operation for the Royall tools.
 *
 * UI cancellation only marks and cancels the operation. Blocking socket and
 * stream cleanup is dispatched to IO, and the busy state remains until it ends.
 */
class RoyallAdbOperationRunner(
    private val commandEngine: RoyallAdbCommandEngine,
    private val connectionManager: RoyallAdbConnectionManager
) {
    private val lock = Any()
    private val mutableState = MutableStateFlow(RoyallAdbOperationState())
    val state: StateFlow<RoyallAdbOperationState> = mutableState.asStateFlow()

    private val cancellationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private var activeConnectionAttempt = false

    fun launch(
        scope: CoroutineScope,
        title: String,
        cancelConnectionAttempt: Boolean = false,
        onError: (Exception) -> Unit = {},
        onCancelled: () -> Unit = {},
        operation: suspend () -> Unit
    ): Boolean {
        synchronized(lock) {
            if (activeJob?.isActive == true || mutableState.value.isRunning) return false

            val job = scope.launch(start = CoroutineStart.LAZY) {
                mutableState.value = RoyallAdbOperationState(isRunning = true, title = title)
                try {
                    operation()
                } catch (cancelled: CancellationException) {
                    onCancelled()
                    throw cancelled
                } catch (error: Exception) {
                    onError(error)
                } finally {
                    synchronized(lock) {
                        // A cancelling operation is released only by the IO cleanup coroutine.
                        if (!mutableState.value.isCancelling) {
                            activeJob = null
                            activeConnectionAttempt = false
                            mutableState.value = RoyallAdbOperationState()
                        }
                    }
                }
            }

            activeJob = job
            activeConnectionAttempt = cancelConnectionAttempt
            job.start()
            return true
        }
    }

    /**
     * Non-blocking entry point for button handlers. No socket or stream is
     * closed on the caller (normally Main) thread.
     */
    fun cancel(expectedTitle: String? = null): Boolean {
        synchronized(lock) {
            val job = activeJob ?: return false
            val current = mutableState.value
            if (!job.isActive || !current.isRunning || current.isCancelling) return false
            if (expectedTitle != null && current.title != expectedTitle) return false

            val closeConnection = activeConnectionAttempt
            mutableState.value = current.copy(isCancelling = true)
            job.cancel()

            cancellationScope.launch {
                if (closeConnection) {
                    runCatching { connectionManager.cancelPendingConnection() }
                }
                runCatching { commandEngine.cancelCurrentOperation() }
                job.join()

                synchronized(lock) {
                    if (activeJob === job) {
                        activeJob = null
                        activeConnectionAttempt = false
                        mutableState.value = RoyallAdbOperationState()
                    }
                }
            }
            return true
        }
    }

    fun dispose() {
        cancellationScope.cancel()
    }
}
