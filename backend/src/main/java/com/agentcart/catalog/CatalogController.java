package com.agentcart.catalog;

import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/products")
class CatalogController {
    private final CatalogService catalog;

    CatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping
    CatalogService.ProductPage search(
            @RequestParam(required = false) @Size(max = 120) String q,
            @RequestParam(required = false) @Size(max = 50) String category,
            @RequestParam(required = false) @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal maxPrice,
            @RequestParam(defaultValue = "false") boolean inStock,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int page,
            @RequestParam(defaultValue = "12") @Min(1) @Max(100) int size) {
        return catalog.search(q, category, maxPrice, inStock, page, size);
    }

    @GetMapping("/{id}")
    CatalogService.ProductView product(@PathVariable @Positive long id) {
        return catalog.get(id);
    }

    @GetMapping("/{id}/inventory")
    CatalogService.Inventory inventory(@PathVariable @Positive long id) {
        return catalog.inventory(id);
    }

    @GetMapping("/recommendations")
    List<CatalogService.ProductView> recommendations(
            @RequestParam(required = false) @Size(max = 120) String q,
            @RequestParam(required = false) @Size(max = 50) String category,
            @RequestParam(required = false) @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal maxPrice,
            @RequestParam(defaultValue = "5") @Min(1) @Max(20) int limit) {
        return catalog.recommend(q, category, maxPrice, limit);
    }

    @GetMapping("/compare")
    CatalogService.Comparison compare(@RequestParam @Size(min = 2, max = 4) List<@Positive Long> ids) {
        return catalog.compare(ids);
    }

}
