package expo.modules.smsgateway

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Po ponovnem zagonu telefona ali posodobitvi aplikacije znova zažene pošiljanje, če je bilo vklopljeno. */
class BootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

    val config = Config(context)
    if (config.isPaired && config.wantRunning) {
      GatewayService.start(context)
    }
  }
}
