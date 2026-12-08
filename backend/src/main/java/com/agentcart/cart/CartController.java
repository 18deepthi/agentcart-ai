package com.agentcart.cart;

import com.agentcart.config.ShoppingSession;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/cart")
class CartController {
    private final CartService carts;

    CartController(CartService carts) {
        this.carts = carts;
    }

    @GetMapping
    CartService.CartView cart(HttpServletRequest request) {
        return carts.get(ShoppingSession.owner(request));
    }

    @PutMapping("/items/{productId}")
    CartService.CartView quantity(HttpServletRequest request, @PathVariable @Positive long productId,
                                  @RequestBody @Valid Quantity body) {
        return carts.setQuantity(ShoppingSession.verifiedOwner(request), productId, body.quantity());
    }

    @DeleteMapping("/items/{productId}")
    CartService.CartView remove(HttpServletRequest request, @PathVariable @Positive long productId) {
        return carts.remove(ShoppingSession.verifiedOwner(request), productId);
    }

    @PutMapping("/budget")
    CartService.CartView budget(HttpServletRequest request, @RequestBody @Valid Budget body) {
        return carts.setBudget(ShoppingSession.verifiedOwner(request), body.amount());
    }

    @GetMapping("/validation")
    Validation validation(HttpServletRequest request) {
        CartService.CartView cart = carts.get(ShoppingSession.owner(request));
        return new Validation(cart.eligible(), cart.total(), cart.budget(), cart.currency(), cart.issues());
    }

    record Quantity(@NotNull @Min(1) @Max(10000) Integer quantity) {}
    record Budget(@JsonProperty(required = true) @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2)
                  BigDecimal amount) {}
    record Validation(boolean eligible, String total, String budget, String currency,
                      List<CartService.Issue> issues) {}
}
