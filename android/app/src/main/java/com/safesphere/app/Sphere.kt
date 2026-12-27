package com.safesphere.app

import android.Manifest
import android.app.*
import android.content.*
import android.net.*
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import kotlinx.coroutines.channels.Channel
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.google.android.gms.location.*
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.*
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

@dagger.hilt.android.HiltAndroidApp
class Sphere : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val store by lazy { Vault(this) }
    val api by lazy { apiFor(BuildConfig.API_URL, { store.session.value }, store::login) }
    val relay by lazy { RelayClient(this) }
    private val engine by lazy { CommunicationEngine(this) }
    val serial = Mutex()
    val firebase get() = FirebaseApp.getApps(this).isNotEmpty()
    private val network get() = getSystemService(ConnectivityManager::class.java)
    fun online() = network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)==true
    fun battery() = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("alerts","Trusted contact alerts",NotificationManager.IMPORTANCE_HIGH))
        network.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // A fresh connection gets a separate work request, independent of retry backoff.
                if (store.owner!=null) {
                    schedule(true)
                    scope.launch { if (pump()) schedule() }
                }
            }
        })
        scope.launch {
            if (store.owner!=null) {
                store.state.value.timer?.let { scheduleTimer(it) }
                schedule()
            }
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    suspend fun position(): Point? = coroutineScope {
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!Policy.location(store.state.value.shareLocation, fine,
                granted(Manifest.permission.ACCESS_COARSE_LOCATION))) return@coroutineScope null
        val manager = getSystemService(LocationManager::class.java)
        val fixes = Channel<Location>(Channel.CONFLATED)
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) { fixes.trySend(location) }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") // Required compatibility callback on older Android versions.
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        val providers = if (fine) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            else listOf(LocationManager.NETWORK_PROVIDER)
        // GPS works without Play Services or internet; race it with the fused provider.
        val token = CancellationTokenSource()
        val fused = launch {
            try {
                val request = CurrentLocationRequest.Builder().setMaxUpdateAgeMillis(30000)
                    .setDurationMillis(7500).setPriority(if (fine) Priority.PRIORITY_HIGH_ACCURACY
                        else Priority.PRIORITY_BALANCED_POWER_ACCURACY).build()
                LocationServices.getFusedLocationProviderClient(this@Sphere)
                    .getCurrentLocation(request,token.token).await()?.let { fixes.trySend(it) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        try {
            for (provider in providers) {
                try {
                    if (!manager.isProviderEnabled(provider)) continue
                    manager.getLastKnownLocation(provider)?.takeIf {
                        android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0..30_000_000_000L
                    }?.let { fixes.trySend(it) }
                    manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                } catch (_: SecurityException) { } catch (_: IllegalArgumentException) { }
            }
            withTimeoutOrNull(8000) { fixes.receive().let { Point(it.latitude,it.longitude,it.time,it.accuracy.toDouble().takeIf { _ -> it.hasAccuracy() }) } }
        } finally {
            token.cancel()
            fused.cancel()
            manager.removeUpdates(listener)
            fixes.close()
        }
    }

    fun schedule(connected: Boolean = false) {
        val builder = OneTimeWorkRequestBuilder<SafetyWork>()
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,15,TimeUnit.SECONDS)
        if (connected) builder.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        WorkManager.getInstance(this).enqueueUniqueWork(if (connected) "online" else "outbox", ExistingWorkPolicy.KEEP,builder.build())
    }
    fun scheduleTimer(timer: LocalTimer) {
        val now=System.currentTimeMillis()
        if(timer.dueAt>now) WorkManager.getInstance(this).enqueueUniqueWork("remind-${timer.id}",ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ReminderWork>().setInputData(workDataOf("id" to timer.id))
                .setInitialDelay((timer.dueAt-now-30000).coerceAtLeast(0),TimeUnit.MILLISECONDS).build())
        WorkManager.getInstance(this).enqueueUniqueWork("timer-${timer.id}",ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SafetyWork>().setInitialDelay((timer.deadline-System.currentTimeMillis()).coerceAtLeast(0),
                TimeUnit.MILLISECONDS).build())
    }
    fun newEvent(id: String = UUID.randomUUID().toString(), kind: String = "SOS", at: Long = System.currentTimeMillis()): String {
        engine.save(Event(id,kind,at))
        // A new SOS must not wait behind the previous alert's WorkManager backoff.
        WorkManager.getInstance(this).enqueueUniqueWork("start-$id",ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SafetyWork>().setInputData(workDataOf("initial" to true)).build())
        schedule(true)
        return id
    }
    suspend fun arm(minutes: Int, graceSeconds: Int=0) {
        require(graceSeconds in 0..900)
        require(minutes in 1..1440) { "Choose between 1 and 1,440 minutes" }
        val timer = LocalTimer(UUID.randomUUID().toString(),System.currentTimeMillis()+minutes*60000L,
            if (online()) "SYNCING" else "ON DEVICE",graceSeconds=graceSeconds)
        store.change { it.copy(timer=timer) }
        scheduleTimer(timer)
        if (timer.sync=="ON DEVICE") schedule(true)
        if (timer.sync=="SYNCING") {
            try {
                val response=api.arm(TimerState(timer.id,timer.dueAt,"ARMED",timer.graceSeconds)).runCall()
                store.change { it.copy(timer=timer.copy(sync=if (response.state=="ARMED") "ON SERVER" else response.state)) }
            } catch (x: Exception) {
                if (x is ApiError && x.status==409) {
                    val other=api.timers().runCall().firstOrNull()
                    store.change { it.copy(timer=other?.let { t -> LocalTimer(t.id,t.dueAt,"ON SERVER",graceSeconds=t.graceSeconds) }) }
                    store.state.value.timer?.let(::scheduleTimer)
                } else {
                    store.change { it.copy(timer=timer.copy(sync="SERVER UNCONFIRMED")) }
                    schedule()
                }
                throw x
            }
        }
    }
    fun cancel(state: String) {
        val t = store.state.value.timer ?: return
        getSystemService(NotificationManager::class.java).cancel(101)
        if (t.sync=="ON DEVICE") store.change { it.copy(timer=null) }
        else {
            store.change { it.copy(timer=t.copy(close=state)) }
            schedule()
            closeTimer(t.copy(close=state))
        }
    }
    private fun closeTimer(t: LocalTimer) {
        try { api.close(t.id,mapOf("state" to (t.close ?: return))).runCall() }
        catch (e: ApiError) { if (e.status!=404) throw e }
        store.change { it.copy(timer=null) }
    }
    private fun syncTimer(t: LocalTimer) {
        if (t.dueAt<=System.currentTimeMillis()+2000 || t.close!=null || t.sync=="ON SERVER" || !online()) return
        store.change { it.copy(timer=t.copy(sync="SERVER UNCONFIRMED")) }
        val remote=try { api.arm(TimerState(t.id,t.dueAt,"ARMED",t.graceSeconds)).runCall() }
            catch (ex:ApiError) {
                if (ex.status!=409) throw ex
                api.timers().runCall().firstOrNull() ?: throw ex
            }
        val next=when(remote.state) {
            "ARMED" -> LocalTimer(remote.id,remote.dueAt,"ON SERVER",graceSeconds=remote.graceSeconds)
            "EXPIRED" -> t.copy(sync="ON SERVER")
            else -> null
        }
        store.change { it.copy(timer=next) }
        if (next!=null) scheduleTimer(next)
    }
    private fun expire(t: LocalTimer) {
        if (t.close!=null) { closeTimer(t); return }
        if (t.deadline>System.currentTimeMillis()) return
        if (t.sync!="ON DEVICE" && online()) {
            val remote=runCatching { api.timer(t.id).runCall() }.getOrNull()
            if (remote?.state in listOf("SAFE","CANCELLED")) {
                store.change { it.copy(timer=null) }
                return
            }
        }
        newEvent(t.id,"TIMER",t.dueAt)
        store.change { it.copy(timer=null) }
    }
    fun resolve(id: String) {
        val e=store.event(id)
        if (e!=null) store.update(id) { it.copy(closing=true).note("Safe check-in pending") }
        schedule()
        val result=if(e!=null && e.detail==null)
            api.closeLocal(id,mapOf("state" to "RESOLVED","kind" to e.kind,"occurredAt" to e.time)).runCall()
        else api.resolve(id).runCall()
        store.update(id) { it.copy(closing=false,stopped=true,detail=result,error=null).note("Closed by you") }
        store.change { s -> s.copy(past=s.past.map { if(it.id==id) result.alert else it }) }
    }
    suspend fun pump(): Boolean = serial.withLock {
        if (store.owner==null) return@withLock false
        var retry=try { relay.flush() } catch (_: Exception) { true }
        store.state.value.timer?.let {
            try {
                if(it.close==null && it.deadline>System.currentTimeMillis()) {
                    syncTimer(it)
                    if (store.state.value.timer?.sync!="ON SERVER") retry=true
                } else expire(it)
            } catch (_: Exception) { retry=true }
        }
        val now=System.currentTimeMillis()
        for (e in store.state.value.events.sortedByDescending { it.time }) {
            if (e.closing) {
                try { resolve(e.id) } catch (_: Exception) { retry=true }
                continue
            }
            if (!e.active && e.texts.none { !it.synced && it.state!="CREATED" }) continue
            val watch = now-e.time < maxOf(3600000L,(e.targets.size+1)*e.interval*1000L)
            if (!watch && e.detail!=null && e.texts.none { !it.synced }) continue
            try { route(e.id) } catch (_: Exception) { retry=true }
            val after=store.event(e.id) ?: continue
            if (after.active && (watch || after.detail==null) || after.texts.any { !it.synced }) retry=true
        }
        if (retry && !online()) schedule(true)
        retry
    }
    suspend fun route(id: String) {
        var e=store.event(id) ?: return
        val now = System.currentTimeMillis()
        val lastLocationAttempt = e.log.lastOrNull { it.entry.startsWith("Location") }?.createdAt
        val retryLocation = lastLocationAttempt == null ||
            (now - e.time < 120000L && now - lastLocationAttempt >= 30000L)
        if (e.active && e.point == null && e.detail?.location == null && store.state.value.shareLocation && retryLocation) {
            val p=position()
            store.update(id) { it.copy(point=p.takeIf { store.state.value.shareLocation }).note(if(p==null) "Location unavailable or disabled" else "Location attached") }
            e=store.event(id) ?: return
        }
        engine.send(e)
    }
    fun refresh() {
        val contacts=api.contacts().runCall()
        val seconds=api.rule().runCall().seconds
        val history=api.history().runCall()
        val inbox=api.inbox().runCall()
        val timer=api.timers().runCall().firstOrNull()
        val local=store.state.value.timer
        val closed=if(timer==null && local!=null && local.sync=="ON SERVER" && local.close==null)
            api.timer(local.id).runCall().state in listOf("SAFE","CANCELLED") else false
        store.change { old ->
            val active=if(closed) null else if(old.timer?.sync=="ON DEVICE" || old.timer?.close!=null) old.timer
                else timer?.let { LocalTimer(it.id,it.dueAt,"ON SERVER",graceSeconds=it.graceSeconds) } ?: old.timer
            old.copy(people=contacts,interval=seconds,past=history,inbox=inbox,timer=active)
        }
        store.state.value.timer?.let(::scheduleTimer)
    }
    suspend fun registerPush() {
        check(firebase) { "Add Firebase configuration before enabling push" }
        val messaging=FirebaseMessaging.getInstance()
        val token=messaging.token.await()
        api.device(mapOf("token" to token)).runCall()
        messaging.isAutoInitEnabled=true
        store.change { it.copy(push=true) }
    }
}
class ReminderWork(context: Context, params: WorkerParameters) : CoroutineWorker(context,params) {
    @android.annotation.SuppressLint("MissingPermission")
    override suspend fun doWork()=withContext(Dispatchers.IO) {
        val app=applicationContext as Sphere
        val timer=app.store.state.value.timer ?: return@withContext Result.success()
        if(timer.id==inputData.getString("id") && timer.close==null && timer.deadline>System.currentTimeMillis() &&
            (Build.VERSION.SDK_INT<33 || app.granted(Manifest.permission.POST_NOTIFICATIONS))) {
            val open=PendingIntent.getActivity(app,0,Intent(app,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
            app.getSystemService(NotificationManager::class.java).notify(101,
                NotificationCompat.Builder(app,"alerts").setSmallIcon(R.drawable.shield)
                    .setContentTitle("Safety check-in due soon").setContentText("Open your timer to check in.")
                    .setAutoCancel(true).setTimeoutAfter(timer.deadline-System.currentTimeMillis())
                    .setContentIntent(open).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build())
        }
        Result.success()
    }
}
class SafetyWork(context: Context, params: WorkerParameters) : CoroutineWorker(context,params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val app=applicationContext as Sphere
            if (!app.pump()) Result.success()
            else if (inputData.getBoolean("initial",false)) { app.schedule(); Result.success() }
            else Result.retry()
        }
        catch (_: Exception) { Result.retry() }
    }
}
class Push : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val app=application as Sphere
        app.scope.launch { app.serial.withLock {
            if (app.store.state.value.push) runCatching { app.api.device(mapOf("token" to token)).runCall() }
        } }
    }
    override fun onMessageReceived(message: RemoteMessage) {
        val app=application as Sphere
        if (message.data["type"]!="CHECK_INBOX" || !app.store.state.value.push) return
        if (Build.VERSION.SDK_INT>=33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) return
        val intent = PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE)
        getSystemService(NotificationManager::class.java).notify(100,
            NotificationCompat.Builder(this,"alerts").setSmallIcon(R.drawable.shield)
                .setContentTitle("SafeSphere · check your inbox").setContentText("A trusted contact may need help.")
                .setContentIntent(intent).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build())
    }
}
fun problem(x: Throwable) = when (x) {
    is ApiError, is IllegalStateException, is IllegalArgumentException -> x.message ?: "Check your input"
    is java.io.IOException -> "Cannot reach server. Check your connection."
    else -> "Action failed. Please retry."
}
