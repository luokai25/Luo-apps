package com.luo.apps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object AppLockPrefs {
    private const val PREFS = "luo_app_lock"
    private const val ENABLED = "enabled"
    private const val SALT = "salt"
    private const val HASH = "hash"
    fun isEnabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)
    fun setEnabled(context: Context, value: Boolean) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, value).apply() }
    fun hasPin(context: Context) = !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(HASH, null).isNullOrBlank()
    fun setPin(context: Context, pin: String) {
        clearFailedAttempts(context)
        val salt = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val encoded = Base64.encodeToString(salt, Base64.NO_WRAP)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SALT, encoded).putString(HASH, hash(salt, pin)).apply()
    }
    internal fun rateState(context: Context): AppLockRateState {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AppLockRateState(
            failedAttempts = prefs.getInt("failed_attempts", 0).coerceAtLeast(0),
            lockedUntilMillis = prefs.getLong("locked_until_millis", 0L).coerceAtLeast(0L)
        )
    }
    internal fun recordFailedAttempt(context: Context, nowMillis: Long = System.currentTimeMillis()): AppLockRateState {
        val next = AppLockRateLimitPolicy.recordFailure(rateState(context), nowMillis)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("failed_attempts", next.failedAttempts)
            .putLong("locked_until_millis", next.lockedUntilMillis)
            .apply()
        return next
    }
    fun clearFailedAttempts(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("failed_attempts")
            .remove("locked_until_millis")
            .apply()
    }
    fun verify(context: Context, pin: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = prefs.getString(SALT, null)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } ?: return false
        val expected = prefs.getString(HASH, null) ?: return false
        return MessageDigest.isEqual(expected.toByteArray(), hash(salt, pin).toByteArray())
    }
    private fun hash(salt: ByteArray, pin: String): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        val derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return Base64.encodeToString(derived, Base64.NO_WRAP)
    }
}

