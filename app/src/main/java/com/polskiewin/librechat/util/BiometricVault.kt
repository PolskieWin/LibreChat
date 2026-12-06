package com.polskiewin.librechat.util

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object BiometricVault {
    private const val PREFS_NAME = "librechat_biometric_vault"
    private const val KEY_ALIAS = "com.polskiewin.librechat.biometric_key"
    private const val PREF_CIPHERTEXT = "wrapped_passphrase"
    private const val PREF_IV = "wrapped_iv"

    fun canUseBiometric(context: Context): Boolean {
        val mgr = BiometricManager.from(context)
        return mgr.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun isEnrolled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(PREF_CIPHERTEXT, null).isNullOrBlank() &&
            !prefs.getString(PREF_IV, null).isNullOrBlank()
    }

    fun clearEnrollment(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun enrollWithBiometric(
        activity: FragmentActivity,
        passphrase: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val cipher = runCatching {
            val key = getOrCreateKey()
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, key)
            }
        }.getOrElse { err ->
            onError("Keystore init failed: ${err.message}")
            return
        }

        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authedCipher = result.cryptoObject?.cipher
                    if (authedCipher == null) {
                        onError("Missing biometric cipher")
                        return
                    }
                    runCatching {
                        val encrypted = authedCipher.doFinal(passphrase.toByteArray(StandardCharsets.UTF_8))
                        val iv = authedCipher.iv
                        activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                            .putString(PREF_CIPHERTEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                            .putString(PREF_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                            .apply()
                        onSuccess()
                    }.onFailure { err ->
                        onError("Biometric wrap failed: ${err.message}")
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError(errString.toString())
                }
            }
        )

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Enable Biometric Unlock")
            .setSubtitle("Protect your sovereign LibreChat keystore")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

        runCatching {
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        }.onFailure { err ->
            onError("Biometric prompt failed: ${err.message}")
        }
    }

    fun unlockWithBiometric(
        activity: FragmentActivity,
        onDecryptedPassphrase: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ctB64 = prefs.getString(PREF_CIPHERTEXT, null)
        val ivB64 = prefs.getString(PREF_IV, null)
        if (ctB64.isNullOrBlank() || ivB64.isNullOrBlank()) {
            onError("Biometric unlock is not enrolled")
            return
        }

        val cipher = runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = ks.getKey(KEY_ALIAS, null) as SecretKey
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            }
        }.getOrElse { err ->
            onError("Keystore unlock unavailable: ${err.message}")
            return
        }

        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authedCipher = result.cryptoObject?.cipher
                    if (authedCipher == null) {
                        onError("Missing biometric cipher")
                        return
                    }
                    runCatching {
                        val ct = Base64.decode(ctB64, Base64.NO_WRAP)
                        val pt = authedCipher.doFinal(ct)
                        onDecryptedPassphrase(String(pt, StandardCharsets.UTF_8))
                    }.onFailure { err ->
                        onError("Key decryption failed: ${err.message}")
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError(errString.toString())
                }
            }
        )

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock LibreChat")
            .setSubtitle("Decrypt your sovereign Ed25519/X25519 keys")
            .setNegativeButtonText("Use PIN / Passphrase")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

        runCatching {
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        }.onFailure { err ->
            onError("Biometric unlock prompt failed: ${err.message}")
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build()

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(spec)
        return gen.generateKey()
    }
}
