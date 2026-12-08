package com.agentcart.checkout;

import com.agentcart.cart.Cart;
import com.agentcart.cart.CartService;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Entity
@Table(name = "checkout_proposals")
class CheckoutProposal {
    enum Status { PENDING, REJECTED, APPROVED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    Long cartId;
    long cartRevision;
    BigDecimal budgetAmount;
    @JdbcTypeCode(SqlTypes.JSON)
    List<CheckoutService.Item> itemsSnapshot;
    BigDecimal total;
    String currency;
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    Status status;
    Instant createdAt;
    Instant expiresAt;

    protected CheckoutProposal() {}

    CheckoutProposal(Cart cart, CartService.Assessment assessment, Instant now, Instant expiresAt) {
        this.cartId = cart.getId();
        this.cartRevision = cart.getRevision();
        this.budgetAmount = cart.getBudgetAmount();
        this.itemsSnapshot = CheckoutService.snapshot(assessment.view());
        this.total = assessment.total();
        this.currency = assessment.view().currency();
        this.status = Status.PENDING;
        this.createdAt = now;
        this.expiresAt = expiresAt;
    }
}
