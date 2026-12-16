package dev.hex.strata

import android.content.Context
import android.os.Build
import android.os.CancellationSignal
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.coroutines.resume

enum class SecretKind { pin, password, pattern }

data class VaultCfg(
    val kind: SecretKind = SecretKind.pin,
    val hash: String? = null,
    val salt: String? = null,
    val gestures: Set<String> = emptySet(),
    val bio: Boolean = false,
) {
    val armed get() = hash != null && salt != null

    fun json() = JSONObject().put("kind", kind.name).put("hash", hash).put("salt", salt)
        .put("g", JSONArray(gestures.toList())).put("bio", bio).toString()

    companion object {
        fun parse(s: String) = runCatching {
            val j = JSONObject(s)
            val g = j.optJSONArray("g")
            VaultCfg(
                SecretKind.entries.firstOrNull { it.name == j.optString("kind") } ?: SecretKind.pin,
                j.optString("hash").ifEmpty { null }.takeIf { !j.isNull("hash") },
                j.optString("salt").ifEmpty { null }.takeIf { !j.isNull("salt") },
                (0 until (g?.length() ?: 0)).map { g!!.getString(it) }.toSet(),
                j.optBoolean("bio"),
            )
        }.getOrNull()
    }
}

/**
 * 隠 — hidden apps behind a gesture and a secret. Only a salted PBKDF2 hash is
 * kept (same parameters as the Flutter app, so an imported secret still opens).
 * Wrong guesses lock it out for 30 s, doubling each round, and survive restarts.
 */
object Vault {
    val gestureNames = linkedMapOf(
        "triple" to "Triple tap",
        "two_up" to "Two-finger swipe up",
        "two_down" to "Two-finger swipe down",
        "three_tap" to "Three-finger tap",
        "two_hold" to "Two-finger hold",
    )

    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("strata", 0)
    private val _cfg = MutableStateFlow(VaultCfg())
    val cfg: StateFlow<VaultCfg> = _cfg

    fun init(c: Context) {
        app = c.applicationContext
        prefs.getString("vault", null)?.let { VaultCfg.parse(it) }?.let { _cfg.value = it }
    }

    fun save(v: VaultCfg) {
        _cfg.value = v
        prefs.edit().putString("vault", v.json()).apply()
    }

    private suspend fun hash(secret: String, salt: String) = withContext(Dispatchers.Default) {
        val spec = PBEKeySpec(secret.toCharArray(), Base64.decode(salt, 0), 60000, 256)
        Base64.encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, Base64.NO_WRAP)
    }

    suspend fun setSecret(kind: SecretKind, secret: String) {
        val salt = Base64.encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }, Base64.NO_WRAP)
        save(cfg.value.copy(kind = kind, salt = salt, hash = hash(secret, salt)))
        prefs.edit().putInt("vaultFails", 0).putInt("vaultRounds", 0).apply()
    }

    /** Seconds left in a lockout, 0 if none. */
    val lockedFor: Int get() {
        val left = prefs.getLong("vaultUntil", 0) - System.currentTimeMillis()
        return if (left <= 0) 0 else (left / 1000 + 1).toInt()
    }

    suspend fun check(secret: String): Boolean {
        val c = cfg.value
        if (!c.armed || lockedFor > 0) return false
        val ok = hash(secret, c.salt!!) == c.hash
        val e = prefs.edit()
        if (ok) e.putInt("vaultFails", 0).putInt("vaultRounds", 0)
        else {
            val fails = prefs.getInt("vaultFails", 0) + 1
            if (fails >= 5) {
                val rounds = prefs.getInt("vaultRounds", 0)
                e.putInt("vaultFails", 0).putInt("vaultRounds", rounds + 1)
                    .putLong("vaultUntil", System.currentTimeMillis() + 30_000L * (1 shl rounds.coerceAtMost(6)))
            } else e.putInt("vaultFails", fails)
        }
        e.apply()
        return ok
    }

    val bioAvailable: Boolean
        get() = Build.VERSION.SDK_INT >= 30 &&
            app.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                .canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS

    /** Fingerprint/face; false on cancel, failure or when not set up. */
    suspend fun biometric(ctx: Context, title: String): Boolean {
        if (!bioAvailable || Build.VERSION.SDK_INT < 30) return false
        return suspendCancellableCoroutine { k ->
            val cancel = CancellationSignal()
            k.invokeOnCancellation { cancel.cancel() }
            val prompt = android.hardware.biometrics.BiometricPrompt.Builder(ctx)
                .setTitle(title)
                .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Use ${cfg.value.kind.name}", ctx.mainExecutor) { _, _ -> if (k.isActive) k.resume(false) }
                .build()
            prompt.authenticate(cancel, ctx.mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) { if (k.isActive) k.resume(true) }
                override fun onAuthenticationError(code: Int, s: CharSequence) { if (k.isActive) k.resume(false) }
            })
        }
    }
}
