package com.agentcart.catalog;

import com.agentcart.config.ApiException;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.Map;

@Entity
@Table(name = "products")
public class Product {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String sku;
    private String name;
    private String description;
    private String category;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, String> specs;
    private BigDecimal unitPrice;
    private int stockQuantity;
    private boolean active;

    protected Product() {}

    public Long getId() { return id; }
    public String getSku() { return sku; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getCategory() { return category; }
    public Map<String, String> getSpecs() { return Map.copyOf(specs); }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public int getStockQuantity() { return stockQuantity; }
    public boolean isActive() { return active; }

    public void requireStock(int quantity) {
        if (!active || quantity > stockQuantity) {
            throw ApiException.conflict("INSUFFICIENT_STOCK", name + " does not have enough stock.");
        }
    }

    public void deductStock(int quantity) {
        requireStock(quantity);
        stockQuantity -= quantity;
    }
}
