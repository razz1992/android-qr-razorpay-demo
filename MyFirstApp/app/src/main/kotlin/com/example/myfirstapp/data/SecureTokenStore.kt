package com.example.myfirstapp.data

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface TokenStore {
  fun load(): AuthSession?
  fun save(session: AuthSession)
  fun clear()
}

/**
 * Encrypts [AuthSession] using an Android Keystore-backed AES-256-GCM key and saves
 * only the base64 IV + ciphertext in [SharedPreferences]. Zero external dependencies.
 */
class KeystoreTokenStore(
  private val prefs: SharedPreferences,
) : TokenStore {

  private val json = Json { ignoreUnknownKeys = true }

  private fun getOrCreateKey(): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
    val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    if (existing != null) return existing

    val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
    val spec = KeyGenParameterSpec.Builder(
      KEY_ALIAS,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    keyGenerator.init(spec)
    return keyGenerator.generateKey()
  }

  override fun load(): AuthSession? {
    val ivB64 = prefs.getString(PREF_IV, null) ?: return null
    val ctB64 = prefs.getString(PREF_CIPHERTEXT, null) ?: return null

    return try {
      val iv = Base64.decode(ivB64, Base64.NO_WRAP)
      val ciphertext = Base64.decode(ctB64, Base64.NO_WRAP)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
      val plainText = String(cipher.doFinal(ciphertext), Charsets.UTF_8)
      json.decodeFromString<AuthSession>(plainText)
    } catch (_: Exception) {
      // Key invalidated or corrupted blob — clear so the user can sign in cleanly.
      clear()
      null
    }
  }

  override fun save(session: AuthSession) {
    val plainBytes = json.encodeToString(session).toByteArray(Charsets.UTF_8)
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
    val iv = cipher.iv
    val ciphertext = cipher.doFinal(plainBytes)

    prefs.edit()
      .putString(PREF_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
      .putString(PREF_CIPHERTEXT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
      .apply()
  }

  override fun clear() {
    prefs.edit().remove(PREF_IV).remove(PREF_CIPHERTEXT).apply()
  }

  private companion object {
    const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    const val KEY_ALIAS = "myfirstapp_auth_aes_key"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val GCM_TAG_BITS = 128
    const val PREF_IV = "session_iv"
    const val PREF_CIPHERTEXT = "session_ct"
  }
}

class InMemoryTokenStore(
  initial: AuthSession? = null,
) : TokenStore {
  private var session: AuthSession? = initial
  override fun load(): AuthSession? = session
  override fun save(session: AuthSession) { this.session = session }
  override fun clear() { session = null }
}
