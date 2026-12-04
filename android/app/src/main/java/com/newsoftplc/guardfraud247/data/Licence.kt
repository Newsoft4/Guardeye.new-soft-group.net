package com.newsoftplc.guardfraud247.data

import com.newsoftplc.guardfraud247.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Redeems a code with Newsoft's server. Two kinds exist:
 *  - GFD-… access codes bought by the owner (POST /v1/redeem);
 *  - GFJ-… join codes an organisation gives its employees from the Members page of its portal (POST /v1/join).
 * The request carries only the code. No account, no phone number, no device identifier.
 */
object Licence {
    private val base = BuildConfig.LIST_URL.substringBefore("/v1/")

    sealed class Result {
        data class Ok(val organisation: String?, val expires: String) : Result()
        data class Refused(val reason: String) : Result()
    }

    fun redeem(code: String): Result {
        val clean = code.trim().uppercase()
        val path = if (clean.startsWith("GFJ")) "/v1/join" else "/v1/redeem"
        return try {
            val c = URL(base + path).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 15_000; c.readTimeout = 15_000
            c.setRequestProperty("Content-Type", "application/json")
            c.doOutput = true
            c.outputStream.use { it.write(JSONObject().put("code", clean).toString().toByteArray()) }
            val body = (if (c.responseCode < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: "{}"
            val o = JSONObject(body)
            if (c.responseCode == 200 && o.optBoolean("ok")) {
                val expires = o.optString("expires")
                Prefs.licenceOrganisation = o.optString("organisation", null)
                Prefs.licenceExpires = expires
                Result.Ok(Prefs.licenceOrganisation, expires)
            } else {
                Result.Refused(o.optString("error", "server_${c.responseCode}"))
            }
        } catch (e: Exception) {
            Result.Refused("network")
        }
    }
}
