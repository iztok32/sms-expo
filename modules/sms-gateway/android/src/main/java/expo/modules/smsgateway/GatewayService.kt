package expo.modules.smsgateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject

/**
 * Storitev v ospredju: vsakih poll_interval sekund pokliče sync (poročila + stanje → nova sporočila),
 * nato pošilja sporočila iz lokalne vrste z razmikom send_interval. Brez potisnih obvestil (FCM).
 */
class GatewayService : Service() {

  companion object {
    private const val TAG = "SmsGateway"
    private const val CHANNEL = "gateway"
    private const val NOTIFICATION_ID = 1
    private const val ACTION_STOP = "expo.modules.smsgateway.STOP"
    private const val SIMS_EVERY_MS = 10 * 60 * 1000L
    private const val MAX_LOCAL_QUEUE = 20

    @Volatile var isRunning = false
      private set

    @Volatile private var instance: GatewayService? = null

    fun start(context: Context) {
      Config(context).wantRunning = true
      context.startForegroundService(Intent(context, GatewayService::class.java))
    }

    fun stop(context: Context) {
      Config(context).wantRunning = false
      if (isRunning) {
        context.startService(Intent(context, GatewayService::class.java).setAction(ACTION_STOP))
      }
    }

    /** Novo poročilo ali sprememba: naj zanka ne čaka do naslednjega rednega klica. */
    fun poke(@Suppress("UNUSED_PARAMETER") context: Context) {
      instance?.wake()
    }
  }

  private lateinit var config: Config
  private lateinit var store: Store
  private var worker: Thread? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private val lock = Object()
  @Volatile private var active = false
  private var woken = false
  private var lastSimsAt = 0L
  private var lastSendAt = 0L
  private var failures = 0

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    config = Config(this)
    store = Store.get(this)
    createChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    // startForeground mora biti klican hitro, tudi kadar se storitev takoj ustavi
    goForeground(text())

    if (intent?.action == ACTION_STOP || !config.isPaired || !config.wantRunning) {
      shutdown()
      return START_NOT_STICKY
    }

    if (worker?.isAlive != true) {
      active = true
      isRunning = true
      instance = this
      wakeLock = getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MojSms:gateway")
        ?.apply { setReferenceCounted(false); acquire() }
      worker = Thread(::loop, "sms-gateway").apply { start() }
    }

