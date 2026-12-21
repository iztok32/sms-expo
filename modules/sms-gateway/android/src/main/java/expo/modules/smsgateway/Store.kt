package expo.modules.smsgateway

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

/**
 * Trajna vrsta na telefonu (SQLite). Pravila iz docs/api.md strežnika:
 * - sporočilo se shrani, preden se pošlje; ključ je (id, attempt);
 * - isti (id, attempt) se ne pošlje dvakrat, ponovi se samo zadnje poročilo;
 * - novejši poskus izloči starejši neposlan poskus;
 * - stanje "sending" (klic pošiljanja brez znanega izida) se po zrušitvi sporoči kot neznan izid.
 *
 * Stanja: pending → sending → submitted → sent → delivered, ali failed / skipped.
 */
class Store private constructor(context: Context) :
  SQLiteOpenHelper(context.applicationContext, "sms_gateway.db", null, 1) {

  companion object {
    @Volatile private var instance: Store? = null

    fun get(context: Context): Store =
      instance ?: synchronized(this) { instance ?: Store(context).also { instance = it } }

    /** Po toliko časa brez potrdila SENT izid velja za neznan */
    private const val SUBMIT_TIMEOUT_MS = 10 * 60 * 1000L
  }

  data class Message(
    val id: String,
    val attempt: Int,
    val recipient: String,
    val body: String,
    val simSlot: Int?,
  )

  data class Report(
    val rowId: Long,
    val id: String,
    val attempt: Int,
    val status: String,
    val occurredAt: String,
    val errorCode: String?,
    val errorMessage: String?,
    val retryable: Boolean,
  )

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE messages (
        id TEXT NOT NULL,
        attempt INTEGER NOT NULL,
        recipient TEXT NOT NULL,
        body TEXT NOT NULL,
        sim_slot INTEGER,
        deadline INTEGER NOT NULL,
        state TEXT NOT NULL,
        parts INTEGER NOT NULL DEFAULT 0,
        sent_ok INTEGER NOT NULL DEFAULT 0,
        sent_fail INTEGER NOT NULL DEFAULT 0,
        sent_fail_retryable INTEGER NOT NULL DEFAULT 0,
        fail_code TEXT,
        delivered_ok INTEGER NOT NULL DEFAULT 0,
        delivered_fail INTEGER NOT NULL DEFAULT 0,
        received_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        report_status TEXT,
        report_at TEXT,
        report_code TEXT,
        report_message TEXT,
        report_retryable INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (id, attempt)
      )
      """.trimIndent()
    )
    db.execSQL("CREATE INDEX messages_state ON messages (state, received_at)")
    db.execSQL(
      """
      CREATE TABLE reports (
        row_id INTEGER PRIMARY KEY AUTOINCREMENT,
        id TEXT NOT NULL,
        attempt INTEGER NOT NULL,
        status TEXT NOT NULL,
        occurred_at TEXT NOT NULL,
        error_code TEXT,
        error_message TEXT,
        retryable INTEGER NOT NULL DEFAULT 0
      )
      """.trimIndent()
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

  private fun now() = System.currentTimeMillis()

  private inline fun <T> tx(block: SQLiteDatabase.() -> T): T {
    val db = writableDatabase
    db.beginTransaction()
    try {
      return db.block().also { db.setTransactionSuccessful() }
    } finally {
      db.endTransaction()
    }
  }

  /** Sporočilo s strežnika. */
  @Synchronized
  fun receive(message: Message, expiresInSeconds: Long) = tx<Unit> {
    val existing = rawQuery(
      "SELECT state FROM messages WHERE id = ? AND attempt = ?",
      arrayOf(message.id, message.attempt.toString()),
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    if (existing != null) {
      // Strežnik ni dobil poročila: ponovi zadnje (če ga še ni, bo prišlo samo)
      repeatReport(message.id, message.attempt)
      return@tx
    }

    // Starejši poskus istega sporočila, ki še ni bil poslan, ne sme več oditi
    update(
      "messages",
      ContentValues().apply { put("state", "skipped"); put("updated_at", now()) },
      "id = ? AND attempt < ? AND state = 'pending'",
      arrayOf(message.id, message.attempt.toString()),
    )

    insertOrThrow("messages", null, ContentValues().apply {
      put("id", message.id)
      put("attempt", message.attempt)
      put("recipient", message.recipient)
      put("body", message.body)
      if (message.simSlot != null) put("sim_slot", message.simSlot) else putNull("sim_slot")
      put("deadline", now() + expiresInSeconds * 1000)
      put("state", "pending")
      put("received_at", now())
      put("updated_at", now())
    })
  }

  private fun SQLiteDatabase.repeatReport(id: String, attempt: Int) {
    rawQuery(
      "SELECT report_status, report_at, report_code, report_message, report_retryable FROM messages WHERE id = ? AND attempt = ? AND report_status IS NOT NULL",
      arrayOf(id, attempt.toString()),
    ).use {
      if (it.moveToFirst()) {
        addReport(id, attempt, it.getString(0), it.getString(1), it.getStringOrNull(2), it.getStringOrNull(3), it.getInt(4) == 1)
      }
    }
  }

  private fun SQLiteDatabase.addReport(
    id: String,
    attempt: Int,
    status: String,
    occurredAt: String = Instant.now().toString(),
    errorCode: String? = null,
    errorMessage: String? = null,
    retryable: Boolean = false,
  ) {
    insertOrThrow("reports", null, ContentValues().apply {
      put("id", id)
      put("attempt", attempt)
      put("status", status)
      put("occurred_at", occurredAt)
      put("error_code", errorCode)
      put("error_message", errorMessage)
      put("retryable", if (retryable) 1 else 0)
    })
    update("messages", ContentValues().apply {
      put("report_status", status)
      put("report_at", occurredAt)
      put("report_code", errorCode)
      put("report_message", errorMessage)
      put("report_retryable", if (retryable) 1 else 0)
      put("updated_at", now())
    }, "id = ? AND attempt = ?", arrayOf(id, attempt.toString()))
  }

  /** Naslednje sporočilo za pošiljanje; potekla se sproti izločijo in sporočijo. */
  @Synchronized
  fun nextPending(): Message? = tx {
    rawQuery("SELECT id, attempt FROM messages WHERE state = 'pending' AND deadline <= ?", arrayOf(now().toString())).use {
      while (it.moveToNext()) {
        val id = it.getString(0)
        val attempt = it.getInt(1)
        setState(id, attempt, "skipped")
        addReport(id, attempt, "failed", errorCode = "expired", errorMessage = "Rok za pošiljanje je potekel.")
      }
    }
    rawQuery(
      "SELECT id, attempt, recipient, body, sim_slot FROM messages WHERE state = 'pending' ORDER BY received_at LIMIT 1",
      null,
    ).use {
      if (!it.moveToFirst()) null
      else Message(it.getString(0), it.getInt(1), it.getString(2), it.getString(3), if (it.isNull(4)) null else it.getInt(4))
    }
  }

  private fun SQLiteDatabase.setState(id: String, attempt: Int, state: String, extra: ContentValues.() -> Unit = {}) {
    update("messages", ContentValues().apply {
      put("state", state)
      put("updated_at", now())
      extra()
    }, "id = ? AND attempt = ?", arrayOf(id, attempt.toString()))
  }

  /** Tik pred klicem SmsManager: od tu naprej izid ob zrušitvi ni znan. */
  @Synchronized
  fun markSending(message: Message, parts: Int) = tx { setState(message.id, message.attempt, "sending") { put("parts", parts) } }

  @Synchronized
  fun markSubmitted(message: Message) = tx<Unit> {
    // Potrdilo SENT je lahko prišlo že med klicem
    update(
      "messages",
      ContentValues().apply { put("state", "submitted"); put("updated_at", now()) },
      "id = ? AND attempt = ? AND state = 'sending'",
      arrayOf(message.id, message.attempt.toString()),
    )
  }

  /** Sporočilo ni bilo oddano (napaka že pri klicu ali ni SIM kartice). */
  @Synchronized
  fun failNow(message: Message, code: String, text: String?, retryable: Boolean) = tx {
    setState(message.id, message.attempt, "failed") { put("fail_code", code) }
    addReport(message.id, message.attempt, "failed", errorCode = code, errorMessage = text, retryable = retryable)
  }

  /** Potrdilo SENT za en del. */
  @Synchronized
  fun partSent(id: String, attempt: Int, ok: Boolean, code: String?, retryable: Boolean) = tx<Unit> {
    val row = rawQuery(
      "SELECT state, parts, sent_ok, sent_fail, sent_fail_retryable, fail_code FROM messages WHERE id = ? AND attempt = ?",
      arrayOf(id, attempt.toString()),
    ).use { if (it.moveToFirst()) listOf(it.getString(0), it.getInt(1), it.getInt(2), it.getInt(3), it.getInt(4), it.getStringOrNull(5)) else null }
      ?: return@tx

    val state = row[0] as String
    if (state != "sending" && state != "submitted") return@tx

    val parts = row[1] as Int
    val sentOk = (row[2] as Int) + if (ok) 1 else 0
    val sentFail = (row[3] as Int) + if (ok) 0 else 1
    val failRetryable = (row[4] as Int) + if (!ok && retryable) 1 else 0
    val failCode = (row[5] as String?) ?: if (ok) null else code

    update("messages", ContentValues().apply {
      put("sent_ok", sentOk)
      put("sent_fail", sentFail)
      put("sent_fail_retryable", failRetryable)
      put("fail_code", failCode)
      put("updated_at", now())
    }, "id = ? AND attempt = ?", arrayOf(id, attempt.toString()))

    if (sentOk + sentFail < parts) return@tx

    when {
      sentFail == 0 -> {
        setState(id, attempt, "sent")
        addReport(id, attempt, "sent")
      }
      // Samo če noben del ni odšel in je razlog gotovo začasen (ni signala), je ponovni poskus varen
      sentOk == 0 && failRetryable == sentFail -> {
        setState(id, attempt, "failed")
        addReport(id, attempt, "failed", errorCode = failCode, errorMessage = describe(failCode), retryable = true)
      }
      else -> {
        setState(id, attempt, "failed")
        addReport(
          id, attempt, "failed",
          errorCode = if (sentOk > 0) "partial" else failCode,
          errorMessage = if (sentOk > 0) "Poslan je bil samo del sporočila ($sentOk od $parts)." else describe(failCode),
        )
      }
    }
  }

  /** Potrdilo o dostavi za en del (status iz PDU). */
  @Synchronized
  fun partDelivered(id: String, attempt: Int, ok: Boolean) = tx<Unit> {
    val row = rawQuery(
      "SELECT state, parts, delivered_ok, delivered_fail FROM messages WHERE id = ? AND attempt = ?",
      arrayOf(id, attempt.toString()),
    ).use { if (it.moveToFirst()) listOf(it.getString(0), it.getInt(1), it.getInt(2), it.getInt(3)) else null }
      ?: return@tx

    val state = row[0] as String
    // Potrdilo o dostavi lahko pride pred potrdilom SENT zadnjega dela; štejemo ga tudi takrat
    if (state !in setOf("sending", "submitted", "sent")) return@tx

    val parts = row[1] as Int
    val deliveredOk = (row[2] as Int) + if (ok) 1 else 0
    val deliveredFail = (row[3] as Int) + if (ok) 0 else 1

    update("messages", ContentValues().apply {
      put("delivered_ok", deliveredOk)
      put("delivered_fail", deliveredFail)
      put("updated_at", now())
    }, "id = ? AND attempt = ?", arrayOf(id, attempt.toString()))

    if (state != "sent" || deliveredOk + deliveredFail < parts) return@tx

    if (deliveredFail == 0) {
      setState(id, attempt, "delivered")
      addReport(id, attempt, "delivered")
    } else {
      setState(id, attempt, "failed")
      addReport(id, attempt, "failed", errorCode = "delivery_failed", errorMessage = "Omrežje je sporočilo, da dostava ni uspela.")
    }
  }

  /**
   * Ob zagonu storitve in redno: "sending" brez procesa, ki pošilja, ter "submitted" brez potrdila
   * predolgo. Izid ni znan, zato brez samodejnega ponovnega poskusa.
   */
  @Synchronized
  fun recover(includeSending: Boolean) = tx {
    val limit = now() - SUBMIT_TIMEOUT_MS
    val where = if (includeSending) "state = 'sending' OR (state = 'submitted' AND updated_at < ?)" else "state = 'submitted' AND updated_at < ?"
    rawQuery("SELECT id, attempt, sent_ok FROM messages WHERE $where", arrayOf(limit.toString())).use {
      while (it.moveToNext()) {
        val id = it.getString(0)
        val attempt = it.getInt(1)
        if (it.getInt(2) > 0) {
          setState(id, attempt, "sent")
          addReport(id, attempt, "sent")
        } else {
          setState(id, attempt, "failed") { put("fail_code", "unknown") }
          addReport(
            id, attempt, "failed",
            errorCode = "unknown",
            errorMessage = "Aplikacija je bila prekinjena med pošiljanjem. Sporočilo je morda odšlo.",
          )
        }
      }
    }
  }

  @Synchronized
  fun pendingReports(limit: Int = 100): List<Report> =
    readableDatabase.rawQuery(
      "SELECT row_id, id, attempt, status, occurred_at, error_code, error_message, retryable FROM reports ORDER BY row_id LIMIT $limit",
      null,
    ).use {
      buildList {
        while (it.moveToNext()) {
          add(Report(it.getLong(0), it.getString(1), it.getInt(2), it.getString(3), it.getString(4), it.getStringOrNull(5), it.getStringOrNull(6), it.getInt(7) == 1))
        }
      }
    }

  /** Strežnik je poročila do vključno maxRowId obdelal. */
  @Synchronized
  fun deleteReports(maxRowId: Long) {
    writableDatabase.delete("reports", "row_id <= ?", arrayOf(maxRowId.toString()))
  }

  @Synchronized
  fun queuedCount(): Int = count("state IN ('pending', 'sending', 'submitted')")

  @Synchronized
  fun sentSince(since: Long): Int = count("state IN ('sent', 'delivered') AND updated_at >= $since")

  private fun count(where: String): Int =
    readableDatabase.rawQuery("SELECT COUNT(*) FROM messages WHERE $where", null).use { it.moveToFirst(); it.getInt(0) }

  @Synchronized
  fun hasReports(): Boolean =
    readableDatabase.rawQuery("SELECT 1 FROM reports LIMIT 1", null).use { it.moveToFirst() }

  /** Zadnja sporočila za zaslon aplikacije. */
  @Synchronized
  fun recent(limit: Int): List<Map<String, Any?>> =
    readableDatabase.rawQuery(
      "SELECT id, attempt, recipient, body, state, fail_code, received_at, updated_at, parts FROM messages ORDER BY received_at DESC LIMIT $limit",
      null,
    ).use {
      buildList {
        while (it.moveToNext()) {
          add(mapOf(
            "id" to it.getString(0),
            "attempt" to it.getInt(1),
            "to" to it.getString(2),
            "body" to it.getString(3),
            "state" to it.getString(4),
            "errorCode" to it.getStringOrNull(5),
            "receivedAt" to it.getLong(6).toDouble(),
            "updatedAt" to it.getLong(7).toDouble(),
            "parts" to it.getInt(8),
          ))
        }
      }
    }

  /** Stara zgodovina (zaključena sporočila, starejša od 30 dni). */
  @Synchronized
  fun prune() {
    writableDatabase.delete(
      "messages",
      "state IN ('delivered', 'failed', 'skipped', 'sent') AND updated_at < ?",
      arrayOf((now() - 30L * 24 * 3600 * 1000).toString()),
    )
  }

  @Synchronized
  fun clear() = tx<Unit> {
    delete("messages", null, null)
    delete("reports", null, null)
  }

  private fun describe(code: String?): String? = when (code) {
    "radio_off" -> "Mobilno omrežje je izklopljeno (način letenja)."
    "no_service" -> "Ni signala mobilnega omrežja."
    "null_pdu" -> "Sporočila ni bilo mogoče sestaviti."
    "limit_exceeded" -> "Android je ustavil pošiljanje zaradi omejitve števila sporočil."
    "short_code_not_allowed", "short_code_never_allowed" -> "Pošiljanje na kratke številke ni dovoljeno."
    "generic_failure", null -> "Pošiljanje ni uspelo."
    else -> "Pošiljanje ni uspelo ($code)."
  }
}

private fun Cursor.getStringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)
