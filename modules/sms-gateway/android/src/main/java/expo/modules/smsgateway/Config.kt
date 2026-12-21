package expo.modules.smsgateway

import android.content.Context
import android.content.pm.ApplicationInfo
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Nastavitve povezave in zadnje stanje storitve (SharedPreferences). Žeton je šifriran s ključem v
 * Android Keystore, ki ne zapusti telefona; varnostne kopije so v aplikaciji izklopljene.
 */
class Config(context: Context) {
  private val app = context.applicationContext
  private val prefs = app.getSharedPreferences("sms_gateway", Context.MODE_PRIVATE)

  /** http:// je dovoljen samo, če ga dovoli manifest (razvojna gradnja ali SMS_ALLOW_HTTP=1) */
  val allowsHttp: Boolean
    get() = (app.applicationInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0

  var serverUrl: String?
    get() = prefs.getString("server_url", null)
    set(value) = prefs.edit().putString("server_url", value).apply()

  var token: String?
    get() = prefs.getString("token", null)?.let { runCatching { TokenCipher.decrypt(it) }.getOrNull() }
    set(value) = prefs.edit().putString("token", value?.let { TokenCipher.encrypt(it) }).apply()

  val isPaired: Boolean
    get() = serverUrl != null && token != null

  /** Uporabnik je pošiljanje vklopil (storitev se po ponovnem zagonu telefona sama zažene). */
  var wantRunning: Boolean
    get() = prefs.getBoolean("want_running", false)
    set(value) = prefs.edit().putBoolean("want_running", value).apply()

  var deviceName: String?
    get() = prefs.getString("device_name", null)
    set(value) = prefs.edit().putString("device_name", value).apply()

  var companyName: String?
    get() = prefs.getString("company_name", null)
    set(value) = prefs.edit().putString("company_name", value).apply()

  /** Nastavitve s strežnika */
  var serverEnabled: Boolean
    get() = prefs.getBoolean("server_enabled", true)
    set(value) = prefs.edit().putBoolean("server_enabled", value).apply()

  var pollInterval: Int
    get() = prefs.getInt("poll_interval", 10)
    set(value) = prefs.edit().putInt("poll_interval", value.coerceIn(5, 300)).apply()

  var sendInterval: Int
    get() = prefs.getInt("send_interval", 3)
    set(value) = prefs.edit().putInt("send_interval", value.coerceIn(1, 300)).apply()

  var lastSyncAt: Long
    get() = prefs.getLong("last_sync_at", 0)
    set(value) = prefs.edit().putLong("last_sync_at", value).apply()

  var lastError: String?
    get() = prefs.getString("last_error", null)
    set(value) = prefs.edit().putString("last_error", value).apply()

  fun clear() {
    prefs.edit().clear().apply()
  }
}

private object TokenCipher {
  private const val ALIAS = "sms_gateway_token"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"

  private fun key(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }

    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    generator.init(
      KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    )
    return generator.generateKey()
  }

  fun encrypt(plain: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key())
    val data = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(data, Base64.NO_WRAP)
  }

  fun decrypt(encoded: String): String {
    val data = Base64.decode(encoded, Base64.NO_WRAP)
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
    return String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
  }
}
