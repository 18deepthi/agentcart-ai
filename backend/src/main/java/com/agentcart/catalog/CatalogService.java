package com.agentcart.catalog;

import com.agentcart.config.ApiException;
import com.agentcart.config.Money;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

@Service
@Transactional(readOnly = true)
public class CatalogService {
    private final ProductRepository products;
    private final String currency;

    CatalogService(ProductRepository products, @Value("${agentcart.currency}") String currency) {
        this.products = products;
        this.currency = currency;
    }

    public ProductPage search(String query, String category, BigDecimal maxPrice, boolean inStock,
                       int page, int size) {
        Page<Product> result = products.findAll(filters(query, category, maxPrice, inStock),
                PageRequest.of(page, size, Sort.by("name", "id")));
        return new ProductPage(result.map(this::view).getContent(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    public List<ProductView> recommend(String query, String category, BigDecimal maxPrice, int limit) {
        Sort order = Sort.by(Sort.Order.asc("unitPrice"), Sort.Order.desc("stockQuantity"),
                Sort.Order.asc("id"));
        return products.findAll(filters(query, category, maxPrice, true),
                PageRequest.of(0, limit, order)).map(this::view).getContent();
    }

    public Comparison compare(List<Long> ids) {
        if (ids.stream().distinct().count() != ids.size()) {
            throw ApiException.invalid("Supply distinct product IDs.");
        }
        List<ProductView> views = ids.stream().map(this::get).toList();
        TreeSet<String> keys = new TreeSet<>();
        for (ProductView product : views) {
            keys.addAll(product.specs().keySet());
        }
        return new Comparison(views, List.copyOf(keys));
    }

    public ProductView get(long id) {
        return view(activeProduct(id));
    }

    public Inventory inventory(long id) {
        int stock = activeProduct(id).getStockQuantity();
        return new Inventory(id, stock, stock > 0);
    }

    public Product activeProduct(long id) {
        return products.findById(id).filter(Product::isActive)
                .orElseThrow(() -> ApiException.notFound("Product was not found."));
    }

    public Map<Long, Product> productsById(Collection<Long> ids) {
        Map<Long, Product> found = new LinkedHashMap<>();
        for (Product product : products.findAllById(ids)) {
            found.put(product.getId(), product);
        }
        return found;
    }

    @Transactional
    public Map<Long, Product> lockProducts(Collection<Long> sortedIds) {
        Map<Long, Product> found = new LinkedHashMap<>();
        for (Long id : sortedIds) {
            Product product = products.lockById(id)
                    .orElseThrow(() -> ApiException.notFound("Product was not found."));
            found.put(id, product);
        }
        return found;
    }

    private Specification<Product> filters(String query, String category, BigDecimal maxPrice,
                                          boolean inStock) {
        Specification<Product> spec = (root, criteria, cb) -> cb.isTrue(root.get("active"));
        if (query != null && !query.isBlank()) {
            String pattern = "%" + query.strip().toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            spec = spec.and((root, criteria, cb) -> cb.or(
                    cb.like(cb.lower(root.get("name")), pattern, '!'),
                    cb.like(cb.lower(root.get("description")), pattern, '!'),
                    cb.like(cb.lower(root.get("sku")), pattern, '!')));
        }
        if (category != null && !category.isBlank()) {
            spec = spec.and((root, criteria, cb) ->
                    cb.equal(cb.lower(root.get("category")), category.strip().toLowerCase(Locale.ROOT)));
        }
        if (maxPrice != null) {
            spec = spec.and((root, criteria, cb) -> cb.le(root.get("unitPrice"), maxPrice));
        }
        if (inStock) {
            spec = spec.and((root, criteria, cb) -> cb.gt(root.get("stockQuantity"), 0));
        }
        return spec;
    }

    private ProductView view(Product product) {
        return new ProductView(product.getId(), product.getSku(), product.getName(),
                product.getDescription(), product.getCategory(), product.getSpecs(),
                Money.text(product.getUnitPrice()), currency, product.getStockQuantity());
    }

    public record ProductView(long id, String sku, String name, String description, String category,
                       Map<String, String> specs, String unitPrice, String currency, int stockQuantity) {}
    public record ProductPage(List<ProductView> items, int page, int size, long totalElements, int totalPages) {}
    public record Inventory(long productId, int stockQuantity, boolean available) {}
    public record Comparison(List<ProductView> products, List<String> specKeys) {}
}
