package com.safesphere;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
class Api {
    final AccountService accounts;
    final SafetyService safety;
    Api(AccountService accounts,SafetyService safety) { this.accounts=accounts; this.safety=safety; }

    @GetMapping("/health") Map<String,String> health() { return Map.of("status","up"); }
    @PostMapping({"/auth/register","/api/v1/auth/register"}) Tokens register(@RequestBody @Valid Register body) { return accounts.register(body); }
    @PostMapping({"/auth/login","/api/v1/auth/login"}) Tokens login(@RequestBody @Valid Login body) { return accounts.login(body); }
    @PostMapping({"/auth/reset","/api/v1/auth/reset"}) Code reset(@RequestBody @Valid Reset body) { return accounts.reset(body); }
    @PostMapping({"/auth/refresh","/api/v1/auth/refresh"}) Tokens refresh(@RequestBody @Valid Refresh body) { return accounts.rotate(body); }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/logout","/api/v1/auth/logout"}) void logout(@AuthenticationPrincipal Principal p) { accounts.logout(p); }
    @SecurityRequirement(name="bearer")
    @GetMapping({"/me","/api/v1/users/me"}) Profile profile(@AuthenticationPrincipal Principal p) { return accounts.profile(p.owner()); }
    @SecurityRequirement(name="bearer")
    @PutMapping({"/me","/api/v1/users/me"}) Profile rename(@AuthenticationPrincipal Principal p,@RequestBody @Valid Rename body) {
        return accounts.rename(p.owner(),body);
    }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/me/pair","/api/v1/users/me/pair"}) Code pair(@AuthenticationPrincipal Principal p) { return accounts.pair(p.owner()); }
    @SecurityRequirement(name="bearer")
    @DeleteMapping({"/devices/me","/api/v1/devices/me"}) void disable(@AuthenticationPrincipal Principal p) { accounts.disable(p); }
    @SecurityRequirement(name="bearer")
    @PutMapping({"/devices/me","/api/v1/devices/me"}) void device(@AuthenticationPrincipal Principal p,@RequestBody @Valid Device r) {
        accounts.device(p,r.token());
    }
    @SecurityRequirement(name="bearer")
    @GetMapping({"/contacts","/api/v1/contacts"}) List<Person> contacts(@AuthenticationPrincipal Principal p) {
        return accounts.ordered(p.owner()).stream().map(Contact::view).toList();
    }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/contacts","/api/v1/contacts"}) Person add(@AuthenticationPrincipal Principal p,@RequestBody @Valid ContactInput r) {
        return accounts.save(p.owner(),null,r);
    }
    @SecurityRequirement(name="bearer")
    @PutMapping({"/contacts/{id}","/api/v1/contacts/{id}"}) Person edit(@AuthenticationPrincipal Principal p,@PathVariable long id,@RequestBody @Valid ContactInput r) {
        return accounts.save(p.owner(),id,r);
    }
    @SecurityRequirement(name="bearer")
    @DeleteMapping({"/contacts/{id}","/api/v1/contacts/{id}"}) void delete(@AuthenticationPrincipal Principal p,@PathVariable long id) {
        accounts.remove(p.owner(),id);
    }
    @SecurityRequirement(name="bearer")
    @GetMapping({"/rule","/api/v1/rule"}) Rule rule(@AuthenticationPrincipal Principal p) { return accounts.rule(p.owner()); }
    @SecurityRequirement(name="bearer")
    @PutMapping({"/rule","/api/v1/rule"}) Rule configure(@AuthenticationPrincipal Principal p,@RequestBody @Valid Rule r) {
        return accounts.configure(p.owner(),r);
    }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/alerts","/api/v1/emergencies"}) Detail submit(@AuthenticationPrincipal Principal p,@RequestBody @Valid CreateAlert r) {
        return safety.create(p.owner(),r);
    }
    @SecurityRequirement(name="bearer")
    @GetMapping({"/alerts","/api/v1/emergencies"}) List<Summary> history(@AuthenticationPrincipal Principal p) { return safety.list(p.owner()); }
    @SecurityRequirement(name="bearer")
    @GetMapping({"/alerts/{id}","/api/v1/emergencies/{id}"}) Detail detail(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.detail(p.owner(),id.toString());
    }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/alerts/{id}/resolve","/api/v1/emergencies/{id}/resolve"}) Detail resolve(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.resolve(p.owner(),id.toString());
    }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/alerts/{id}/sms","/api/v1/emergencies/{id}/deliveries"}) Detail sms(@AuthenticationPrincipal Principal p,@PathVariable UUID id,@RequestBody @Valid Sms r) {
        return safety.sms(p.owner(),id.toString(),r);
    }
    @SecurityRequirement(name="bearer")
    @GetMapping({"/inbox","/api/v1/inbox"}) List<Incoming> inbox(@AuthenticationPrincipal Principal p) { return safety.inbox(p.owner()); }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/inbox/{id}/ack","/api/v1/emergencies/{id}/acknowledgements"}) void ack(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        safety.acknowledge(p.owner(),id.toString(),null);
    }
    @PostMapping({"/ack","/api/v1/ack"}) void code(@RequestBody @Valid Code r) { safety.acknowledge(null,null,r.code()); }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/timers","/api/v1/safety-timers"}) TimerState arm(@AuthenticationPrincipal Principal p,@RequestBody @Valid TimerInput r) {
        return safety.arm(p.owner(),r);
    }
    @SecurityRequirement(name="bearer")
    @GetMapping({"/timers","/api/v1/safety-timers/active"}) List<TimerState> timers(@AuthenticationPrincipal Principal p) { return safety.timers(p.owner()); }
    @SecurityRequirement(name="bearer")
    @GetMapping({"/timers/{id}","/api/v1/safety-timers/{id}"}) TimerState timer(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.timer(p.owner(),id.toString()).orElseThrow(Security::missing);
    }
    @SecurityRequirement(name="bearer")
    @PostMapping({"/timers/{id}/close","/api/v1/safety-timers/{id}/close"}) TimerState close(@AuthenticationPrincipal Principal p,@PathVariable UUID id,@RequestBody @Valid CloseTimer r) {
        return safety.close(p.owner(),id.toString(),r);
    }
}