class AppLockActivity : FragmentActivity() {
    companion object {
        const val EXTRA_TARGET = "target_app"
        const val EXTRA_AUTHENTICATION_TOKEN = "app_lock_authentication_token"
    }
    private var error by mutableStateOf("")
    private var biometricAvailable = false
    private var unlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        biometricAvailable = BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        setContent {
            var rateState by remember { mutableStateOf(AppLockPrefs.rateState(this@AppLockActivity)) }
            var clockMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(rateState.lockedUntilMillis) {
                while (AppLockRateLimitPolicy.remainingMillis(rateState, System.currentTimeMillis()) > 0L) {
                    clockMillis = System.currentTimeMillis()
                    delay(1000L)
                }
                clockMillis = System.currentTimeMillis()
            }
            val remainingMillis = AppLockRateLimitPolicy.remainingMillis(rateState, clockMillis)
            val remainingSeconds = AppLockRateLimitPolicy.remainingSeconds(remainingMillis)
            MaterialTheme(colorScheme = darkColorScheme(background = LuoPalette.background, surface = LuoPalette.surface, primary = LuoPalette.silverHighlight)) {
                var pin by remember { mutableStateOf("") }
                LuoGlassBackdrop {
                Box(Modifier.fillMaxSize().background(Color.Transparent), contentAlignment = Alignment.Center) {
                    Column(Modifier.fillMaxWidth().padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Lock, null, tint = LuoPalette.text, modifier = Modifier.size(48.dp))
                        Text("LUO APPS", color = LuoThemeColor(Color(0xFFE9EDF4)), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, modifier = Modifier.padding(top = 16.dp))
                        Text("Your apps are protected", color = LuoPalette.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, bottom = 22.dp))
                        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12) }, label = { Text("App password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                        if (remainingMillis > 0L) {
                            Text("Too many incorrect attempts. Try again in ${remainingSeconds} seconds.", color = LuoThemeColor(Color(0xFFFFB36B)), fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                        } else if (error.isNotBlank()) {
                            Text(error, color = LuoThemeColor(Color(0xFFFF858C)), fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                        }
                        Button(onClick = {
                            if (remainingMillis > 0L) return@Button
                            if (AppLockPrefs.verify(this@AppLockActivity, pin)) {
                                AppLockPrefs.clearFailedAttempts(this@AppLockActivity)
                                rateState = AppLockRateState()
                                openTarget()
                            } else {
                                rateState = AppLockPrefs.recordFailedAttempt(this@AppLockActivity)
                                error = "Incorrect password."
                                pin = ""
                            }
                        }, enabled = remainingMillis == 0L, modifier = Modifier.fillMaxWidth().padding(top = 14.dp), shape = RoundedCornerShape(15.dp)) {
                            Text(if (remainingMillis > 0L) "Wait ${remainingSeconds}s" else "Unlock")
                        }
                        if (biometricAvailable) OutlinedButton(onClick = ::authenticateBiometric, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Rounded.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Unlock with fingerprint")
                        }
                    }
                }
                }
            }
            LaunchedEffect(biometricAvailable) {
                if (biometricAvailable) authenticateBiometric()
            }
        }
    }

    private fun authenticateBiometric() {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                AppLockPrefs.clearFailedAttempts(this@AppLockActivity)
                openTarget()
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) error = errString.toString() }
            override fun onAuthenticationFailed() { error = "Fingerprint not recognized. Try again or use your password." }
        })
        val info = BiometricPrompt.PromptInfo.Builder().setTitle("Unlock Luo Apps").setSubtitle("Use your fingerprint").setNegativeButtonText("Use password").setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build()
        runCatching { prompt.authenticate(info) }.onFailure { error = "Fingerprint unlock isn't available. Use your app password." }
    }

    private fun openTarget() {
        if (unlocked) return
        unlocked = true
        val target = when (intent.getStringExtra(EXTRA_TARGET)) {
            "GalleryActivity" -> GalleryActivity::class.java
            "GalleryExperienceActivity" -> GalleryExperienceActivity::class.java
            "CameraActivity" -> CameraActivity::class.java
            "MusicActivity" -> MusicActivity::class.java
            "NotesActivity" -> NotesActivity::class.java
            "FilesActivity" -> FilesActivity::class.java
            "PlannerActivity" -> PlannerActivity::class.java
            "RecorderActivity" -> RecorderActivity::class.java
            "NetworkActivity" -> NetworkActivity::class.java
            "LuoAiActivity" -> LuoAiActivity::class.java
            "BrowserActivity" -> BrowserActivity::class.java
            "MailActivity" -> MailActivity::class.java
            "LuoWordActivity" -> LuoWordActivity::class.java
            "VaultActivity" -> VaultActivity::class.java
            "PasswordVaultActivity" -> PasswordVaultActivity::class.java
            "VaultRecoveryActivity" -> VaultRecoveryActivity::class.java
            "VaultBrowserActivity" -> VaultBrowserActivity::class.java
            "LuoPaintStudioActivity" -> LuoPaintStudioActivity::class.java
            "LuoShareActivity" -> LuoShareActivity::class.java
            "LuoPaintActivity" -> LuoPaintActivity::class.java
            "LuoCalculatorActivity" -> LuoCalculatorActivity::class.java
            "LuoCodeActivity" -> LuoCodeActivity::class.java
            "LuoScannerActivity", "LuoMdScannerActivity" -> LuoScannerActivity::class.java
            "LuoAppModuleActivity" -> LuoAppModuleActivity::class.java
            else -> null
        }
        if (target != null) {
            val targetIntent = Intent(this, target)
                .addFlags(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            targetIntent.action = intent.action
            targetIntent.setDataAndType(intent.data, intent.type)
            targetIntent.clipData = intent.clipData
            intent.extras?.let { extras ->
                extras.keySet().filter { it != EXTRA_TARGET }.forEach { key ->
                    when (val value = extras.get(key)) {
                        is String -> targetIntent.putExtra(key, value)
                        is Uri -> targetIntent.putExtra(key, value)
                        is Boolean -> targetIntent.putExtra(key, value)
                        is Int -> targetIntent.putExtra(key, value)
                        is Long -> targetIntent.putExtra(key, value)
                        is Float -> targetIntent.putExtra(key, value)
                        is Double -> targetIntent.putExtra(key, value)
                        is ArrayList<*> -> when {
                            value.all { it is String } -> targetIntent.putStringArrayListExtra(key, ArrayList(value.filterIsInstance<String>()))
                            value.all { it is Uri } -> targetIntent.putParcelableArrayListExtra(key, ArrayList(value.filterIsInstance<Uri>()))
                        }
                    }
                }
            }
            targetIntent.putExtra(EXTRA_AUTHENTICATION_TOKEN, AppLockLaunchTokenStore.issue())
            startActivity(targetIntent)
        }
        finish()
    }
}
