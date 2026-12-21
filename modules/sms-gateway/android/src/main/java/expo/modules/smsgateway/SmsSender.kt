package expo.modules.smsgateway

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log

/** Oddaja sporočila v omrežje; izid pride v SmsResultReceiver. */
object SmsSender {
  private const val TAG = "SmsGateway"
  const val ACTION_SENT = "expo.modules.smsgateway.SENT"
  const val ACTION_DELIVERED = "expo.modules.smsgateway.DELIVERED"

  fun send(context: Context, store: Store, message: Store.Message) {
    val manager = (
      try {
        managerFor(context, message.simSlot)
      } catch (e: SecurityException) {
        store.failNow(message, "no_permission", "Aplikacija nima dovoljenja za branje SIM kartic.", retryable = true)
        return
      }
    ) ?: run {
      store.failNow(message, "no_sim", "Na telefonu ni SIM kartice v reži ${(message.simSlot ?: 0) + 1}.", retryable = false)
      return
    }

    val parts = manager.divideMessage(message.body)
    if (parts.isEmpty()) {
      store.failNow(message, "empty", "Sporočilo je prazno.", retryable = false)
      return
    }

    val sent = ArrayList<PendingIntent>(parts.size)
    val delivered = ArrayList<PendingIntent>(parts.size)
    parts.indices.forEach { part ->
      sent.add(intent(context, ACTION_SENT, message, part, PendingIntent.FLAG_IMMUTABLE))
      // Sistem doda PDU s stanjem dostave, zato mora biti spremenljiv (izrecen prejemnik)
      delivered.add(intent(context, ACTION_DELIVERED, message, part, PendingIntent.FLAG_MUTABLE))
    }

    store.markSending(message, parts.size)

    try {
      if (parts.size == 1) {
        manager.sendTextMessage(message.recipient, null, parts[0], sent[0], delivered[0])
      } else {
        manager.sendMultipartTextMessage(message.recipient, null, parts, sent, delivered)
      }
      store.markSubmitted(message)
    } catch (e: SecurityException) {
      Log.w(TAG, "SEND_SMS ni dovoljen", e)
      store.failNow(message, "no_permission", "Aplikacija nima dovoljenja za pošiljanje SMS.", retryable = true)
    } catch (e: Exception) {
      // Klic je vrgel napako, preden je sporočilo prišlo do omrežja
      Log.w(TAG, "Pošiljanje ni uspelo", e)
      store.failNow(message, "send_error", e.message ?: e.javaClass.simpleName, retryable = false)
    }
  }

  private fun intent(context: Context, action: String, message: Store.Message, part: Int, flag: Int): PendingIntent {
    val intent = Intent(action, Uri.parse("smsgateway://${message.id}/${message.attempt}/$part"))
      .setClass(context, SmsResultReceiver::class.java)
      .putExtra("id", message.id)
      .putExtra("attempt", message.attempt)
    return PendingIntent.getBroadcast(context, 0, intent, flag or PendingIntent.FLAG_UPDATE_CURRENT)
  }

  /** SmsManager za SIM v reži (null = privzeta kartica); null, če reža nima aktivne kartice. */
  private fun managerFor(context: Context, slot: Int?): SmsManager? {
    val default: SmsManager = (
      if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
      else @Suppress("DEPRECATION") SmsManager.getDefault()
    ) ?: return null
    if (slot == null) return default

    val subscriptions = context.getSystemService(SubscriptionManager::class.java) ?: return null
    val info = subscriptions.getActiveSubscriptionInfoForSimSlotIndex(slot) ?: return null

    return if (Build.VERSION.SDK_INT >= 31) {
      default.createForSubscriptionId(info.subscriptionId)
    } else {
      @Suppress("DEPRECATION")
      SmsManager.getSmsManagerForSubscriptionId(info.subscriptionId)
    }
  }

  fun errorCode(resultCode: Int): String = when (resultCode) {
    SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "generic_failure"
    SmsManager.RESULT_ERROR_RADIO_OFF -> "radio_off"
    SmsManager.RESULT_ERROR_NULL_PDU -> "null_pdu"
    SmsManager.RESULT_ERROR_NO_SERVICE -> "no_service"
    SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "limit_exceeded"
    SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED -> "short_code_not_allowed"
    SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED -> "short_code_never_allowed"
    else -> "error_$resultCode"
  }

  /** Brez omrežja je gotovo, da del ni odšel. */
  fun isRetryable(resultCode: Int): Boolean =
    resultCode == SmsManager.RESULT_ERROR_RADIO_OFF || resultCode == SmsManager.RESULT_ERROR_NO_SERVICE
}

/** Potrdila SENT in DELIVERED za posamezen del sporočila. */
class SmsResultReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val id = intent.getStringExtra("id") ?: return
    val attempt = intent.getIntExtra("attempt", 0)
    val store = Store.get(context)

    when (intent.action) {
      SmsSender.ACTION_SENT -> {
        val ok = resultCode == Activity.RESULT_OK
        store.partSent(id, attempt, ok, if (ok) null else SmsSender.errorCode(resultCode), SmsSender.isRetryable(resultCode))
      }
      SmsSender.ACTION_DELIVERED -> {
        val ok = deliveryStatus(intent) ?: return
        store.partDelivered(id, attempt, ok)
      }
      else -> return
    }

    GatewayService.poke(context)
  }

  /** true = dostavljeno, false = trajna napaka, null = vmesno stanje (omrežje še poskuša). */
  private fun deliveryStatus(intent: Intent): Boolean? {
    val pdu = intent.getByteArrayExtra("pdu") ?: return null
    val format = intent.getStringExtra("format") ?: return null
    val status = SmsMessage.createFromPdu(pdu, format)?.status ?: return null

    // GSM TP-Status: 0x00–0x1F dostavljeno, 0x20–0x3F še poskuša, od 0x40 neuspešno.
    // CDMA vrača drugačne vrednosti; 0 je tudi tam uspeh.
    return when {
      format == "3gpp2" -> status == 0
      status < 0x20 -> true
      status < 0x40 -> null
      else -> false
    }
  }
}
