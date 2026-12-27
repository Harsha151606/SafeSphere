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
    @Bean SecurityFilterChain chain(HttpSecurity http, Sessions sessions, AccessTokens tokens) throws Exception {
        // Bearer headers only. There is no cookie or other ambient browser authentication.
        return http.logout(l->l.disable()).csrf(c->c.disable()).sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(r->r.requestMatchers("/auth/register","/auth/login","/auth/refresh","/auth/reset","/health","/ack","/error",
                "/api/v1/auth/register","/api/v1/auth/login","/api/v1/auth/reset","/api/v1/auth/refresh","/api/v1/ack",
                "/v3/api-docs/**","/swagger-ui.html","/swagger-ui/**").permitAll().anyRequest().authenticated())
            .exceptionHandling(e->e.authenticationEntryPoint((q,s,x)->s.setStatus(401)))
            .addFilterBefore(new Bearer(sessions,tokens),UsernamePasswordAuthenticationFilter.class).build();
    }
}
class Bearer extends OncePerRequestFilter {
    private final Sessions sessions;
    private final Map<String,Integer> counts = new HashMap<>();
    private long window;
    private final AccessTokens tokens;
    Bearer(Sessions sessions,AccessTokens tokens) { this.sessions=sessions; this.tokens=tokens; }
    synchronized boolean allow(String key,int limit) {
        long minute=Security.now()/60000;
        if(window!=minute) { window=minute; counts.clear(); }
        return counts.merge(key,1,Integer::sum)<=limit;
    }
    @Override protected void doFilterInternal(HttpServletRequest q,HttpServletResponse res,FilterChain chain)
            throws IOException,ServletException {
        String header=q.getHeader("Authorization");
        if(header!=null && header.startsWith("Bearer ") && header.length()<2048) {
            sessions.findByAccessHashAndAccessUntilGreaterThan(Security.digest(header.substring(7)),Security.now())
                .filter(s->tokens.valid(header.substring(7),s.ownerId))
                .ifPresent(s->SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(new Principal(s.ownerId,s.id),null,List.of())));
        }
        String path=q.getRequestURI().substring(q.getContextPath().length());
        path=path.replaceFirst("^/api/v1/","/").replaceFirst("^/emergencies$","/alerts").replaceFirst("^/safety-timers$","/timers");
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if((path.startsWith("/auth/") || path.equals("/ack")) && !allow(q.getRemoteAddr()+path,30)
           || (path.equals("/alerts") || path.equals("/timers") || path.equals("/relay/messages")) && q.getMethod().equals("POST")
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
    @ExceptionHandler({org.springframework.web.HttpRequestMethodNotSupportedException.class,
            org.springframework.web.HttpMediaTypeNotSupportedException.class,
            org.springframework.web.HttpMediaTypeNotAcceptableException.class,
            org.springframework.web.servlet.resource.NoResourceFoundException.class})
    ResponseEntity<?> clientError(Exception e) {
        var error = (org.springframework.web.ErrorResponse)e;
        return ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders())
            .body(Map.of("message", Objects.toString(error.getBody().getDetail(), "Invalid request")));
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception e) {
        Security.LOG.error("Request failed ({})",e.getClass().getSimpleName());
        return ResponseEntity.internalServerError().body(Map.of("message","Service unavailable. Retry later."));
    }
}
