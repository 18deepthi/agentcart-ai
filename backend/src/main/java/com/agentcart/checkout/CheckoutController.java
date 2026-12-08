package com.agentcart.checkout;

import com.agentcart.config.ShoppingSession;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@RestController
@RequestMapping("/api")
class CheckoutController {
    private final CheckoutService checkout;

    CheckoutController(CheckoutService checkout) {
        this.checkout = checkout;
    }

    @PostMapping("/checkout/proposals")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<CheckoutService.ProposalView> prepare(HttpServletRequest request) {
        CheckoutService.ProposalView proposal = checkout.prepare(ShoppingSession.verifiedOwner(request));
        return ResponseEntity.created(URI.create("/api/checkout/proposals/" + proposal.id())).body(proposal);
    }

    @GetMapping("/checkout/proposals/{id}")
    CheckoutService.ProposalView proposal(HttpServletRequest request, @PathVariable @Positive long id) {
        return checkout.proposal(ShoppingSession.owner(request), id);
    }

    @PostMapping("/checkout/proposals/{id}/approve")
    @Operation(summary = "Explicitly approve a reviewed proposal and create a simulated order")
    CheckoutService.Receipt approve(HttpServletRequest request, @PathVariable @Positive long id,
                                    @RequestBody @Valid Approval approval) {
        return checkout.approve(ShoppingSession.verifiedOwner(request), id);
    }

    @PostMapping("/checkout/proposals/{id}/reject")
    CheckoutService.ProposalView reject(HttpServletRequest request, @PathVariable @Positive long id) {
        return checkout.reject(ShoppingSession.verifiedOwner(request), id);
    }

    @GetMapping("/orders/{id}")
    CheckoutService.Receipt order(HttpServletRequest request, @PathVariable @Positive long id) {
        return checkout.order(ShoppingSession.owner(request), id);
    }

    record Approval(@NotNull @AssertTrue Boolean approved) {}
}
