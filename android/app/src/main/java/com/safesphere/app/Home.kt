package com.safesphere.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.util.Locale
import kotlinx.coroutines.launch

fun remaining(due:Long,now:Long):String {
    val s=((due-now+999)/1000).coerceAtLeast(0)
    return String.format(Locale.US,"%02d:%02d:%02d",s/3600,s/60%60,s%60)
}
@Composable fun Home(vm:Dashboard,s:State,profile:Profile,go:(String)->Unit,show:(String)->Unit) {
    Page {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Brand()
            Spacer(Modifier.weight(1f))
            IconButton(onClick={go("Inbox")}) {
                BadgedBox(badge={if (s.inbox.isNotEmpty()) Badge { Text("${s.inbox.size}") }}) {
                    Icon(Icons.Rounded.Notifications,"Inbox")
                }
            }
            FilledTonalIconButton(onClick={go("Profile")},modifier=Modifier.semantics { contentDescription="Profile" }) {
                Text(profile.name.take(1).uppercase(),fontWeight=FontWeight.Bold)
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            Tag(if(vm.online) "Network connected" else "Offline",if(vm.online) Pine else Gold,if(vm.online) Mint else Color(0xffffefd0))
            Row(verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Rounded.BatteryStd,null,modifier=Modifier.size(18.dp),tint=Muted)
                Note(if (vm.battery in 0..100) "${vm.battery}%" else "Unknown")
            }
        }
        if (s.inbox.isNotEmpty()) Panel(Peach) { Line(Icons.Rounded.Notifications,"Help requested","Review your inbox") { go("Inbox") } }
        s.timer?.let { t -> Panel(Mint) { Line(Icons.Rounded.Timer,"Safety timer · "+remaining(t.dueAt,vm.now),
            if(t.close!=null) "Waiting for server to confirm stop" else "Tap to check in") { go("Timer") } } }
        s.events.firstOrNull { it.active || it.closing }?.let { Panel(Peach) { EventRow(Summary(it.id,it.kind,it.state,it.time),show) } }
        Column(Modifier.fillMaxWidth().padding(vertical=3.dp),horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(210.dp).background(Color(0xfffce5e6),CircleShape),contentAlignment=Alignment.Center) {
                Box(Modifier.size(184.dp).border(1.dp,Color(0xfff4acb2),CircleShape),contentAlignment=Alignment.Center) {
                    Surface(onClick={vm.sos(show)},shape=CircleShape,color=Coral,shadowElevation=6.dp,
                        modifier=Modifier.size(162.dp).semantics { contentDescription="Activate emergency SOS" }) {
                        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.Center) {
                            Text("SOS",color=Color.White,fontSize=41.sp,fontWeight=FontWeight.ExtraBold,lineHeight=46.sp)
                            Text("Tap to alert",color=Color.White,fontSize=14.sp)
                        }
                    }
                }
            }
            if (s.people.isEmpty()) {
                TextButton(onClick={go("Contacts")}) { Text("Add a contact to receive your SOS",color=Coral) }
            } else Note("Starts immediately with ${s.people.first().name}")
            if (s.people.firstOrNull()?.paired==false && !s.autoSms) Note("Manual SMS required for your first contact",Gold)
        }
        Panel {
            Line(Icons.Rounded.MyLocation,"Current location",
                if (!s.shareLocation) "Sharing off · manage in Settings"
                else vm.point?.let { it.label()+" · "+stamp(it.capturedAt) } ?: "Tap to refresh") {
                go("Location")
            }
            HorizontalDivider(color=Mist,thickness=2.dp)
            Line(Icons.Rounded.Groups,"Trusted contacts · ${s.people.size}",
                s.people.take(3).joinToString(", ") { it.name }.ifBlank { "Set your emergency circle" }) { go("Contacts") }
        }
        Panel {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                Heading("Recent activity")
                TextButton(onClick={go("History")}) { Text("View all") }
            }
            val recent=s.summaries().take(2)
            if(recent.isEmpty()) Note("No emergency alerts yet")
            recent.forEach { EventRow(it,show) }
        }
        Note("SafeSphere contacts people you choose. Call local emergency services directly if you need immediate help.")
    }
}
@Composable fun History(vm:Dashboard,s:State,show:(String)->Unit) {
    Page("Emergency history","Your device queue and server records") {
        OutlinedButton(onClick={vm.refresh()}) { Text("Refresh history") }
        if (s.summaries().isEmpty()) Panel { Note("No alerts to show") }
        s.summaries().forEach { a -> Panel { EventRow(a,show) } }
    }
}
@Composable fun AlertPage(vm:Dashboard,s:State,id:String,back:()->Unit) {
    val e=s.events.find { it.id==id }
    val d=e?.detail ?: vm.detail?.takeIf { it.alert.id==id }
    val a=d?.alert ?: s.past.find { it.id==id }
    val status=e?.state ?: a?.state ?: "LOADING"
    val active=e?.active ?: (status=="SUBMITTED")
    val context=androidx.compose.ui.platform.LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    if (confirm) Confirm("Mark yourself safe?","This stops further escalation once the server confirms. Messages already sent cannot be recalled.",
        "I'm safe",{ confirm=false }) {
        confirm=false
        vm.task("Alert closed") {
            vm.app.resolve(id)
            vm.detail=if (e!=null) vm.store.event(id)?.detail else vm.api.alert(id).runCall()
            vm.app.refresh()
        }
    }
    Page(if(e?.kind=="TIMER" || a?.kind=="TIMER") "Missed check-in" else "SOS alert",back=back) {
        Panel(if(active) Peach else Mint) {
            Heading(status.nice())
            Note(when(status) {
                "PENDING" -> "Saved on this phone. Server receipt is unconfirmed."
                "FAILED" -> "Server submission failed. Check the error and retry."
                "SUBMITTED" -> "Received by the server. Contact acknowledgement is still pending."
                "ACKNOWLEDGED" -> "A contact acknowledged this alert. Escalation has stopped."
                "RESOLVED" -> "Marked safe. Escalation stopped."
                "RESOLUTION PENDING" -> "Local sends paused. The server may still escalate until it receives your check-in."
                else -> "Details unavailable. Refresh when online."
            },Ink)
            (e?.time ?: a?.occurredAt)?.let { Note(stamp(it)) }
            Note("ID · $id")
            Note((d?.location ?: e?.point)?.let { "Location · "+it.label() } ?: "Location unavailable")
            d?.acknowledgements?.forEach { receipt ->
                val who=s.people.firstOrNull { it.id==receipt.contactId }?.name ?: "Contact #${receipt.contactId}"
                Note("$who acknowledged · ${receipt.source.nice()} · "+stamp(receipt.acknowledgedAt),Ink)
            }
            d?.nextAt?.let { Note("Next escalation · "+stamp(it)) }
            e?.error?.let { Note(it,Coral) }
            if (active || status=="ACKNOWLEDGED") Action("I'm safe · stop escalation",!vm.busy) { confirm=true }
            OutlinedButton(onClick={ if(e!=null) { vm.app.schedule(); vm.app.scope.launch { vm.app.pump() } } else vm.inspect(id) }) {
                Text("Refresh / retry")
            }
        }
        if(active && s.people.isEmpty()) Note("No contacts available. Add a contact and start a new alert, or reach help directly.",Coral)
        if(active && e!=null) {
            Panel {
                Heading("Text a contact")
                Note(SmsAlertSender.blocked(vm.app,s.autoSms) ?: "Automatic fallback enabled")
                Note("Opens your SMS app. Review and send there. Acknowledgement codes work after server sync.")
                s.people.forEach { c ->
                    OutlinedButton(onClick={ vm.compose(context,e,c) }) { Text("Open SMS to ${c.name}") }
                }
            }
        }
        Panel {
            Heading("Communication attempts")
            if(e!=null) {
                val flow=remember(id) { vm.store.queue.attempts(vm.store.owner ?: -1L,id) }
                val entries by flow.collectAsState(emptyList())
                entries.distinctBy { it.channel }.forEach { Note("${it.channel} · ${it.state.nice()}",Ink) }
                if(e.active && e.retryAt!=null) Note("Retry ${e.retries} · estimated "+stamp(e.retryAt),Gold)
            }
            if (d?.attempts.isNullOrEmpty() && e?.texts.isNullOrEmpty()) Note("No reports yet")
            d?.attempts?.forEach { Note("${it.name} · ${it.channel} · ${it.status.nice()}",Ink) }
            e?.texts?.filter { !it.synced }?.forEach {
                Note("SMS #${it.contactId} · ${it.state.nice()} · on device")
            }
            Note("Accepted means submitted to Android or Firebase. Only a positive carrier report confirms SMS delivery.")
        }
        Panel {
            Heading("Timeline")
            (d?.history.orEmpty()+e?.log.orEmpty()).sortedByDescending { it.createdAt }.forEach { Note(stamp(it.createdAt)+" · "+it.entry) }
        }
    }
}
