package com.agentcart.cart;

import com.agentcart.catalog.CatalogService;
import com.agentcart.catalog.Product;
import com.agentcart.config.ApiException;
import com.agentcart.config.Money;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
@Transactional(readOnly = true)
public class CartService {
    private final CartRepository carts;
    private final CatalogService catalog;
    private final Clock clock;
    private final String currency;

    CartService(CartRepository carts, CatalogService catalog, Clock clock,
                @Value("${agentcart.currency}") String currency) {
        this.carts = carts;
        this.catalog = catalog;
        this.clock = clock;
        this.currency = currency;
    }

    @Transactional
    public void create(String owner) {
        carts.save(new Cart(owner, clock.instant()));
    }

    public Cart find(String owner) {
        return carts.findByOwnerToken(owner).orElseThrow(() -> ApiException.notFound("Cart was not found."));
    }

    @Transactional
    public Cart lock(String owner) {
        return carts.lockByOwner(owner).orElseThrow(() -> ApiException.notFound("Cart was not found."));
    }

    public CartView get(String owner) {
        return assess(find(owner), false).view();
    }

    @Transactional
    CartView setQuantity(String owner, long productId, int quantity) {
        return changeQuantity(lock(owner), productId, quantity);
    }

    @Transactional
    public CartView add(String owner, long productId, int quantity) {
        Cart cart = lock(owner);
        if (quantity < 1 || quantity > 10000) {
            throw ApiException.invalid("Quantity must be between 1 and 10000.");
        }
        return changeQuantity(cart, productId, cart.quantities().getOrDefault(productId, 0) + quantity);
    }

    private CartView changeQuantity(Cart cart, long productId, int quantity) {
        if (quantity < 1 || quantity > 10000) {
            throw ApiException.invalid("Total item quantity must be between 1 and 10000.");
        }
        Product product = catalog.activeProduct(productId);
        product.requireStock(quantity);
        int before = cart.quantities().getOrDefault(productId, 0);
        BigDecimal newTotal = assess(cart, false).total().add(
                product.getUnitPrice().multiply(BigDecimal.valueOf(quantity - before)));
        if (quantity > before) {
            enforceBudget(cart.getBudgetAmount(), newTotal);
        }
        cart.setQuantity(productId, quantity, clock.instant());
        return assess(cart, false).view();
    }

    @Transactional
    public CartView remove(String owner, long productId) {
        Cart cart = lock(owner);
        cart.remove(productId, clock.instant());
        return assess(cart, false).view();
    }

    @Transactional
    public CartView setBudget(String owner, BigDecimal budget) {
        Cart cart = lock(owner);
        enforceBudget(budget, assess(cart, false).total());
        cart.setBudget(budget, clock.instant());
        return assess(cart, false).view();
    }

    public Assessment assess(Cart cart, boolean lockProducts) {
        List<Line> lines = new ArrayList<>();
        List<Issue> issues = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        Map<Long, Integer> quantities = new TreeMap<>(cart.quantities());
        Map<Long, Product> products = lockProducts ? catalog.lockProducts(quantities.keySet())
                : catalog.productsById(quantities.keySet());
        for (var entry : quantities.entrySet()) {
            long id = entry.getKey();
            int quantity = entry.getValue();
            Product product = products.get(id);
            BigDecimal subtotal = product.getUnitPrice().multiply(BigDecimal.valueOf(quantity));
            total = total.add(subtotal);
            lines.add(new Line(id, product.getSku(), product.getName(), quantity,
                    Money.text(product.getUnitPrice()), Money.text(subtotal), product.getStockQuantity()));
            if (!product.isActive()) {
                issues.add(new Issue("INACTIVE_PRODUCT", id, product.getName() + " is unavailable."));
            } else if (quantity > product.getStockQuantity()) {
                issues.add(new Issue("INSUFFICIENT_STOCK", id, product.getName() + " does not have enough stock."));
            }
        }
        if (lines.isEmpty()) {
            issues.add(new Issue("EMPTY_CART", null, "Add an item before checkout."));
        }
        if (cart.getBudgetAmount() != null && total.compareTo(cart.getBudgetAmount()) > 0) {
            issues.add(new Issue("BUDGET_EXCEEDED", null, "The cart total exceeds the budget."));
        }
        if (total.compareTo(new BigDecimal("9999999999.99")) > 0) {
            issues.add(new Issue("TOTAL_TOO_LARGE", null, "The cart total exceeds the supported order amount."));
        }
        CartView view = new CartView(List.copyOf(lines), Money.text(cart.getBudgetAmount()),
                Money.text(total), currency, cart.getRevision(), issues.isEmpty(), List.copyOf(issues));
        return new Assessment(view, total, products);
    }

    private void enforceBudget(BigDecimal budget, BigDecimal total) {
        if (budget != null && total.compareTo(budget) > 0) {
            throw ApiException.conflict("BUDGET_EXCEEDED", "The cart total exceeds the budget.");
        }
    }

    public record Line(long productId, String sku, String name, int quantity, String unitPrice,
                       String subtotal, int stockQuantity) {}
    public record Issue(String code, Long productId, String detail) {}
    public record CartView(List<Line> items, String budget, String total, String currency,
                           long revision, boolean eligible, List<Issue> issues) {}
    public record Assessment(CartView view, BigDecimal total, Map<Long, Product> products) {
        public void requireEligible() {
            if (!view.eligible()) {
                Issue issue = view.issues().get(0);
                throw ApiException.conflict(issue.code(), issue.detail());
            }
        }
    }
}
