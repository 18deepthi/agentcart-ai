package com.agentcart.cart;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Entity
@Table(name = "carts")
public class Cart {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String ownerToken;
    private BigDecimal budgetAmount;
    private long revision;
    private Instant updatedAt;

    @ElementCollection
    @CollectionTable(name = "cart_items", joinColumns = @JoinColumn(name = "cart_id"))
    @MapKeyColumn(name = "product_id")
    @Column(name = "quantity")
    private Map<Long, Integer> quantities = new HashMap<>();

    protected Cart() {}

    Cart(String ownerToken, Instant now) {
        this.ownerToken = ownerToken;
        this.updatedAt = now;
    }

    public Long getId() { return id; }
    public BigDecimal getBudgetAmount() { return budgetAmount; }
    public long getRevision() { return revision; }
    public Map<Long, Integer> quantities() { return Map.copyOf(quantities); }

    void setQuantity(long productId, int quantity, Instant now) {
        Integer previous = quantities.put(productId, quantity);
        if (previous == null || previous != quantity) {
            touch(now);
        }
    }

    void remove(long productId, Instant now) {
        if (quantities.remove(productId) != null) {
            touch(now);
        }
    }

    void setBudget(BigDecimal amount, Instant now) {
        if (amount == null ? budgetAmount != null : budgetAmount == null || amount.compareTo(budgetAmount) != 0) {
            budgetAmount = amount;
            touch(now);
        }
    }

    public void clear(Instant now) {
        quantities.clear();
        touch(now);
    }

    private void touch(Instant now) {
        revision++;
        updatedAt = now;
    }
}
