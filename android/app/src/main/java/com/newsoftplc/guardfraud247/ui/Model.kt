package com.newsoftplc.guardfraud247.ui

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.newsoftplc.guardfraud247.core.FakeFinding
import com.newsoftplc.guardfraud247.core.HealthFacts
import com.newsoftplc.guardfraud247.core.HealthResult
import com.newsoftplc.guardfraud247.core.HealthScore
import com.newsoftplc.guardfraud247.core.InstalledApp
import com.newsoftplc.guardfraud247.core.Matcher
import com.newsoftplc.guardfraud247.core.RiskFinding
import com.newsoftplc.guardfraud247.data.Prefs
import com.newsoftplc.guardfraud247.data.RiskRepository
import com.newsoftplc.guardfraud247.scan.Access
import com.newsoftplc.guardfraud247.scan.DeviceHealth
import com.newsoftplc.guardfraud247.scan.PermissionAudit
import com.newsoftplc.guardfraud247.scan.PowerfulApp
import com.newsoftplc.guardfraud247.scan.Scanner
import com.newsoftplc.guardfraud247.shield.Shield
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors

/** Everything the screens show, computed in one pass on a background thread. */
data class Snapshot(
    val risky: List<RiskFinding>,
    val fakes: List<FakeFinding>,
    val powerful: List<PowerfulApp>,
    val sideloaded: List<InstalledApp>,
    val health: HealthResult,
    val patchDate: String,
    val listVersion: Int,
    val listTrusted: Boolean,
    val trusted: Set<String>,
    val scannedAt: Long,
)

object AppModel {
    val snapshot = MutableStateFlow<Snapshot?>(null)
    val scanning = MutableStateFlow(false)
    val vaultUnlocked = MutableStateFlow(false)
    /** True while Android's file picker is open, so leaving the app for it does not lock the vault. */
    @Volatile var pickerOpen = false

    val io = Executors.newSingleThreadExecutor()

    fun refresh(context: Context) {
        if (!Prefs.consent) return
        val app = context.applicationContext
        scanning.value = true
        io.execute {
            try {
                snapshot.value = scan(app)
            } catch (e: Exception) {
                // Keep the last good result on screen; the next scan tries again.
            } finally {
                scanning.value = false
            }
        }
    }

    private fun scan(context: Context): Snapshot {
        val list = RiskRepository.current(context)
        val apps = Scanner.installedApps(context)
        val trusted = Prefs.trusted
        val risky = Matcher.findRisky(apps, list)
        val fakes = Matcher.findFakes(apps, list)
        val powerful = PermissionAudit.audit(context, apps)
        val sideloaded = PermissionAudit.sideloaded(apps)
        val shieldOn = Prefs.shieldWanted && Shield.state.value != Shield.State.NEEDS_PERMISSION &&
            Shield.state.value != Shield.State.INTERRUPTED
        val blockedNow = risky.count { it.entry.block && shieldOn && it.app.pkg !in trusted }
        // Listed apps that are not being cut off because the Shield is off. Apps the owner marked
        // "I use this app", and entries listed only for information (block = false), do not count.
        val unblocked = risky.count { it.entry.block && !shieldOn && it.app.pkg !in trusted }
        val facts = HealthFacts(
            screenLock = DeviceHealth.screenLock(context),
            patchAgeDays = DeviceHealth.patchAgeDays(),
            rootSigns = DeviceHealth.rootSigns(context),
            developerOptions = DeviceHealth.developerOptions(context),
            usbDebugging = DeviceHealth.usbDebugging(context),
            wirelessDebugging = DeviceHealth.wirelessDebugging(context),
            unknownSourceApps = sideloaded.size,
            shieldOn = shieldOn,
            riskyUnblocked = unblocked,
            riskyBlocked = blockedNow,
            fakeApps = fakes.size,
            powerfulAccessApps = powerful.count { p ->
                !p.app.system && p.app.pkg !in trusted &&
                    (Access.ACCESSIBILITY in p.access || Access.DEVICE_ADMIN in p.access)
            },
        )
        Prefs.setKnown("risky", risky.map { it.app.pkg }.toSet())
        return Snapshot(
            risky, fakes, powerful, sideloaded, HealthScore.evaluate(facts), DeviceHealth.patchDate(),
            list.version, RiskRepository.listTrusted, trusted, System.currentTimeMillis(),
        )
    }
}

/**
 * Confirms it is the owner, by fingerprint, face, or the phone's own PIN, pattern or password.
 * [onUnavailable] runs when the phone has no screen lock at all.
 */
fun authenticate(activity: FragmentActivity, title: String, onSuccess: () -> Unit, onUnavailable: () -> Unit) {
    val allowed = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    if (BiometricManager.from(activity).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
        onUnavailable()
        return
    }
    val prompt = BiometricPrompt(
        activity, ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        },
    )
    prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title).setAllowedAuthenticators(allowed).build())
}

object Palette {
    /** Newsoft brand teal, darkened slightly so white text on it stays readable. */
    val Blue = Color(0xFF1B7C80)
    val Safe = Color(0xFF17794B)
    val SafeBg = Color(0xFFDFF3E8)
    val Warn = Color(0xFF8F5A00)
    val WarnBg = Color(0xFFFBECCB)
    val Risk = Color(0xFFB3261E)
    val RiskBg = Color(0xFFFBE1DE)
}

private val Light = lightColorScheme(
    primary = Palette.Blue, onPrimary = Color.White,
    secondary = Color(0xFF3F6072), error = Palette.Risk,
    background = Color(0xFFF3F5F8), surface = Color.White, surfaceVariant = Color(0xFFE8ECF2),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF7ED0D3), onPrimary = Color(0xFF06282A),
    secondary = Color(0xFF9AB7C8), error = Color(0xFFFF9A92),
    background = Color(0xFF0D151E), surface = Color(0xFF16212D), surfaceVariant = Color(0xFF1E2C3A),
)

@Composable
fun GuardFraud247Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
