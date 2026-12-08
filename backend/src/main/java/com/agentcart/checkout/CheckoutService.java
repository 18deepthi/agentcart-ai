package com.agentcart.checkout;

import com.agentcart.cart.Cart;
import com.agentcart.cart.CartService;
import com.agentcart.config.ApiException;
import com.agentcart.config.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class CheckoutService {
    private static final Duration PROPOSAL_LIFETIME = Duration.ofMinutes(10);
    private final CartService carts;
    private final ProposalRepository proposals;
    private final OrderRepository orders;
    private final Clock clock;

    CheckoutService(CartService carts, ProposalRepository proposals, OrderRepository orders, Clock clock) {
        this.carts = carts;
        this.proposals = proposals;
        this.orders = orders;
        this.clock = clock;
    }

    @Transactional
    public ProposalView prepare(String owner) {
        Cart cart = carts.lock(owner);
        CartService.Assessment assessment = carts.assess(cart, false);
        assessment.requireEligible();
        Instant now = clock.instant();
        return view(proposals.save(new CheckoutProposal(cart, assessment, now, now.plus(PROPOSAL_LIFETIME))));
    }

    ProposalView proposal(String owner, long id) {
        return view(proposals.findByIdAndCartId(id, carts.find(owner).getId())
                .orElseThrow(() -> ApiException.notFound("Checkout proposal was not found.")));
    }

    @Transactional
    Receipt approve(String owner, long id) {
        Cart cart = carts.lock(owner);
        CheckoutProposal proposal = lockProposal(id, cart);
        if (proposal.status == CheckoutProposal.Status.APPROVED) {
            return receipt(orders.findByProposalId(id).orElseThrow());
        }
        requirePending(proposal);
        if (proposal.cartRevision != cart.getRevision()) {
            throw ApiException.conflict("STALE_PROPOSAL", "The cart changed. Prepare a new proposal.");
        }
        CartService.Assessment assessment = carts.assess(cart, true);
        requirePending(proposal);
        assessment.requireEligible();
        if (!proposal.itemsSnapshot.equals(snapshot(assessment.view()))) {
            throw ApiException.conflict("PRICE_CHANGED", "The reviewed product details changed. Prepare a new proposal.");
        }

        for (Item item : proposal.itemsSnapshot) {
            assessment.products().get(item.productId()).deductStock(item.quantity());
        }
        Instant now = clock.instant();
        Order order = orders.save(new Order(proposal, now));
        cart.clear(now);
        proposal.status = CheckoutProposal.Status.APPROVED;
        return receipt(order);
    }

    @Transactional
    ProposalView reject(String owner, long id) {
        CheckoutProposal proposal = lockProposal(id, carts.lock(owner));
        if (proposal.status != CheckoutProposal.Status.REJECTED) {
            requirePending(proposal);
            proposal.status = CheckoutProposal.Status.REJECTED;
        }
        return view(proposal);
    }

    Receipt order(String owner, long id) {
        return receipt(orders.findByIdAndCartId(id, carts.find(owner).getId())
                .orElseThrow(() -> ApiException.notFound("Order was not found.")));
    }

    private CheckoutProposal lockProposal(long id, Cart cart) {
        return proposals.lockOwned(id, cart.getId())
                .orElseThrow(() -> ApiException.notFound("Checkout proposal was not found."));
    }

    private void requirePending(CheckoutProposal proposal) {
        if (proposal.status != CheckoutProposal.Status.PENDING) {
            throw ApiException.conflict("PROPOSAL_NOT_PENDING", "This proposal has already been resolved.");
        }
        if (!clock.instant().isBefore(proposal.expiresAt)) {
            throw ApiException.conflict("PROPOSAL_EXPIRED", "This checkout proposal expired.");
        }
    }

    private ProposalView view(CheckoutProposal proposal) {
        String status = proposal.status.name();
        if (proposal.status == CheckoutProposal.Status.PENDING && !clock.instant().isBefore(proposal.expiresAt)) {
            status = "EXPIRED";
        }
        return new ProposalView(proposal.id, proposal.itemsSnapshot, Money.text(proposal.total),
                Money.text(proposal.budgetAmount), proposal.currency, status, proposal.createdAt, proposal.expiresAt);
    }

    private Receipt receipt(Order order) {
        List<Item> items = order.items.stream().map(item -> new Item(item.productId, item.skuSnapshot,
                item.nameSnapshot, item.quantity, Money.text(item.unitPrice)))
                .sorted(Comparator.comparingLong(Item::productId)).toList();
        return new Receipt(order.id, order.proposalId, items, Money.text(order.total),
                order.currency, order.createdAt, true);
    }

    static List<Item> snapshot(CartService.CartView view) {
        return view.items().stream().map(line -> new Item(line.productId(), line.sku(), line.name(),
                line.quantity(), line.unitPrice())).toList();
    }

    public record Item(long productId, String sku, String name, int quantity, String unitPrice) {}
    public record ProposalView(long id, List<Item> items, String total, String budget, String currency,
                        String status, Instant createdAt, Instant expiresAt) {}
    record Receipt(long id, long proposalId, List<Item> items, String total, String currency,
                   Instant createdAt, boolean simulated) {}
}
