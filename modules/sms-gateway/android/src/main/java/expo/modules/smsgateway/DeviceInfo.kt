package expo.modules.smsgateway

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.telephony.SubscriptionManager

/** Stanje telefona, ki ga aplikacija pošlje strežniku. */
object DeviceInfo {

  fun has(context: Context, permission: String): Boolean =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

  fun canSend(context: Context): Boolean = has(context, Manifest.permission.SEND_SMS)

  fun appVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

  /** Raven baterije (0–100) in polnjenje; null, če ni podatka. */
  fun battery(context: Context): Pair<Int, Boolean>? {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null

    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

    return (level * 100 / scale) to charging
  }

  /** Aktivne SIM kartice (reža, ime, operater, številka, če jo kartica pozna). Brez dovoljenja prazno. */
  fun sims(context: Context): List<Map<String, Any?>> {
    if (!has(context, Manifest.permission.READ_PHONE_STATE)) return emptyList()
    val manager = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()

    val list = try {
      manager.activeSubscriptionInfoList.orEmpty()
    } catch (e: SecurityException) {
      return emptyList()
    }

    return list.map { info ->
      val number = try {
        when {
          Build.VERSION.SDK_INT >= 33 && has(context, Manifest.permission.READ_PHONE_NUMBERS) ->
            manager.getPhoneNumber(info.subscriptionId)
          Build.VERSION.SDK_INT < 33 -> @Suppress("DEPRECATION") info.number
          else -> null
        }
      } catch (e: SecurityException) {
        null
      }

      mapOf(
        "slot" to info.simSlotIndex,
        "name" to info.displayName?.toString(),
        "carrier" to info.carrierName?.toString(),
        "number" to number?.takeIf { it.isNotBlank() },
      )
    }
  }

  fun isIgnoringBatteryOptimizations(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) ?: false
}
