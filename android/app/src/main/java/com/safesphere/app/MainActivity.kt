package com.safesphere.app

import android.Manifest
import android.app.Application
import android.content.*
import android.net.Uri
import android.os.*
import android.view.WindowManager
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

class MainActivity : ComponentActivity() {
    private val vm by viewModels<Dashboard>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent { SafeTheme { App(vm) } }
    }
    override fun onResume() {
        super.onResume()
        vm.refresh()
    }
}

class Dashboard(application: Application) : AndroidViewModel(application) {
    val app=application as Sphere
    val store=app.store
    val api=app.api
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var code by mutableStateOf("")
    var codeLabel by mutableStateOf("")
    var detail by mutableStateOf<Detail?>(null)
    var point by mutableStateOf<Point?>(null)
    var online by mutableStateOf(app.online())
    var battery by mutableIntStateOf(app.battery())
    var now by mutableLongStateOf(System.currentTimeMillis())
    var signIn by mutableStateOf(false)
    private fun reveal(title: String, value: String) { codeLabel=title; code=value }
    fun task(done: String = "", block: suspend () -> Unit) {
        if (busy) { message="Please wait for the previous change"; return }
        busy=true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { app.serial.withLock { block() } }
                if (done.isNotEmpty()) message=done
            } catch (x: Exception) {
                message=problem(x)
                if (x is ApiError && x.status==401 && store.owner!=null) signIn=true
            } finally { busy=false }
        }
    }
    fun refresh() {
        if (store.owner==null || busy) return
        app.schedule()
        if (app.online()) task { app.refresh() }
    }
    fun gps() {
        viewModelScope.launch {
            point=app.position()
            if (point==null) message="No location fix. Check permission and location services."
        }
    }
    fun auth(mode: String,email: String,password: String,name: String,reset: String) = task {
        val form=mapOf("email" to email.trim(),"password" to password)
        if (mode=="Reset") {
            val recovery=api.reset(form+("code" to reset.trim())).runCall()
            reveal("Password changed. Save your new recovery key before signing in.",recovery.code)
        } else {
            val t=if (mode=="Register") api.register(form+("name" to name.trim())).runCall() else api.login(form).runCall()
            if (store.owner!=null && store.owner!=t.profile.id) error("Sign back into the same account")
            store.login(t)
            signIn=false
            t.recovery?.let { reveal("Save this recovery key privately. It is shown once and is required for password reset.",it) }
            app.schedule()
            app.refresh()
        }
    }
    fun logout()=task {
        require(store.state.value.timer==null && store.state.value.events.none { it.active || it.closing }) {
            "Close your active timer and SOS alerts before signing out"
        }
        try { api.logout().runCall() } catch (x: ApiError) { if(x.status!=401) throw x }
        if (app.firebase) com.google.firebase.messaging.FirebaseMessaging.getInstance().isAutoInitEnabled=false
        store.change { it.copy(push=false,autoSms=false,shareLocation=false) }
        store.login(null)
        detail=null; point=null; signIn=false
    }
    fun sos(): String {
        val id=app.newEvent()
        app.scope.launch { app.pump() }
        return id
    }
    fun inspect(id: String) {
        if (!app.online()) return
        task {
            val d=api.alert(id).runCall()
            detail=d
            store.update(id) { it.copy(detail=d,error=null) }
        }
    }
    fun compose(context: Context,event: Event,c: ContactResponse) {
        val text=TextAttempt(c.id)
        val intent=Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",c.phone,null))
            .putExtra("sms_body",event.message(text.code))
        try {
            context.startActivity(intent)
            store.update(event.id) { it.text(text.advance("COMPOSER_OPENED")) }
            app.schedule()
        } catch (_: ActivityNotFoundException) { message="No SMS app installed" }
    }
    fun pair()=task { reveal("Share this single-use code with someone who wants to add you. Expires in ten minutes.",api.pair().runCall().code) }
    fun acknowledge(code: String)=task("Acknowledgement recorded") { api.smsAck(Code(code.trim())).runCall() }
}

@Composable fun App(vm: Dashboard) {
    val tokens by vm.store.session.collectAsState()
    val s by vm.store.state.collectAsState()
    var splash by rememberSaveable { mutableStateOf(true) }
    var page by rememberSaveable(tokens?.profile?.id) { mutableStateOf("Home") }
    var selected by rememberSaveable { mutableStateOf("") }
    var back by rememberSaveable { mutableStateOf("Home") }
    val snack=remember { SnackbarHostState() }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        when {
            result.containsKey(Manifest.permission.SEND_SMS) -> {
                val allow = result[Manifest.permission.SEND_SMS]==true
                vm.store.change { it.copy(autoSms=allow) }
                if (!allow) vm.message="SMS denied. You can still open your text app manually."
            }
            result.containsKey(Manifest.permission.POST_NOTIFICATIONS) -> {
                if (result[Manifest.permission.POST_NOTIFICATIONS]==true) vm.task("Notifications enabled") { vm.app.registerPush() }
                else vm.message="Notifications denied. Check Inbox manually."
            }
            else -> {
                val allow=result.values.any { it }
                vm.store.change { it.copy(shareLocation=allow) }
                if (allow) vm.gps() else vm.message="Location permission denied. SOS remains available."
            }
        }
    }
    fun go(name: String) { page=name }
    fun show(id: String) {
        back=page
        selected=id
        page="Alert"
        vm.detail=null
        if (vm.store.event(id)?.state !in listOf("PENDING","FAILED")) vm.inspect(id)
    }
    fun previous() { if (page=="Alert") page=back else page="Home" }
    BackHandler(page!="Home" && tokens!=null) { previous() }
    LaunchedEffect(Unit) { delay(650); splash=false }
    LaunchedEffect(vm.message) {
        if (vm.message.isNotBlank()) { snack.showSnackbar(vm.message); vm.message="" }
    }
    LaunchedEffect(tokens?.profile?.id) {
        if (tokens!=null && s.shareLocation) vm.gps()
        while (tokens!=null) {
            vm.now=System.currentTimeMillis()
            vm.online=vm.app.online(); vm.battery=vm.app.battery()
            val timer=vm.store.state.value.timer
            if (timer!=null && timer.dueAt<=vm.now && timer.close==null) vm.app.scope.launch { vm.app.pump() }
            delay(1000)
        }
    }
    LaunchedEffect(page,selected,tokens?.profile?.id) {
        while (tokens!=null) {
            delay(15000)
            if (!vm.busy && vm.online && !vm.signIn) {
                if (page=="Alert" && (vm.store.event(selected)==null || vm.store.event(selected)?.detail!=null)) vm.inspect(selected)
                if (page=="Inbox") vm.refresh()
            }
        }
    }
    if (splash) { Splash(); return }
    if (vm.code.isNotBlank()) CodeDialog(vm)
    Scaffold(snackbarHost={ SnackbarHost(snack) }, bottomBar={
        if (tokens!=null && !vm.signIn) Navigation(page,s.inbox.size,::go)
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            val profile=tokens?.profile
            if (profile==null || vm.signIn) Auth(vm,profile)
            else when(page) {
                "Home" -> Home(vm,s,profile,::go,::show)
                "Contacts" -> Contacts(vm,s)
                "Timer" -> TimerPage(vm,s,::go)
                "History" -> History(vm,s,::show)
                "Alert" -> AlertPage(vm,s,selected,::previous)
                "Inbox" -> Inbox(vm,s,::previous)
                "Profile" -> ProfilePage(vm,profile,::previous)
                "Settings" -> Settings(vm,s,::go) { permission.launch(it) }
            }
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}
