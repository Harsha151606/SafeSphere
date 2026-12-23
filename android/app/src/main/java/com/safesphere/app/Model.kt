package com.safesphere.app

import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class TextAttempt(
    val contactId: Long, val code: String = UUID.randomUUID().toString().replace("-", ""),
    val state: String = "CREATED", val synced: Boolean = false, val time: Long = System.currentTimeMillis(),
    val failure: String? = null
) {
    fun hash() = MessageDigest.getInstance("SHA-256").digest(code.toByteArray()).joinToString("") { "%02x".format(it) }
    fun advance(status: String, reason: String? = null): TextAttempt {
        val order = listOf("CREATED","ATTEMPTED","COMPOSER_OPENED","ACCEPTED","SENT","REPORT_UNKNOWN","FAILED","DELIVERED")
        return if (order.indexOf(status) <= order.indexOf(state)) this
        else copy(state = status, synced = false, time = System.currentTimeMillis(), failure = reason)
    }
}
data class Event(
    val id: String = UUID.randomUUID().toString(), val kind: String = "SOS",
    val time: Long = System.currentTimeMillis(), val point: Point? = null,
    val detail: Detail? = null, val texts: List<TextAttempt> = emptyList(),
    val log: List<Entry> = listOf(Entry("Saved on this phone")), val error: String? = null,
    val failed: Boolean = false, val stopped: Boolean = false, val closing: Boolean = false,
    val targets: List<ContactResponse> = emptyList(), val interval: Int = 120, val retries: Int = 0, val retryAt: Long? = null
) {
    val state get() = when {
        stopped -> "RESOLVED"
        closing -> "RESOLUTION PENDING"
        detail != null -> detail.alert.state
        failed -> "FAILED"
        else -> "PENDING"
    }
    val active get() = state in listOf("SUBMITTED","PENDING","FAILED")
    fun note(message: String) = if (log.lastOrNull()?.entry == message) this else copy(log = (log + Entry(message)).takeLast(80))
    fun text(change: TextAttempt) = copy(texts = texts.filterNot { it.code == change.code } + change)
        .note("SMS #${change.contactId} · ${change.state}" + (change.failure?.let { " · $it" } ?: ""))
    fun eligible(now: Long, reachedApi: Boolean): List<ContactResponse> {
        if (!active) return emptyList()
        val due = ((now-time).coerceAtLeast(0) / (interval*1000L) + 1).coerceAtMost(targets.size.toLong()).toInt()
        return targets.filterIndexed { index, c ->
            val routes = detail?.attempts.orEmpty().filter { it.contactId == c.id }
            val pushed = routes.any { it.channel=="FCM" && it.status in listOf("PROVIDER_ACCEPTED","QUEUED","RETRYING") }
            val prior = texts.lastOrNull { it.contactId == c.id }
            val unsent = prior == null || prior.state=="CREATED" ||
                (prior.state=="FAILED" && now-prior.time>=60000 && texts.count { it.contactId==c.id }<3)
            unsent && !pushed && if (reachedApi) routes.isNotEmpty() else index<due
        }
    }
    fun message(code: String): String {
        val location = point?.let { String.format(Locale.US,"https://maps.google.com/?q=%.5f,%.5f",it.latitude,it.longitude) }
            ?: "Location unavailable"
        return "SafeSphere SOS. I need help. Call me. $location\nAcknowledge in SafeSphere: $code"
    }
}
data class LocalTimer(val id: String, val dueAt: Long, val sync: String, val close: String? = null, val graceSeconds: Int = 0) {
    val deadline get() = dueAt+graceSeconds*1000L
}
data class State(
    val people: List<ContactResponse> = emptyList(), val interval: Int = 120,
    val events: List<Event> = emptyList(), val timer: LocalTimer? = null,
    val past: List<Summary> = emptyList(), val inbox: List<Incoming> = emptyList(),
    val autoSms: Boolean = false, val shareLocation: Boolean = false, val push: Boolean = false, val relay: RelayKeys? = null
) {
    fun put(e: Event) = copy(events = (events.filterNot { it.id == e.id } + e).sortedByDescending { it.time })
    fun summaries() = (events.map { Summary(it.id,it.kind,it.state,it.time) } + past)
        .distinctBy { it.id }.sortedByDescending { it.occurredAt }
}
object Policy {
    fun location(consent: Boolean, fine: Boolean, coarse: Boolean) = consent && (fine || coarse)
    fun sms(enabled: Boolean, permission: Boolean, hardware: Boolean, sim: Boolean) = when {
        !enabled -> "Automatic SMS off"
        !permission -> "SMS permission missing"
        !hardware -> "No SMS hardware"
        !sim -> "No ready SIM or SMS service"
        else -> null
    }
    fun valid(number: String) = number.matches(Regex("\\+[1-9][0-9]{7,14}"))
}
