package com.safesphere.app

interface ChannelSender {
    fun send(event: Event, reached: Boolean=false): Stage
}

class LocalEmergencyStore(private val vault: Vault) : ChannelSender {
    override fun send(event: Event,reached: Boolean): Stage {
        checkNotNull(vault.owner) { "Please sign in before starting an alert" }
        vault.change { s ->
            if(s.events.any { it.id==event.id }) s else s.put(event.copy(targets=s.people,interval=s.interval))
        }
        check(vault.event(event.id)!=null) { "Failed to save alert" }
        return Stage.ACCEPTED
    }
}

class InternetSender(private val app: Sphere) : ChannelSender {
    private val store get()=app.store
    override fun send(event: Event,reached: Boolean): Stage {
        val e=event
        val id=e.id
        if (!app.online()) {
            store.update(id) { it.copy(error="Offline · waiting for network").note("REST unavailable") }
            return Stage.UNAVAILABLE
        }
        store.record(id,"Internet",Stage.ATTEMPTING)
        return try {
            val point=e.point.takeIf { store.state.value.shareLocation }
            val detail=if(e.detail==null || point!=null && e.detail.location==null)
                app.api.submit(CreateAlert(id,e.kind,e.time,point)).runCall()
            else app.api.alert(id).runCall()
            store.update(id) { it.copy(detail=detail,error=null,failed=false,retries=0,retryAt=null).let { updated ->
                if (e.detail==null) updated.note("Submitted to server") else updated
            } }
            Stage.ACCEPTED
        } catch(x: Exception) {
            val reason=problem(x)
            store.update(id) { it.copy(error=reason,failed=x is ApiError && x.status in 400..499 && x.status!=429)
                .note("REST · $reason") }
            if (x is ApiError && x.status==409 && e.kind=="TIMER") {
                val t=runCatching { app.api.timer(id).runCall() }.getOrNull()
                if (t?.state in listOf("SAFE","CANCELLED")) store.update(id) { it.copy(stopped=true) }
            }
            Stage.FAILED
        }
    }
}

class SmsSender(private val app: Sphere) : ChannelSender {
    private val store get()=app.store
    private val api get()=app.api
    override fun send(event: Event,reached: Boolean): Stage {
        val current=event
        val id=current.id
        val eligible=current.eligible(System.currentTimeMillis(),reached)
        val blocked=SmsAlertSender.blocked(app,store.state.value.autoSms)
        if (eligible.isNotEmpty() && blocked!=null) store.update(id) { it.note(blocked) }
        if (blocked==null) for(c in eligible) {
            if (store.state.value.people.none { it.id==c.id && it.phone==c.phone }) continue
            val attempt=current.texts.find { it.contactId==c.id && it.state=="CREATED" } ?: TextAttempt(c.id)
            store.update(id) { it.text(attempt) }
            SmsAlertSender.send(app,current,c,attempt)
        }
        if (reached) for (text in store.event(id)?.texts.orEmpty().filter { !it.synced && it.state!="CREATED" }) {
            try {
                val detail=api.sms(id,SmsUpdate(text.contactId,text.hash(),text.state)).runCall()
                store.update(id) { saved -> saved.copy(detail=detail,texts=saved.texts.map {
                    if (it==text) it.copy(synced=true) else it
                }) }
            } catch (x: Exception) {
                val final=x is ApiError && x.status in setOf(400,404,409)
                store.update(id) { saved ->
                    saved.copy(texts=saved.texts.map { if(final && it==text) it.copy(synced=true) else it })
                        .note("SMS sync · ${problem(x)}")
                }
            }
        }
        return when {
            !current.active || eligible.isEmpty() -> Stage.UNKNOWN
            blocked!=null -> Stage.UNAVAILABLE
            else -> store.event(id)?.texts?.lastOrNull()?.let { smsStage(it.state) } ?: Stage.UNKNOWN
        }
    }
}

class CommunicationEngine(private val app: Sphere) {
    private val store=app.store
    private val local: ChannelSender=LocalEmergencyStore(store)
    private val internet: ChannelSender=InternetSender(app)
    private val sms: ChannelSender=SmsSender(app)
    fun save(event: Event) = local.send(event)

    fun send(event: Event) {
        val id=event.id
        val response=internet.send(event)
        store.record(id,"Internet",response)
        val reached=response==Stage.ACCEPTED
        val current=store.event(id) ?: return
        if(current.closing || current.stopped && !reached) return
        if(!reached) {
            store.update(id) { it.copy(retries=it.retries+1,
                retryAt=System.currentTimeMillis()+Backoff.millis(it.retries+1)) }
            store.record(id,"Internet",Stage.RETRYING)
        }
        if(current.active && !reached && current.detail==null) {
            val radio=runCatching { app.relay.send(current,false) }.getOrDefault(Stage.FAILED)
            store.record(id,"Bluetooth",radio)
        }
        val status=sms.send(if(store.state.value.shareLocation) current else current.copy(point=null),reached)
        if(status==Stage.UNAVAILABLE) store.record(id,"SMS",status)
    }
}
