package expo.modules.smsgateway

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import expo.modules.kotlin.exception.CodedException
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.util.Calendar

class InsecureUrlException : CodedException("Ta različica aplikacije dovoli samo naslov https://.")

/** Vmesnik za JavaScript; pošiljanje samo teče v GatewayService tudi brez odprte aplikacije. */
class SmsGatewayModule : Module() {
  private val context: Context
    get() = appContext.reactContext ?: throw Exceptions.ReactContextLost()

  override fun definition() = ModuleDefinition {
    Name("SmsGateway")

    Constant("allowsHttp") { Config(context).allowsHttp }

    Function("getState") {
      val config = Config(context)
      val store = Store.get(context)
      val today = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
      }.timeInMillis

      mapOf(
        "paired" to config.isPaired,
        "serverUrl" to config.serverUrl,
        "deviceName" to config.deviceName,
        "companyName" to config.companyName,
        "wantRunning" to config.wantRunning,
        "running" to GatewayService.isRunning,
        "serverEnabled" to config.serverEnabled,
        "lastSyncAt" to config.lastSyncAt.takeIf { it > 0 }?.toDouble(),
        "lastError" to config.lastError,
        "queued" to store.queuedCount(),
        "sentToday" to store.sentSince(today),
        "ignoringBatteryOptimizations" to DeviceInfo.isIgnoringBatteryOptimizations(context),
      )
    }

    /** Shrani povezavo po uspešnem /pair (žeton se šifrira v Keystore). */
    Function("configure") { serverUrl: String, token: String, deviceName: String?, companyName: String? ->
      val config = Config(context)
      if (!serverUrl.startsWith("https://") && !config.allowsHttp) throw InsecureUrlException()

      Store.get(context).clear()
      config.clear()
      config.serverUrl = serverUrl.trimEnd('/')
      config.token = token
      config.deviceName = deviceName
      config.companyName = companyName
    }

    Function("start") {
      if (!Config(context).isPaired) throw CodedException("Telefon ni povezan.")
      GatewayService.start(context)
    }

    Function("stop") {
      GatewayService.stop(context)
    }

    /** Odklop: strežniku sporoči odjavo (če je dosegljiv) in pobriše vse lokalne podatke. */
    AsyncFunction("unpair") {
      val config = Config(context)
      GatewayService.stop(context)
      val url = config.serverUrl
      val token = config.token
      if (url != null && token != null) {
        runCatching { Api(url, token, "MojSMS-Android/${DeviceInfo.appVersion(context)}").unpair() }
      }
      Store.get(context).clear()
      config.clear()
    }

    Function("recentMessages") { limit: Int ->
      Store.get(context).recent(limit.coerceIn(1, 200))
    }

    Function("getSims") {
      DeviceInfo.sims(context)
    }

    Function("getAppVersion") {
      DeviceInfo.appVersion(context)
    }

    /** Sistemsko okno »Dovoli delovanje v ozadju« (izjema pri varčevanju baterije). */
    Function("requestIgnoreBatteryOptimizations") {
      val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      runCatching { context.startActivity(intent) }.isSuccess
    }

    Function("openAppSettings") {
      val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(intent)
    }
  }
}
