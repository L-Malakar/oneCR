package com.lmalakar.onecr.core.designsystem.component

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * v0.3.15 — the device-owner verification gate for destructive actions.
 *
 * When the user finally confirms a destructive step (uninstall oneCR, reset
 * its data, the rollback's forced uninstall), Android's own "verify it's
 * you" sheet asks for the phone's lock — fingerprint, face, PIN, pattern or
 * password, whichever is set. The dialogs oneCR already stages explain and
 * warn; this gate proves the person holding the phone is the device's main
 * user (a stranger picking up an unlocked phone still cannot delete the
 * app).
 *
 * The gate fails OPEN on purpose when the device has no secure lock screen
 * at all — there is nothing to verify against, and the user has already
 * walked every warning dialog. Cancellation (back, negative button) simply
 * aborts the action; nothing destructive happens.
 */
class CredentialGate private constructor(private val activity: FragmentActivity) {

    /** Fires the system verification sheet; each callback runs exactly once. */
    fun authenticate(
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        /** No secure lock screen on this device — proceed, the dialogs already warned. */
        onUnavailable: () -> Unit,
        /** The user backed out of the sheet or dismissed it — abort the action. */
        onCancelled: () -> Unit,
    ) {
        val keyguard = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard?.isDeviceSecure != true) {
            onUnavailable()
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        var settled = false
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (settled) return
                settled = true
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (settled) return
                settled = true
                // ERROR_USER_CANCELED (5) and ERROR_NEGATIVE_BUTTON (13) are
                // plain back-outs; every other error (timeouts, lockouts, a
                // missing authenticator) aborts too — destructive actions
                // never proceed on an uncertain identity.
                onCancelled()
            }
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            // The combined set is what makes the sheet offer EVERYTHING the
            // phone has: class-2 fingerprint/face, then PIN/pattern/password
            // as the fallback — androidx routes to the ConfirmCredential
            // screen on older devices automatically.
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK
                    or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()
        BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
    }

    companion object {
        /**
         * Walks the context wrappers up to the hosting FragmentActivity —
         * MainActivity is an AppCompatActivity (a FragmentActivity), which is
         * what BiometricPrompt requires.
         */
        private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
            is FragmentActivity -> this
            is ContextWrapper -> baseContext.findFragmentActivity()
            else -> null
        }

        /** Returns a gate bound to the hosting activity, or null if none exists. */
        fun from(context: Context): CredentialGate? =
            context.findFragmentActivity()?.let(::CredentialGate)
    }
}

/** Composition-friendly accessor: the gate for the screen currently showing. */
@Composable
fun rememberCredentialGate(): CredentialGate? {
    val context = LocalContext.current
    return remember(context) { CredentialGate.from(context) }
}
