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

import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy

@dagger.hilt.android.AndroidEntryPoint
class MainActivity : FragmentActivity() {
    private val vm by viewModels<Dashboard>()
    private var ready=false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { (application as Sphere).store }
            setContentView(R.layout.activity_main)
            ready=true
            vm.refresh()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val relay=vm.app.relay
                relay.foreground=true
                relay.start()
                try { vm.monitor() }
                finally { relay.foreground=false; relay.stop() }
            }
        }
    }
    override fun onResume() {
        super.onResume()
        if (ready) vm.refresh()
    }
}
class Screen : Fragment(R.layout.screen) {
    private val vm by activityViewModels<Dashboard>()
    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        val nav=findNavController()
        val page=nav.currentDestination?.label.toString()
        val selected=arguments?.getString("selected").orEmpty()
        (view as ComposeView).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                SafeTheme {
                    App(vm,page,selected) { route,id ->
                        if (isAdded && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            val dest=when(route) {
                                "Home" -> R.id.home
                                "Contacts" -> R.id.contacts
                                "Timer" -> R.id.timer
                                "History" -> R.id.history
                                "Alert" -> R.id.alert
                                "Inbox" -> R.id.inbox
                                "Profile" -> R.id.profile
                                "Settings" -> R.id.settings
                                "Diagnostics" -> R.id.diagnostics
                                "Location" -> R.id.location
                                else -> null
                            }
                            if(dest==null) nav.popBackStack()
                            else if(dest==R.id.home) nav.popBackStack(R.id.home,false)
                            else nav.navigate(dest,androidx.core.os.bundleOf("selected" to id),
                                androidx.navigation.navOptions {
                                    launchSingleTop=true
                                    if(route in setOf("Contacts","Timer","History","Settings","Inbox")) popUpTo(R.id.home)
                                })
                        }
                    }
                }
            }
        }
    }
}

@Composable fun App(vm: Dashboard,page: String,selected: String,navigate: (String,String)->Unit) {
    val tokens by vm.store.session.collectAsState()
    val s by vm.store.state.collectAsState()
    var splash by rememberSaveable { mutableStateOf(page=="Home") }
    val snack=remember { SnackbarHostState() }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        when {
            result.containsKey(Manifest.permission.SEND_SMS) -> {
                val allow = result[Manifest.permission.SEND_SMS]==true
                vm.preference { it.copy(autoSms=allow) }
                if (!allow) vm.message="SMS denied. You can still open your text app manually."
            }
            result.containsKey(Manifest.permission.POST_NOTIFICATIONS) -> {
                if (result[Manifest.permission.POST_NOTIFICATIONS]==true) vm.task("Notifications enabled") { vm.app.registerPush() }
                else vm.message="Notifications denied. Check Inbox manually."
            }
            else -> {
                val allow=result.values.any { it }
                vm.sharing(allow)
                if (!allow) vm.message="Location permission denied. SOS remains available."
            }
        }
    }
    fun go(name: String) { navigate(name,"") }
    fun show(id: String) {
        vm.detail=null
        navigate("Alert",id)
        if (vm.store.event(id)?.state !in listOf("PENDING","FAILED")) vm.inspect(id)
    }
    fun previous() { navigate("Back","") }
    LaunchedEffect(tokens) { if(tokens==null && page!="Home") go("Home") }
    LaunchedEffect(Unit) { delay(650); splash=false }
    LaunchedEffect(vm.message) {
        if (vm.message.isNotBlank()) { snack.showSnackbar(vm.message); vm.message="" }
    }
    LaunchedEffect(tokens?.profile?.id) {
        if (page=="Home" && tokens!=null && s.shareLocation) vm.gps()
        while (tokens!=null) {
            vm.now=System.currentTimeMillis()
            vm.online=vm.app.online(); vm.battery=vm.app.battery()
            val timer=vm.store.state.value.timer
            if (timer!=null && timer.deadline<=vm.now && timer.close==null) vm.app.scope.launch { vm.app.pump() }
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
