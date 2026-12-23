package com.safesphere;

import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.GoogleCredentials;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import static com.safesphere.Security.*;

interface PushGateway {
    boolean enabled();
    boolean submit(String token) throws Exception;
}
@Component
class FirebasePush implements PushGateway {
    private final String project;
    private final ObjectMapper mapper;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private GoogleCredentials credentials;
    FirebasePush(@Value("${safe.firebase-project:}") String project,ObjectMapper mapper) {
        this.project=project; this.mapper=mapper;
    }
    public boolean enabled() { return project.matches("[a-z0-9-]{4,63}"); }
    public synchronized boolean submit(String token) throws Exception {
        if(!enabled()) return false;
        if(credentials==null) credentials=GoogleCredentials.getApplicationDefault()
            .createScoped("https://www.googleapis.com/auth/firebase.messaging");
        credentials.refreshIfExpired();
        var message=Map.of("token",token,"data",Map.of("type","CHECK_INBOX"),
                           "android",Map.of("priority","high","ttl","300s"));
        var req=HttpRequest.newBuilder(URI.create("https://fcm.googleapis.com/v1/projects/"+project+"/messages:send"))
            .timeout(Duration.ofSeconds(8)).header("Authorization","Bearer "+credentials.getAccessToken().getTokenValue())
            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(
                mapper.writeValueAsString(Map.of("message",message)))).build();
        return client.send(req,HttpResponse.BodyHandlers.discarding()).statusCode()==200;
    }
}

@Component
class Dispatch {
    private final JdbcTemplate db;
    private final SafetyService service;
    private final PushGateway push;
    Dispatch(JdbcTemplate db,SafetyService service,PushGateway push) {
        this.db=db; this.service=service; this.push=push;
    }
    record Due(long owner,String id) {}
    private void due(String sql,java.util.function.BiConsumer<Long,String> action) {
        for(var row:db.query(sql,(r,n)->new Due(r.getLong(1),r.getString(2)),now())) {
            try { action.accept(row.owner(),row.id()); }
            catch(RuntimeException ex) { LOG.warn("Safety transition deferred ({})",ex.getClass().getSimpleName()); }
        }
    }
    @Scheduled(fixedDelayString="${safe.poll-ms:5000}")
    void tick() {
        due("SELECT owner_id,id FROM safety_timers WHERE state='ARMED' AND due_at+grace_seconds*1000<=?",service::expire);
        due("SELECT owner_id,id FROM emergency_alerts WHERE state='SUBMITTED' AND next_at<=?",service::escalate);
    }
    record Job(long id,String alert,String token,int tries) {}
    @Scheduled(fixedDelayString="${safe.poll-ms:5000}")
    void send() {
        db.update("""
            UPDATE notification_attempts SET status='CANCELLED',updated_at=?
            WHERE channel='FCM' AND status IN ('QUEUED','RETRYING') AND event_id IN (
                SELECT e.id FROM escalation_events e JOIN emergency_alerts a ON a.id=e.alert_id
                JOIN trusted_contacts c ON c.id=e.contact_id
                WHERE a.state<>'SUBMITTED' OR c.removed_at IS NOT NULL OR c.recipient_id IS NULL OR c.recipient_id<>e.recipient_id
            )""",now());
        var jobs=db.query("""
            SELECT n.id,e.alert_id,CASE WHEN s.refresh_until>? THEN d.token ELSE NULL END,n.tries FROM notification_attempts n
            JOIN escalation_events e ON e.id=n.event_id JOIN trusted_contacts c ON c.id=e.contact_id
            JOIN emergency_alerts a ON a.id=e.alert_id
            LEFT JOIN user_devices d ON d.id=n.device_id LEFT JOIN sessions s ON s.id=d.session_id
            WHERE n.channel='FCM' AND n.status IN ('QUEUED','RETRYING') AND n.retry_at<=?
            AND a.state='SUBMITTED' AND c.recipient_id=e.recipient_id AND c.removed_at IS NULL
            ORDER BY n.id LIMIT 25""",
            (r,i)->new Job(r.getLong(1),r.getString(2),r.getString(3),r.getInt(4)),now(),now());
        for(var job:jobs) {
            if(db.update("""
                UPDATE notification_attempts SET retry_at=?,tries=tries+1 WHERE id=? AND retry_at<=?
                AND EXISTS (SELECT 1 FROM emergency_alerts WHERE id=? AND state='SUBMITTED')""",
                now()+60000,job.id(),now(),job.alert())!=1) continue;
            boolean ok=false;
            try { ok=job.token()!=null && push.submit(job.token()); }
            catch(Exception ex) { LOG.warn("FCM unavailable ({})",ex.getClass().getSimpleName()); }
            String status=ok?"PROVIDER_ACCEPTED":job.tries()>=2 || job.token()==null?"FAILED":"RETRYING";
            db.update("UPDATE notification_attempts SET status=?,retry_at=?,updated_at=? WHERE id=?",
                status,now()+15000L*(job.tries()+1),now(),job.id());
            service.history(job.alert(),"FCM "+status);
        }
    }
}