    return START_STICKY
  }

  override fun onDestroy() {
    active = false
    wake()
    isRunning = false
    instance = null
    wakeLock?.takeIf { it.isHeld }?.release()
    super.onDestroy()
  }

  private fun shutdown() {
    active = false
    wake()
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun wake() = synchronized(lock) {
    woken = true
    lock.notifyAll()
  }

  private fun sleep(ms: Long) = synchronized(lock) {
    if (!woken && active && ms > 0) lock.wait(ms)
    woken = false
  }

  private fun loop() {
    // Prejšnji proces je umrl med pošiljanjem: izid tistih sporočil ni znan
    store.recover(includeSending = true)
    store.prune()

    while (active) {
      val delay = try {
        cycle()
      } catch (e: Exception) {
        Log.e(TAG, "Napaka v zanki", e)
        config.lastError = e.message ?: e.javaClass.simpleName
        backoff()
      }
      updateNotification()
      sleep(delay)
    }
  }

  /** En krog; vrne, koliko ms naj zanka počaka. */
  private fun cycle(): Long {
    store.recover(includeSending = false)

    val api = Api(config.serverUrl ?: return stopNow(), config.token ?: return stopNow(), "MojSMS-Android/${DeviceInfo.appVersion(this)}")
    val reports = store.pendingReports()
    val response = try {
      api.sync(payload(reports))
    } catch (e: java.io.IOException) {
      config.lastError = "Strežnik ni dosegljiv (${e.javaClass.simpleName})."
      return backoff()
    }

    when (response.code) {
      200 -> handleSync(response.body, reports)
      401 -> return unpaired()
      403 -> {
        config.lastError = "Podjetje trenutno nima dostopa do pošiljanja. Poskusim znova čez minuto."
        return 60_000
      }
      429 -> {
        config.lastError = "Preveč zahtev, počakam."
        return 60_000
      }
      else -> {
        config.lastError = response.body?.optString("message")?.takeIf { it.isNotBlank() }
          ?: "Strežnik je vrnil napako ${response.code}."
        return backoff()
      }
    }

    failures = 0
    config.lastError = null
    config.lastSyncAt = System.currentTimeMillis()

    // Pošlji eno sporočilo na krog, da gre poročilo čim prej na strežnik
    val interval = config.sendInterval * 1000L
    val wait = interval - (System.currentTimeMillis() - lastSendAt)
    if (config.serverEnabled && DeviceInfo.canSend(this)) {
      if (wait > 0) return wait
      store.nextPending()?.let { message ->
        SmsSender.send(this, store, message)
        lastSendAt = System.currentTimeMillis()
        return interval
      }
    }

    return if (store.hasReports()) 2_000 else config.pollInterval * 1000L
  }

  private fun payload(reports: List<Store.Report>): JSONObject {
    val claim = config.serverEnabled && DeviceInfo.canSend(this) && store.queuedCount() < MAX_LOCAL_QUEUE

    return JSONObject().apply {
      put("claim", claim)
      put("app_version", DeviceInfo.appVersion(this@GatewayService))
      put("os_version", Build.VERSION.RELEASE)
      DeviceInfo.battery(this@GatewayService)?.let { (level, charging) ->
        put("battery_level", level)
        put("is_charging", charging)
      }

      if (System.currentTimeMillis() - lastSimsAt > SIMS_EVERY_MS) {
        val sims = DeviceInfo.sims(this@GatewayService)
        // Brez dovoljenja seznam ni znan; ne pošljemo praznega, da strežnik ne izklopi kartic
        if (sims.isNotEmpty()) {
          put("sims", JSONArray(sims.map { JSONObject(it) }))
          lastSimsAt = System.currentTimeMillis()
        }
      }

      put("reports", JSONArray(reports.map { report ->
        JSONObject().apply {
          put("id", report.id)
          put("attempt", report.attempt)
          put("status", report.status)
          put("occurred_at", report.occurredAt)
          report.errorCode?.let { put("error_code", it.take(64)) }
          report.errorMessage?.let { put("error_message", it.take(500)) }
          put("retryable", report.retryable)
        }
      }))
    }
  }

  private fun handleSync(body: JSONObject?, reports: List<Store.Report>) {
    // 200 = strežnik je obdelal vsa poslana poročila
    reports.lastOrNull()?.let { store.deleteReports(it.rowId) }

    body?.optJSONObject("settings")?.let { settings ->
      config.serverEnabled = settings.optBoolean("enabled", true)
      config.pollInterval = settings.optInt("poll_interval", 10)
      config.sendInterval = settings.optInt("send_interval", 3)
      settings.optString("device_name").takeIf { it.isNotBlank() }?.let { config.deviceName = it }
      settings.optString("company_name").takeIf { it.isNotBlank() }?.let { config.companyName = it }
    }

    val messages = body?.optJSONArray("messages") ?: return
    for (i in 0 until messages.length()) {
      val m = messages.getJSONObject(i)
      store.receive(
        Store.Message(
          id = m.getString("id"),
          attempt = m.getInt("attempt"),
          recipient = m.getString("to"),
          body = m.getString("body"),
          simSlot = if (m.isNull("sim_slot")) null else m.getInt("sim_slot"),
        ),
        m.optLong("expires_in", 0),
      )
    }
  }

  private fun unpaired(): Long {
    config.clear()
    store.clear()
    config.lastError = "Telefon ni več povezan s strežnikom. Povežite ga znova."
    return stopNow()
  }

  private fun stopNow(): Long {
    config.wantRunning = false
    active = false
    android.os.Handler(mainLooper).post { shutdown() }
    return 0
  }

  private fun backoff(): Long {
    failures++
    val base = config.pollInterval * 1000L
    return (base shl (failures - 1).coerceAtMost(4)).coerceAtMost(120_000)
  }

  private fun createChannel() {
    val channel = NotificationChannel(CHANNEL, "Pošiljanje SMS", NotificationManager.IMPORTANCE_LOW)
    channel.description = "Stanje povezave s strežnikom Moj SMS"
    getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
  }

  private fun text(): String {
    config.lastError?.let { return it }
    val today = Calendar.getInstance().apply {
      set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val queued = store.queuedCount()
    val sent = store.sentSince(today)
    return buildString {
      append("Poslano danes: $sent")
      if (queued > 0) append(" · v vrsti: $queued")
      if (!config.serverEnabled) append(" · na strežniku izklopljeno")
      else if (!DeviceInfo.canSend(this@GatewayService)) append(" · ni dovoljenja za SMS")
    }
  }

  private fun notification(text: String): Notification {
    val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
      PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
    }
    return Notification.Builder(this, CHANNEL)
      .setSmallIcon(android.R.drawable.stat_notify_chat)
      .setContentTitle(config.companyName?.let { "Moj SMS · $it" } ?: "Moj SMS")
      .setContentText(text)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(open)
      .build()
  }

  private fun goForeground(text: String) {
    val notification = notification(text)
    if (Build.VERSION.SDK_INT >= 34) {
      startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  private fun updateNotification() {
    if (!active) return
    getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(text()))
  }
}
