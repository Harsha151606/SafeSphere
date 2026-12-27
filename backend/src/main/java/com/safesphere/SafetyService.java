package com.safesphere;

import java.util.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.safesphere.Security.*;

@Service @Transactional
class SafetyService {
    final JdbcTemplate db;
    final AccountService accounts;
    final PushGateway push;
    SafetyService(JdbcTemplate db,AccountService accounts,PushGateway push) {
        this.db=db; this.accounts=accounts; this.push=push;
    }
    private static final RowMapper<Summary> SUMMARY=(r,n)->new Summary(r.getString("id"),r.getString("kind"),r.getString("state"),r.getLong("occurred_at"));
    private static final RowMapper<TimerState> TIMER=(r,n)->new TimerState(r.getString("id"),r.getLong("due_at"),r.getString("state"),r.getInt("grace_seconds"));
    void history(String id,String entry) {
        db.update("INSERT INTO emergency_history(alert_id,entry,created_at) VALUES (?,?,?)",id,entry,now());
    }
    List<Summary> list(long owner) {
        return db.query("SELECT * FROM emergency_alerts WHERE owner_id=? ORDER BY created_at DESC",SUMMARY,owner);
    }
    private Optional<Summary> get(long owner,String id) {
        return db.query("SELECT * FROM emergency_alerts WHERE id=? AND owner_id=?",SUMMARY,id,owner).stream().findFirst();
    }
    private Point point(String id) {
        return db.query("SELECT * FROM emergency_locations WHERE alert_id=? ORDER BY captured_at DESC LIMIT 1",
            (r,n)->new Point(r.getDouble("latitude"),r.getDouble("longitude"),r.getLong("captured_at"),r.getObject("accuracy_m",Double.class)),id).stream().findFirst().orElse(null);
    }
    Detail detail(long owner,String id) {
        Summary a=get(owner,id).orElseThrow(Security::missing);
        Long next=db.queryForObject("SELECT next_at FROM emergency_alerts WHERE id=?",Long.class,id);
        var attempts=db.query("""
            SELECT e.contact_id,c.name,n.channel,n.status,n.updated_at FROM escalation_events e
            JOIN trusted_contacts c ON c.id=e.contact_id JOIN notification_attempts n ON e.id=n.event_id
            WHERE e.alert_id=? ORDER BY e.id,n.id""",
            (r,i)->new Attempt(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),r.getLong(5)),id);
        var entries=db.query("SELECT entry,created_at FROM emergency_history WHERE alert_id=? ORDER BY id",
            (r,i)->new Entry(r.getString(1),r.getLong(2)),id);
        return new Detail(a,point(id),next,attempts,entries,receipts(owner,id));
    }
    Detail create(long owner,CreateAlert r) {
        accounts.lock(owner);
        if(r.occurredAt()>now()+60000) throw bad("Invalid event time");
        String id=r.id().toString();
        var existing=get(owner,id);
        if(existing.isPresent()) {
            if(!existing.get().kind().equals(r.kind())) throw conflict("ID already used");
            if(r.location()!=null && point(id)==null && existing.get().state().equals("SUBMITTED")) locate(id,r.location());
            return detail(owner,id);
        }
        var timer=timer(owner,id);
        if(timer.isPresent()) {
            if(!r.kind().equals("TIMER") || !timer.get().state().equals("ARMED") || deadline(timer.get())>now())
                throw conflict("Timer is closed or not due");
            db.update("UPDATE safety_timers SET state='EXPIRED',updated_at=? WHERE id=?",now(),id);
        }
        db.update("INSERT INTO emergency_alerts VALUES (?,?,?,'SUBMITTED',?,?,?,NULL)",
            id,owner,r.kind(),r.occurredAt(),now(),accounts.rule(owner).seconds());
        if(r.location()!=null) locate(id,r.location());
        history(id,r.kind().equals("TIMER")?"Timer expired without check-in":"SOS stored by server");
        audit("create_alert",owner); advance(owner,id);
        return detail(owner,id);
    }
    private void locate(String id,Point p) {
        if(p.capturedAt()>now()+60000) throw bad("Invalid location time");
        db.update("INSERT INTO emergency_locations VALUES (?,?,?,?,?)",id,p.latitude(),p.longitude(),p.capturedAt(),p.accuracy());
    }
    Detail location(long owner,String id,Point p) {
        accounts.lock(owner);
        var a=get(owner,id).orElseThrow(Security::missing);
        if(!a.state().equals("SUBMITTED")) throw conflict("Location sharing has ended");
        if(p.capturedAt()>now()+60000) throw bad("Invalid location time");
        var previous=point(id);
        if(previous==null || previous.capturedAt()<p.capturedAt()) {
            if(previous==null) locate(id,p);
            else {
                db.update("INSERT INTO location_history (alert_id,captured_at,latitude,longitude,accuracy_m) SELECT alert_id,captured_at,latitude,longitude,accuracy_m FROM emergency_locations WHERE alert_id=?",id);
                db.update("UPDATE emergency_locations SET latitude=?,longitude=?,captured_at=?,accuracy_m=? WHERE alert_id=?",
                    p.latitude(),p.longitude(),p.capturedAt(),p.accuracy(),id);
            }
            history(id,"Location updated");
        }
        return detail(owner,id);
    }
    List<Receipt> receipts(long owner,String id) {
        get(owner,id).orElseThrow(Security::missing);
        return db.query("""
            SELECT e.contact_id,k.source,k.acknowledged_at FROM alert_acknowledgements k
            JOIN escalation_events e ON e.id=k.event_id WHERE k.alert_id=?""",
            (r,n)->new Receipt(r.getLong(1),r.getString(2),r.getLong(3)),id);
    }
    private Long event(String id,long contact) {
        return db.query("SELECT id FROM escalation_events WHERE alert_id=? AND contact_id=?",
            (r,n)->r.getLong(1),id,contact).stream().findFirst().orElse(null);
    }
    private long start(String id,Contact c) {
        db.update("INSERT INTO escalation_events(alert_id,contact_id,recipient_id,started_at) VALUES (?,?,?,?)",
                id,c.id,c.recipientId,now());
        long event=event(id,c.id);
        history(id,"Escalated to contact #"+c.id);
        if(c.recipientId!=null) {
            attempt(event,"INBOX","AVAILABLE",null,null);
            var devices=db.queryForList("""
                SELECT d.id FROM user_devices d JOIN sessions s ON s.id=d.session_id
                WHERE s.owner_id=? AND s.refresh_until>?""",Long.class,c.recipientId,now());
            if(!push.enabled() || devices.isEmpty()) attempt(event,"FCM",push.enabled()?"NO_DEVICE":"NOT_CONFIGURED",null,null);
            else for(long device:devices) attempt(event,"FCM","QUEUED",device,null);
        } else attempt(event,"FCM","UNPAIRED",null,null);
        return event;
    }
    private void attempt(long event,String channel,String status,Long device,String hash) {
        db.update("""
            INSERT INTO notification_attempts(event_id,channel,status,device_id,retry_at,code_hash,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?,?)""",event,channel,status,device,now(),hash,now(),now());
    }
    // Lock the owning account for all transitions, including timer expiry and acknowledgements.
    private void advance(long owner,String id) {
        var remaining=accounts.ordered(owner).stream().filter(c->event(id,c.id)==null).toList();
        if(!remaining.isEmpty()) start(id,remaining.get(0));
        else history(id,"No remaining trusted contacts");
        int delay=db.queryForObject("SELECT interval_seconds FROM emergency_alerts WHERE id=?",Integer.class,id);
        db.update("UPDATE emergency_alerts SET next_at=? WHERE id=?",remaining.size()>1?Long.valueOf(now()+1000L*delay):null,id);
    }
    void escalate(long owner,String id) {
        accounts.lock(owner);
        if(db.queryForObject("SELECT COUNT(*) FROM emergency_alerts WHERE id=? AND owner_id=? AND state='SUBMITTED' AND next_at<=?",
                Integer.class,id,owner,now())>0) advance(owner,id);
    }
    // A delayed relay must not reopen a local incident closed before its first upload.
    Detail closeLocal(long owner,String id,ChangeState change) {
        accounts.lock(owner);
        if(get(owner,id).isPresent()) return resolve(owner,id);
        if(change.kind()==null || change.occurredAt()==null) throw missing();
        if(change.occurredAt()>now()+60000) throw bad("Invalid event time");
        var timer=timer(owner,id);
        if(timer.isPresent() && !change.kind().equals("TIMER")) throw conflict("Timer ID in use");
        db.update("UPDATE safety_timers SET state='CANCELLED',updated_at=? WHERE owner_id=? AND id=? AND state='ARMED'",now(),owner,id);
        db.update("INSERT INTO emergency_alerts VALUES (?,?,?,'RESOLVED',?,?,?,NULL)",
            id,owner,change.kind(),change.occurredAt(),now(),accounts.rule(owner).seconds());
        history(id,"Owner closed on device before upload");
        audit("close_local",owner);
        return detail(owner,id);
    }
    Detail resolve(long owner,String id) {
        accounts.lock(owner);
        get(owner,id).orElseThrow(Security::missing);
        if(db.update("UPDATE emergency_alerts SET state='RESOLVED',next_at=NULL WHERE id=? AND state<>'RESOLVED'",id)>0)
            history(id,"Owner marked safe");
        return detail(owner,id);
    }
    Detail sms(long owner,String id,Sms s) {
        accounts.lock(owner);
        var a=get(owner,id).orElseThrow(Security::missing);
        Long ev=event(id,s.contactId());
        if(ev==null) {
            if(!a.state().equals("SUBMITTED")) throw conflict("Closed alert");
            ev=start(id,accounts.one(owner,s.contactId()));
        }
        var old=db.queryForList("SELECT status FROM notification_attempts WHERE channel='SMS' AND event_id=? AND code_hash=?",
            String.class,ev,s.codeHash());
        if(old.isEmpty()) {
            if(db.queryForObject("SELECT COUNT(*) FROM notification_attempts WHERE event_id=? AND channel='SMS'",Integer.class,ev)>=20)
                throw bad("Too many SMS attempts");
            attempt(ev,"SMS",s.status(),null,s.codeHash());
        }
        else {
            String prior=old.get(0);
            var order=List.of("ATTEMPTED","COMPOSER_OPENED","ACCEPTED","SENT","REPORT_UNKNOWN","FAILED","DELIVERED");
            if(order.indexOf(prior)>=order.indexOf(s.status())) return detail(owner,id);
            db.update("UPDATE notification_attempts SET status=?,updated_at=? WHERE event_id=? AND code_hash=?",s.status(),now(),ev,s.codeHash());
        }
        history(id,"Handset reports SMS "+s.status()+" for #"+s.contactId());
        return detail(owner,id);
    }
    List<Incoming> inbox(long recipient) {
        return db.query("""
            SELECT DISTINCT a.*,u.name AS sender FROM emergency_alerts a JOIN users u ON a.owner_id=u.id
            JOIN escalation_events e ON e.alert_id=a.id JOIN trusted_contacts c ON c.id=e.contact_id
            WHERE e.recipient_id=? AND c.recipient_id=? AND c.removed_at IS NULL AND a.state='SUBMITTED'
            ORDER BY a.created_at DESC""",(r,n)->new Incoming(SUMMARY.mapRow(r,n),r.getString("sender"),point(r.getString("id"))),
            recipient,recipient);
    }
    void acknowledge(Long recipient,String alertId,String code) {
        String where=recipient!=null ? "e.alert_id=? AND e.recipient_id=? AND c.recipient_id=e.recipient_id" :
            "e.id IN (SELECT event_id FROM notification_attempts WHERE code_hash=? AND channel='SMS')";
        var rows=db.query("""
            SELECT a.owner_id,e.alert_id,e.id FROM escalation_events e JOIN emergency_alerts a ON e.alert_id=a.id
            JOIN trusted_contacts c ON c.id=e.contact_id WHERE c.removed_at IS NULL AND """+" "+where,
            (r,n)->new Object[]{r.getLong(1),r.getString(2),r.getLong(3)},
            recipient==null?new Object[]{digest(code)}:new Object[]{alertId,recipient});
        var row=rows.stream().findFirst().orElseThrow(Security::missing);
        long owner=(Long)row[0]; String id=(String)row[1]; accounts.lock(owner);
        if(db.update("UPDATE emergency_alerts SET state='ACKNOWLEDGED',next_at=NULL WHERE id=? AND state='SUBMITTED'",id)==1) {
            String source=recipient==null?"SMS_CODE":"INBOX";
            db.update("INSERT INTO alert_acknowledgements VALUES (?,?,?,?)",id,row[2],source,now());
            history(id,"Contact acknowledged via "+source); audit("acknowledged",owner);
        } else throw conflict("Alert is already closed or acknowledged");
    }
    List<TimerState> timers(long owner) {
        return db.query("SELECT * FROM safety_timers WHERE owner_id=? AND state='ARMED'",TIMER,owner);
    }
    Optional<TimerState> timer(long owner,String id) {
        return db.query("SELECT * FROM safety_timers WHERE id=? AND owner_id=?",TIMER,id,owner).stream().findFirst();
    }
    TimerState arm(long owner,TimerInput r) {
        accounts.lock(owner);
        var old=timer(owner,r.id().toString());
        if(old.isPresent()) {
            var original=old.get();
            if(original.dueAt()!=r.dueAt() || original.graceSeconds()!=r.graceSeconds())
                throw conflict("Timer ID already used with a different deadline or grace period");
            return original;
        }
        if(!timers(owner).isEmpty()) throw conflict("Another timer is already armed");
        if(r.dueAt()<=now() || r.dueAt()>now()+86400000L) throw bad("Timer must expire within 24 hours");
        if(get(owner,r.id().toString()).isPresent()) throw conflict("ID already used");
        db.update("INSERT INTO safety_timers VALUES (?,?,?,'ARMED',?,?)",r.id().toString(),owner,r.dueAt(),now(),r.graceSeconds());
        audit("arm",owner);
        return timer(owner,r.id().toString()).orElseThrow();
    }
    TimerState close(long owner,String id,CloseTimer r) {
        accounts.lock(owner);
        var old=timer(owner,id).orElseThrow(Security::missing);
        if(old.state().equals("EXPIRED")) { resolve(owner,id); return old; }
        db.update("UPDATE safety_timers SET state=?,updated_at=? WHERE id=? AND state='ARMED'",r.state(),now(),id);
        audit("check_in",owner);
        return timer(owner,id).orElseThrow();
    }
    private long deadline(TimerState t) { return t.dueAt()+1000L*t.graceSeconds(); }
    void expire(long owner,String id) {
        accounts.lock(owner);
        timer(owner,id).filter(t->t.state().equals("ARMED") && deadline(t)<=now()).ifPresent(t->
            create(owner,new CreateAlert(UUID.fromString(id),"TIMER",t.dueAt(),null)));
    }
}
