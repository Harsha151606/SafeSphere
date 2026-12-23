package com.safesphere;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.slf4j.*;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

@Configuration
class Security {
    static final SecureRandom RANDOM = new SecureRandom();
    static final Logger LOG = LoggerFactory.getLogger("safety.audit");
    static String secret() {
        byte[] b=new byte[32]; RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
    static String digest(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    static long now() { return System.currentTimeMillis(); }
    static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"Record unavailable"); }
    static ResponseStatusException denied() { return new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid or expired credentials"); }
    static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
    static void audit(String action,long user) {
        LOG.atInfo().addKeyValue("action",action).addKeyValue("account",user).log("Safety activity");
    }
    @Bean BCryptPasswordEncoder encoder() { return new BCryptPasswordEncoder(12); }
    @Bean SecurityFilterChain chain(HttpSecurity http, Sessions sessions) throws Exception {
        // Bearer headers only. There is no cookie or other ambient browser authentication.
        return http.logout(l->l.disable()).csrf(c->c.disable()).sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(r->r.requestMatchers("/auth/**","/health","/ack","/error").permitAll().anyRequest().authenticated())
            .exceptionHandling(e->e.authenticationEntryPoint((q,s,x)->s.setStatus(401)))
            .addFilterBefore(new Bearer(sessions),UsernamePasswordAuthenticationFilter.class).build();
    }
}
class Bearer extends OncePerRequestFilter {
    private final Sessions sessions;
    private final Map<String,Integer> counts = new HashMap<>();
    private long window;
    Bearer(Sessions sessions) { this.sessions=sessions; }
    synchronized boolean allow(String key,int limit) {
        long minute=Security.now()/60000;
        if(window!=minute) { window=minute; counts.clear(); }
        return counts.merge(key,1,Integer::sum)<=limit;
    }
    @Override protected void doFilterInternal(HttpServletRequest q,HttpServletResponse res,FilterChain chain)
            throws IOException,ServletException {
        String header=q.getHeader("Authorization");
        if(header!=null && header.startsWith("Bearer ") && header.length()<120) {
            sessions.findByAccessHashAndAccessUntilGreaterThan(Security.digest(header.substring(7)),Security.now())
                .ifPresent(s->SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(new Principal(s.ownerId,s.id),null,List.of())));
        }
        String path=q.getRequestURI().substring(q.getContextPath().length());
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if((path.startsWith("/auth/") || path.equals("/ack")) && !allow(q.getRemoteAddr()+path,30)
           || (path.equals("/alerts") || path.equals("/timers")) && q.getMethod().equals("POST")
             && auth!=null && !allow("sos"+((Principal)auth.getPrincipal()).owner(),12)) {
            res.setStatus(429); res.setHeader("Retry-After","60"); return;
        }
        chain.doFilter(q,res);
    }
}
@RestControllerAdvice
class Errors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> known(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",Objects.toString(e.getReason(),"Request failed")));
    }
    @ExceptionHandler({MethodArgumentNotValidException.class,org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> invalid() { return ResponseEntity.badRequest().body(Map.of("message","Check all input fields")); }
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<?> duplicate() { return ResponseEntity.status(409).body(Map.of("message","Record conflicts with existing data")); }
    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception e) {
        Security.LOG.error("Request failed ({})",e.getClass().getSimpleName());
        return ResponseEntity.internalServerError().body(Map.of("message","Service unavailable. Retry later."));
    }
}
