package com.safesphere.app

import android.Manifest
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable fun CodeDialog(vm:Dashboard) {
    AlertDialog(onDismissRequest={},title={ Heading("Private code") },text={
        Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Note(vm.codeLabel)
            SelectionContainer { Text(vm.code) }
            Note("Long press to select and copy.")
        }
    },confirmButton={ TextButton(onClick={ vm.code="" }) { Text("I've saved it") } })
}
@Composable fun Auth(vm:Dashboard,profile:Profile?) {
    var mode by rememberSaveable { mutableStateOf("Login") }
    var email by rememberSaveable { mutableStateOf(profile?.email ?: "") }
    var password by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    Page {
        Spacer(Modifier.height(20.dp))
        Brand()
        Panel {
            Heading(when(mode) {
                "Login" -> if (profile==null) "Welcome back" else "Sign back in to sync"
                "Register" -> "Create your account"
                "Reset" -> "Reset password"
                else -> "Acknowledge an SOS"
            })
            if (mode=="Acknowledge") {
                Note("Use the code from a SafeSphere SMS only if you can respond. This stops escalation. Contact the sender directly.")
                Field("SMS code",code) { code=it }
                Action("I can help",code.isNotBlank() && !vm.busy) { vm.acknowledge(code) }
            } else {
                if (mode=="Register") Field("Full name",name) { name=it }
                Field("Email",email,KeyboardType.Email) { email=it }
                if (mode=="Reset") Field("Recovery key",code,hidden=true) { code=it }
                Field(if(mode=="Reset") "New password" else "Password",password,KeyboardType.Password,true) { password=it }
                if (mode!="Login") Note("Use 10 or more characters, up to 72 UTF-8 bytes.")
                Action(when(mode) { "Login" -> "Sign in"; "Reset" -> "Change password"; else -> "Create account" },
                    !vm.busy && email.contains("@") && password.isNotBlank() && (mode=="Login" || password.length>=10)
                    && (mode!="Register" || name.isNotBlank()) && (mode!="Reset" || code.isNotBlank())) {
                    vm.auth(mode,email,password,name,code)
                }
            }
            if (mode=="Login") {
                if (profile==null) TextButton(onClick={mode="Register"}) { Text("Create a new account") }
                TextButton(onClick={mode="Reset"}) { Text("Forgot password?") }
                TextButton(onClick={mode="Acknowledge"}) { Text("Acknowledge an SOS by code") }
                if (profile!=null) TextButton(onClick={vm.signIn=false}) { Text("Return to offline dashboard") }
            } else TextButton(onClick={ mode="Login"; password=""; code="" }) { Text("Back to sign in") }
        }
        Note("Keep trusted contacts within reach. SafeSphere does not dispatch emergency services.")
    }
}
@Composable fun ProfilePage(vm:Dashboard,profile:Profile,back:()->Unit) {
    var name by remember(profile.name) { mutableStateOf(profile.name) }
    var confirm by remember { mutableStateOf(false) }
    if (confirm) Confirm("Sign out?","Automatic retries and notifications pause while signed out. Your encrypted history stays on this phone.",
        "Sign out",{confirm=false}) { confirm=false; vm.logout() }
    Page("Your profile",back=back) {
        Panel {
            Note(profile.email)
            Field("Display name",name) { name=it }
            Action("Save changes",!vm.busy && name.isNotBlank() && name!=profile.name) {
                vm.task("Profile updated") {
                    val next=vm.api.rename(mapOf("name" to name.trim())).runCall()
                    vm.store.login(vm.store.session.value?.copy(profile=next))
                }
            }
        }
        Panel {
            Heading("Receive alerts from someone")
            Note("Give them a one-time link code to enter when saving you as a contact. Their alerts will appear in your inbox.")
            Action("Generate link code",!vm.busy) { vm.pair() }
        }
        OutlinedButton(onClick={confirm=true}) { Text("Sign out") }
    }
}
@Composable fun Settings(vm:Dashboard,s:State,go:(String)->Unit,permission:(Array<String>)->Unit) {
    var seconds by remember(s.interval) { mutableStateOf(s.interval.toString()) }
    Page("Settings") {
        Panel {
            Line(Icons.Rounded.MyLocation,"Location sharing","GPS status and accuracy") { go("Location") }
            Line(Icons.Rounded.Settings,"Connection checks","Bluetooth relay and permissions") { go("Diagnostics") }
            Line(Icons.Rounded.AccountCircle,"Your profile","Name, link code and sign out") { go("Profile") }
            Line(Icons.Rounded.Inbox,"Inbox","Review alerts or enter an SMS code") { go("Inbox") }
        }
        Panel {
            Heading("Escalation interval")
            Note("If no one acknowledges, the next priority is contacted after this delay. Applies to new alerts.")
            Field("Seconds · 30 to 3600",seconds,KeyboardType.Number) { seconds=it }
            Action("Save interval",seconds.toIntOrNull() in 30..3600 && !vm.busy) {
                vm.task("Interval saved") {
                    val rule=vm.api.changeRule(Rule(seconds.toInt())).runCall()
                    vm.store.change { it.copy(interval=rule.seconds) }
                }
            }
        }
        Panel {
            Heading("Location sharing")
            Note("Shares your location at activation and updates it while an alert is active and the app is open.")
            Action(if(s.shareLocation) "Stop sharing" else "Allow location") {
                if(s.shareLocation) { vm.sharing(false); vm.point=null }
                else permission(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION))
            }
        }
        Panel {
            Heading("Cellular fallback")
            Note(SmsAlertSender.blocked(vm.app,s.autoSms) ?: "Enabled for future and pending alerts")
            if(BuildConfig.DIRECT_SMS) {
                Note("With consent, sends your SOS and available location via your SIM if the server or push route is unavailable. SMS charges may apply. Offline escalation cannot check remote acknowledgements.")
                Action(if(s.autoSms) "Disable automatic SMS" else "Enable automatic SMS") {
                    if(s.autoSms) vm.preference { it.copy(autoSms=false) }
                    else permission(arrayOf(Manifest.permission.SEND_SMS))
                }
            } else Note("Open an alert to send through your SMS app. This build cannot send automatically.")
        }
        Panel {
            Heading("Push notifications")
            Note(when { !vm.app.firebase -> "Firebase is not configured. Linked contacts can still check the inbox."
                s.push -> "Registered on this phone"
                else -> "Register this device to receive an alert when someone needs help." })
            if (vm.app.firebase) Action(if(s.push) "Disable notifications" else "Enable notifications",!vm.busy) {
                if (s.push) vm.task("Notifications disabled") {
                    vm.api.removeDevice().runCall()
                    com.google.firebase.messaging.FirebaseMessaging.getInstance().isAutoInitEnabled=false
                    vm.store.change { it.copy(push=false) }
                } else if (Build.VERSION.SDK_INT>=33) permission(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                else vm.task("Notifications enabled") { vm.app.registerPush() }
            }
        }
        Note("Enable nearby relay in Connection checks. Both devices must keep SafeSphere open for Bluetooth transfer.")
    }
}
