package com.safesphere.app

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.telephony.*
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

fun Context.granted(permission: String) = ContextCompat.checkSelfPermission(this,permission) == PackageManager.PERMISSION_GRANTED

/** The original helper now tracks each recipient, including asynchronous radio errors. */
object SmsAlertSender {
    @Suppress("DEPRECATION")
    private fun manager(ctx: Context): SmsManager? = if (Build.VERSION.SDK_INT >= 31)
        ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()

    @Suppress("DEPRECATION")
    fun blocked(ctx: Context, enabled: Boolean): String? {
        val hardware = ctx.packageManager.hasSystemFeature(if (Build.VERSION.SDK_INT >= 33)
            PackageManager.FEATURE_TELEPHONY_MESSAGING else PackageManager.FEATURE_TELEPHONY)
        val sim = runCatching {
            val phone = ctx.getSystemService(TelephonyManager::class.java)
            phone?.isSmsCapable == true && phone.simState == TelephonyManager.SIM_STATE_READY && manager(ctx) != null
        }.getOrDefault(false)
        return Policy.sms(BuildConfig.DIRECT_SMS && enabled, ctx.granted(Manifest.permission.SEND_SMS), hardware, sim)
    }

    // Android Emulator routes simulated SMS by console port (5554–5584).
    // Keep stored/API numbers in international format and never rewrite physical-device destinations.
    private fun emulatorDestination(phone: String): String {
        if (!BuildConfig.DEBUG || Build.HARDWARE !in listOf("ranchu", "goldfish")) return phone
        val port = phone.removePrefix("+1555521").toIntOrNull() ?: return phone
        return if (phone.startsWith("+1555521") && port in 5554..5584 && port % 2 == 0) port.toString() else phone
    }

    private fun callback(app: Sphere, id: String, code: String, kind: String): PendingIntent {
        val intent = Intent(app,SmsReport::class.java).apply {
            action = kind
            data = "safesphere://report/${app.store.owner}/$id/${TextAttempt(0,code).hash()}/$kind".toUri()
            putExtra("attemptCode",code)
        }
        // Explicit non-exported receiver. Only the delivery callback needs telephony's fill-in PDU.
        val flag = if (kind=="sent") PendingIntent.FLAG_IMMUTABLE
            else if (Build.VERSION.SDK_INT>=31) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(app,0,intent,flag or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    @android.annotation.SuppressLint("MissingPermission")
    fun send(app: Sphere, e: Event, contact: ContactResponse, attempt: TextAttempt) {
        val user = app.store.owner ?: return
        fun record(state: String, error: String? = null) = app.store.report(user,e.id,attempt.code,state,error)
        val reason = blocked(app,app.store.state.value.autoSms)
        if (reason!=null) { record("FAILED",reason); return }
        record("ATTEMPTED")
        try {
            val sms = manager(app) ?: error("Unavailable")
            val body = e.message(attempt.code)
            require(Policy.valid(contact.phone) && sms.divideMessage(body).size == 1)
            val destination = emulatorDestination(contact.phone)
            sms.sendTextMessage(destination,null,body,callback(app,e.id,attempt.code,"sent"),
                callback(app,e.id,attempt.code,"delivery"))
            record("ACCEPTED")
        } catch (x: Exception) {
            record("FAILED",when (x) {
                is SecurityException -> "Permission denied"
                is IllegalArgumentException -> "Invalid number or message length"
                else -> "SMS unavailable. Check your default SIM."
            })
        }
    }
}

class SmsReport : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val parts = intent.data?.pathSegments ?: return
        if (parts.size != 4) return
        val user = parts[0].toLongOrNull() ?: return
        val code = intent.getStringExtra("attemptCode") ?: return
        if (TextAttempt(0,code).hash()!=parts[2]) return
        val result = resultCode
        val app = context.applicationContext as Sphere
        val pending = goAsync()
        app.scope.launch {
            try {
                var reason: String? = null
                val state = if (parts[3]=="sent") {
                    if (result==Activity.RESULT_OK) "SENT" else {
                        reason = when(result) {
                            SmsManager.RESULT_ERROR_RADIO_OFF -> "Radio off"
                            SmsManager.RESULT_ERROR_NO_SERVICE -> "No cellular service"
                            SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "SMS limit reached"
                            else -> "Android send error $result"
                        }
                        "FAILED"
                    }
                } else {
                    val status = runCatching {
                        val pdu = intent.getByteArrayExtra("pdu") ?: return@runCatching null
                        val format = intent.getStringExtra("format") ?: "3gpp"
                        if (format!="3gpp") null else SmsMessage.createFromPdu(pdu,format)?.takeIf { it.isStatusReportMessage }?.status
                    }.getOrNull()
                    when {
                        result != Activity.RESULT_OK -> "REPORT_UNKNOWN"
                        status == 0 -> "DELIVERED"
                        status != null && status in 64..127 -> { reason="Network delivery failed"; "FAILED" }
                        else -> "REPORT_UNKNOWN"
                    }
                }
                app.store.report(user,parts[1],code,state,reason)
                app.schedule()
            } finally { pending.finish() }
        }
    }
}
