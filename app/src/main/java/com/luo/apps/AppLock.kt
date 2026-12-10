package com.luo.apps

import android.content.Context
import android.content.Intent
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
        val salt = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val encoded = Base64.encodeToString(salt, Base64.NO_WRAP)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SALT, encoded).putString(HASH, hash(salt, pin)).apply()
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
    companion object { const val EXTRA_TARGET = "target_app" }
    private var error by mutableStateOf("")
    private var biometricAvailable = false
    private var unlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        biometricAvailable = BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF090B10), surface = Color(0xFF171B22), primary = Color(0xFFE9EDF4))) {
                var pin by remember { mutableStateOf("") }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF263244), Color(0xFF090B10)))), contentAlignment = Alignment.Center) {
                    Column(Modifier.fillMaxWidth().padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Lock, null, tint = Color(0xFFE9EDF4), modifier = Modifier.size(48.dp))
                        Text("LUO APPS", color = Color(0xFFE9EDF4), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, modifier = Modifier.padding(top = 16.dp))
                        Text("Your apps are protected", color = Color(0xFFA3ADBA), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, bottom = 22.dp))
                        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12) }, label = { Text("App password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                        if (error.isNotBlank()) Text(error, color = Color(0xFFFF858C), fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                        Button(onClick = {
                            if (AppLockPrefs.verify(this@AppLockActivity, pin)) openTarget()
                            else { error = "Incorrect password."; pin = "" }
                        }, modifier = Modifier.fillMaxWidth().padding(top = 14.dp), shape = RoundedCornerShape(15.dp)) { Text("Unlock") }
                        if (biometricAvailable) OutlinedButton(onClick = ::authenticateBiometric, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Rounded.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Unlock with fingerprint")
                        }
                    }
                }
            }
        }
        if (biometricAvailable) authenticateBiometric()
    }

    private fun authenticateBiometric() {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { openTarget() }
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
            "CameraActivity" -> CameraActivity::class.java
            "MusicActivity" -> MusicActivity::class.java
            "NotesActivity" -> NotesActivity::class.java
            "FilesActivity" -> FilesActivity::class.java
            "PlannerActivity" -> PlannerActivity::class.java
            "RecorderActivity" -> RecorderActivity::class.java
            "NetworkActivity" -> NetworkActivity::class.java
            "LuoAiActivity" -> LuoAiActivity::class.java
            "VaultActivity" -> VaultActivity::class.java
            "PasswordVaultActivity" -> PasswordVaultActivity::class.java
            "VaultRecoveryActivity" -> VaultRecoveryActivity::class.java
            "VaultBrowserActivity" -> VaultBrowserActivity::class.java
            "LuoPaintStudioActivity" -> LuoPaintStudioActivity::class.java
            "LuoPaintActivity" -> LuoPaintActivity::class.java
            else -> null
        }
        if (target != null) {
            val targetIntent = Intent(this, target)
                .addFlags(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.extras?.let { extras ->
                extras.keySet().filter { it != EXTRA_TARGET }.forEach { key ->
                    when (val value = extras.get(key)) {
                        is String -> targetIntent.putExtra(key, value)
                        is ArrayList<*> -> if (value.all { it is String }) targetIntent.putStringArrayListExtra(key, ArrayList(value.filterIsInstance<String>()))
                    }
                }
            }
            startActivity(targetIntent)
        }
        finish()
    }
}
