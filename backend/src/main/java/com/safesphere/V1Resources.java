package com.safesphere;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

record ChangeState(@NotNull @Pattern(regexp="RESOLVED") String state, @Pattern(regexp="SOS|TIMER") String kind, @Positive Long occurredAt) {}
record Receipt(long contactId,String source,long acknowledgedAt) {}

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name="bearer")
class V1Resources {
    private final AccountService accounts;
    private final SafetyService safety;
    V1Resources(AccountService accounts,SafetyService safety) { this.accounts=accounts; this.safety=safety; }

    @GetMapping("/contacts/{id}")
    Person contact(@AuthenticationPrincipal Principal p,@PathVariable long id) {
        return accounts.one(p.owner(),id).view();
    }
    @PostMapping("/contacts/{id}/verify")
    Person verify(@AuthenticationPrincipal Principal p,@PathVariable long id,@RequestBody @Valid Code code) {
        return accounts.verify(p.owner(),id,code);
    }
    @PatchMapping("/emergencies/{id}/status")
    Detail change(@AuthenticationPrincipal Principal p,@PathVariable UUID id,@RequestBody @Valid ChangeState change) {
        return safety.closeLocal(p.owner(),id.toString(),change);
    }
    @PostMapping("/emergencies/{id}/locations")
    Detail update(@AuthenticationPrincipal Principal p,@PathVariable UUID id,@RequestBody @Valid Point point) {
        return safety.location(p.owner(),id.toString(),point);
    }
    @GetMapping("/emergencies/{id}/deliveries")
    List<Attempt> deliveries(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.detail(p.owner(),id.toString()).attempts();
    }
    @GetMapping("/emergencies/{id}/acknowledgements")
    List<Receipt> acknowledgements(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.receipts(p.owner(),id.toString());
    }
    @PostMapping("/safety-timers/{id}/check-in")
    TimerState safe(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.close(p.owner(),id.toString(),new CloseTimer("SAFE"));
    }
    @PostMapping("/safety-timers/{id}/cancel")
    TimerState cancel(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.close(p.owner(),id.toString(),new CloseTimer("CANCELLED"));
    }
}
