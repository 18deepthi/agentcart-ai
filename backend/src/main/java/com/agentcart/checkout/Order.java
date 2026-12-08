package com.agentcart.checkout;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "orders")
class Order {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(unique = true)
    Long proposalId;
    Long cartId;
    BigDecimal total;
    String currency;
    Instant createdAt;
    @ElementCollection
    @CollectionTable(name = "order_items", joinColumns = @JoinColumn(name = "order_id"))
    List<OrderItem> items = new ArrayList<>();

    protected Order() {}

    Order(CheckoutProposal proposal, Instant now) {
        this.proposalId = proposal.id;
        this.cartId = proposal.cartId;
        this.total = proposal.total;
        this.currency = proposal.currency;
        this.createdAt = now;
        for (CheckoutService.Item item : proposal.itemsSnapshot) {
            items.add(new OrderItem(item));
        }
    }

    @Embeddable
    static class OrderItem {
        Long productId;
        String skuSnapshot;
        String nameSnapshot;
        BigDecimal unitPrice;
        int quantity;

        protected OrderItem() {}

        OrderItem(CheckoutService.Item item) {
            this.productId = item.productId();
            this.skuSnapshot = item.sku();
            this.nameSnapshot = item.name();
            this.unitPrice = new BigDecimal(item.unitPrice());
            this.quantity = item.quantity();
        }
    }
}
