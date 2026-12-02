package com.lmalakar.onecr.service.detection

import com.lmalakar.onecr.core.common.TimeProvider
import com.lmalakar.onecr.core.model.CallDirection

/**
 * Pure cellular call state machine: IDLE ⇄ RINGING → OFFHOOK → IDLE.
 *
 * Fed with [CallState] transitions (mapped from TelephonyCallback / PhoneStateListener
 * by [CellularCallDetector]); emits [CallEvent]s. No Android imports — fully unit-tested.
 *
 * Transition table:
 *   IDLE    → RINGING : remember incoming number              → (no event; UI shows ringing)
 *   RINGING → OFFHOOK : incoming call answered                → IncomingCallStarted
 *   RINGING → IDLE    : missed / rejected                     → CallMissed
 *   IDLE    → OFFHOOK : outgoing call placed                  → OutgoingCallStarted
 *   OFFHOOK → IDLE    : call over                             → CallEnded(duration, direction)
 *
 * Number updates while RINGING/OFFHOOK are accepted (some OEMs deliver the number
 * a beat after the state change).
 */
class CallStateMachine(private val time: TimeProvider) {

    private var label: CallState = CallState.IDLE
    private var offHookSinceMillis = 0L
    private var ringingNumber: String? = null
    private var incomingCall: Boolean = false

    /** True while a call is established (OFFHOOK) — survives call-waiting swaps. */
    private var offHookActive: Boolean = false

    /**
     * Number of the call that is actually established. Keeps the final
     * `CallEnded` honest when a waiting caller's RINGING updates [lastNumber]
     * mid-call (v0.3.9 call-waiting fix).
     */
    private var establishedNumber: String? = null

    /** Last number seen for the current call attempt (any state). */
    var lastNumber: String? = null
        private set

    /** True while the machine believes a call is being established or active. */
    val callInProgress: Boolean
        get() = label != CallState.IDLE

    /**
     * Feed one telephony state update; returns the events produced by this transition.
     * @param number incoming/dialed number as reported by the listener (often null).
     */
    fun onCallStateChanged(newState: CallState, number: String?): List<CallEvent> {
        if (number != null && number.isNotBlank()) lastNumber = number

        if (newState == label) {
            // Same-state update: only the number may have changed — nothing to emit.
            return emptyList()
        }

        val events = mutableListOf<CallEvent>()
        val previous = label
        label = newState

        when {
            previous == CallState.IDLE && newState == CallState.RINGING -> {
                incomingCall = true
                ringingNumber = number ?: lastNumber
            }

            previous == CallState.RINGING && newState == CallState.OFFHOOK -> {
                if (offHookActive) {
                    // Call-waiting resume: an outgoing call interrupted by a
                    // waiting call walks OFFHOOK → RINGING → OFFHOOK. The
                    // original segment continues — emit nothing and keep the
                    // original off-hook timestamp so the duration stays true.
                    ringingNumber = number ?: ringingNumber
                } else {
                    val caller = ringingNumber ?: lastNumber
                    events += CallEvent.IncomingCallStarted(caller)
                    offHookSinceMillis = time.nowMillis()
                    incomingCall = true
                    offHookActive = true
                    establishedNumber = caller
                }
            }

            previous == CallState.RINGING && newState == CallState.IDLE -> {
                events += CallEvent.CallMissed(ringingNumber ?: lastNumber)
                reset()
            }

            previous == CallState.IDLE && newState == CallState.OFFHOOK -> {
                incomingCall = false
                events += CallEvent.OutgoingCallStarted(lastNumber)
                offHookSinceMillis = time.nowMillis()
                offHookActive = true
                establishedNumber = lastNumber
            }

            previous == CallState.OFFHOOK && newState == CallState.IDLE -> {
                val duration = (time.nowMillis() - offHookSinceMillis).coerceAtLeast(0)
                val direction = if (incomingCall) CallDirection.INCOMING else CallDirection.OUTGOING
                events += CallEvent.CallEnded(
                    durationMillis = duration,
                    direction = direction,
                    phone = establishedNumber ?: lastNumber,
                    contactName = null,
                )
                reset()
            }

            // Irregular jumps (e.g. OFFHOOK → RINGING on some OEM call-waiting paths,
            // or RINGING → IDLE handled above): resync without inventing events.
            else -> {
                if (newState == CallState.OFFHOOK) {
                    offHookSinceMillis = time.nowMillis()
                    offHookActive = true
                    // A direct jump into OFFHOOK with no established call starts one.
                    establishedNumber = establishedNumber ?: lastNumber
                }
                if (newState == CallState.RINGING) ringingNumber = lastNumber
            }
        }
        return events
    }

    /** Hard reset (detection stopped / call state lost). Emits nothing. */
    fun reset() {
        label = CallState.IDLE
        offHookSinceMillis = 0L
        ringingNumber = null
        lastNumber = null
        incomingCall = false
        offHookActive = false
        establishedNumber = null
    }
}
