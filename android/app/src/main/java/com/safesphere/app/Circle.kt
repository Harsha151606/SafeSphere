package com.safesphere.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*

@Composable fun Contacts(vm:Dashboard,s:State) {
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var removing by remember { mutableStateOf<ContactResponse?>(null) }
    val existing=s.people.find { it.id==editing }
    removing?.let { c ->
        Confirm("Remove ${c.name}?","They will no longer receive new alerts.","Remove",{removing=null}) {
            removing=null
            vm.task("Contact removed") {
                vm.api.delete(c.id).runCall()
                vm.store.change { it.copy(people=it.people.filterNot { p -> p.id==c.id }) }
            }
        }
    }
    if(editing!=null) {
        var name by remember(editing) { mutableStateOf(existing?.name ?: "") }
        var phone by remember(editing) { mutableStateOf(existing?.phone ?: "+") }
        var priority by remember(editing) { mutableStateOf((existing?.priority ?: (s.people.size+1)).toString()) }
        var pair by remember { mutableStateOf("") }
        var unlink by remember { mutableStateOf(false) }
        androidx.activity.compose.BackHandler { editing=null }
        Page(if(existing==null) "Add contact" else "Edit contact",back={editing=null}) {
            Panel {
                Field("Name",name) { name=it }
                Field("Phone with country code",phone,KeyboardType.Phone) { phone=it.filterNot(Char::isWhitespace) }
                if(!Policy.valid(phone)) Note("Use + followed by 8–15 digits, including country code.")
                Field("Priority · 1 first",priority,KeyboardType.Number) { priority=it }
                Note("Ask the contact to generate a link code in their profile to receive alerts in the app. Without pairing, use SMS.")
                Field("Link code (optional)",pair) { pair=it }
                if(existing?.paired==true) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(unlink,{ unlink=it }); Text("Remove current link")
                    }
                    if(phone!=existing.phone) Note("Changing the number clears the link.",Gold)
                }
                Note("Save only people who have agreed to receive alerts.")
                Action("Save contact",!vm.busy && name.isNotBlank() && Policy.valid(phone) && priority.toIntOrNull() in 1..99) {
                    vm.task("Saved") {
                        val input=ContactInput(name.trim(),phone,priority.toInt(),pair.trim().ifBlank { null },unlink)
                        val saved=(if(existing==null) vm.api.add(input) else vm.api.edit(existing.id,input)).runCall()
                        vm.store.change { old -> old.copy(people=(old.people.filterNot { it.id==saved.id }+saved)
                            .sortedWith(compareBy({ it.priority },{ it.id }))) }
                        editing=null
                    }
                }
            }
        }
    } else Page("Trusted contacts","Lowest number goes first. Equal priorities follow the order added.") {
        Action("Add trusted contact",!vm.busy) { editing=0 }
        if (s.people.isEmpty()) Panel { Note("Add your first contact before relying on SOS.") }
        s.people.forEach { c ->
            Panel {
                Tag("Priority ${c.priority} · "+if(c.paired) "App linked" else "SMS only")
                Heading(c.name); Note(c.phone)
                Row {
                    TextButton(onClick={editing=c.id}) { Text("Edit") }
                    TextButton(onClick={removing=c}) { Text("Delete",color=Coral) }
                }
            }
        }
        OutlinedButton(onClick={vm.refresh()}) { Text("Refresh contacts") }
    }
}
@Composable fun TimerPage(vm:Dashboard,s:State,go:(String)->Unit) {
    var minutes by rememberSaveable { mutableStateOf("15") }
    var grace by rememberSaveable { mutableStateOf("0") }
    val reminders=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
        vm.message=if(it) "Reminders enabled" else "Reminders are off"
    }
    val timer=s.timer
    Page("Safety timer","If you miss your check-in, SafeSphere starts an SOS.") {
        if(timer==null) {
            Panel {
                Heading("Check in after")
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    listOf(5,15,30,60).forEach { m ->
                        FilterChip(minutes==m.toString(),{minutes=m.toString()},{ Text("${m}m") })
                    }
                }
                Field("Minutes · 1 to 1440",minutes,KeyboardType.Number) { minutes=it }
                Field("Grace period · 0 to 900 seconds",grace,KeyboardType.Number) { grace=it }
                if(android.os.Build.VERSION.SDK_INT>=33 && !vm.app.granted(android.Manifest.permission.POST_NOTIFICATIONS))
                    TextButton(onClick={reminders.launch(android.Manifest.permission.POST_NOTIFICATIONS)}) { Text("Allow check-in reminders") }
                Note(if(vm.online) "When confirmed, the server also monitors your countdown."
                    else "Offline. Device scheduling may be delayed by Android.",Gold)
                if (s.people.isEmpty()) TextButton(onClick={go("Contacts")}) { Text("Add a trusted contact first") }
                else Action("Start safety timer",minutes.toIntOrNull() in 1..1440 && grace.toIntOrNull() in 0..900 && !vm.busy) {
                    vm.task { vm.app.arm(minutes.toInt(),grace.toInt()) }
                }
            }
            s.events.firstOrNull { it.kind=="TIMER" && it.active }?.let { Panel(Peach) {
                Line(Icons.Rounded.Warning,"Check-in missed","Open History to review or stop the alert") { go("History") }
            } }
        } else Panel {
            Tag(timer.sync)
            if(timer.graceSeconds>0) Note(if(vm.now>=timer.dueAt) "Grace period · check in now" else "Grace · ${timer.graceSeconds} seconds",Gold)
            Text(remaining(if(vm.now>=timer.dueAt) timer.deadline else timer.dueAt,vm.now),fontSize=42.sp,fontWeight=FontWeight.Bold,lineHeight=50.sp)
            Note("Due "+stamp(timer.dueAt))
            if(timer.close!=null) Note("Check-in queued. The server may still alert contacts. Reconnect to confirm.",Coral)
            else if(timer.sync!="ON SERVER") Note("No confirmed server timer. Android may delay background work.",Gold)
            Action(if(timer.close!=null) "Retry check-in" else "I'm safe",!vm.busy) {
                vm.task("Check-in complete") { vm.app.cancel("SAFE") }
            }
            OutlinedButton(enabled=!vm.busy,onClick={vm.task("Timer cancelled") { vm.app.cancel("CANCELLED"); minutes="15" }}) {
                Text("Cancel and reset")
            }
        }
        Panel {
            Heading("Who gets notified")
            Note(s.people.joinToString(" → ") { it.name }.ifBlank { "No saved contacts" })
            Note("Escalation interval · ${s.interval} seconds")
            if(!s.autoSms && s.people.any { !it.paired }) Note("SMS-only contacts require manual sending on this phone.",Gold)
        }
    }
}
@Composable fun Inbox(vm:Dashboard,s:State,back:()->Unit) {
    var input by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.refresh() }
    Page("Inbox","Acknowledge only if you can respond. This stops escalation.",back) {
        s.inbox.forEach { i ->
            Panel(Peach) {
                Heading(i.sender+" needs help")
                Note(stamp(i.alert.occurredAt))
                Note(i.location?.label() ?: "Location unavailable")
                Action("I can help",!vm.busy) {
                    vm.task("Acknowledgement recorded") { vm.api.ack(i.alert.id).runCall(); vm.app.refresh() }
                }
            }
        }
        if(s.inbox.isEmpty()) Panel { Note("No pending requests in your inbox") }
        OutlinedButton(onClick={vm.refresh()}) { Text("Refresh inbox") }
        Panel {
            Heading("Received a text?")
            Field("SMS code",input) { input=it }
            Action("Acknowledge by code",!vm.busy && input.isNotBlank()) { vm.acknowledge(input) }
            Note("If the sender is offline, try again after their phone reconnects.")
        }
    }
}
