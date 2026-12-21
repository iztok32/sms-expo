package expo.modules.smsgateway

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/** Klici API naprave na strežniku Moj SMS (opis: docs/api.md v projektu sms-gateway). */
class Api(private val baseUrl: String, private val token: String?, private val userAgent: String) {

  class Response(val code: Int, val body: JSONObject?)

  fun sync(payload: JSONObject): Response = request("POST", "/api/device/v1/sync", payload)

  fun unpair(): Response = request("DELETE", "/api/device/v1/pair", null)

  @Throws(IOException::class)
  private fun request(method: String, path: String, payload: JSONObject?): Response {
    val connection = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
    try {
      connection.requestMethod = method
      connection.connectTimeout = 15_000
      connection.readTimeout = 30_000
      connection.instanceFollowRedirects = false
      connection.setRequestProperty("Accept", "application/json")
      connection.setRequestProperty("User-Agent", userAgent)
      token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }

      if (payload != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
      }

      val code = connection.responseCode
      val stream = if (code >= 400) connection.errorStream else connection.inputStream
      val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
      val body = runCatching { JSONObject(text) }.getOrNull()

      return Response(code, body)
    } finally {
      connection.disconnect()
    }
  }
}
