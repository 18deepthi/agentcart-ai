package com.agentcart.agent;

import com.agentcart.cart.CartService.CartView;
import com.agentcart.catalog.CatalogService.Comparison;
import com.agentcart.catalog.CatalogService.Inventory;
import com.agentcart.catalog.CatalogService.ProductPage;
import com.agentcart.catalog.CatalogService.ProductView;
import com.agentcart.checkout.CheckoutService.ProposalView;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static com.agentcart.agent.AgentContracts.*;

final class TurnResults {
    private final boolean proposing;
    private final LinkedHashSet<Action> proposedActions = new LinkedHashSet<>();
    private final List<ToolExecution> executions = new ArrayList<>();
    private final Map<Long, ProductView> products = new LinkedHashMap<>();
    private CartView cart;
    private ProposalView proposal;
    boolean attemptedWrite;

    TurnResults(boolean proposing) {
        this.proposing = proposing;
    }

    void propose(Action action) {
        if (proposing && proposedActions.size() < 4) proposedActions.add(action);
    }

    ToolExecution collect(String tool, String code, Object result) {
        ToolExecution entry = new ToolExecution(executions.size() + 1, tool,
                code == null ? "SUCCEEDED" : "REJECTED", code, result);
        executions.add(entry);
        if (result instanceof CartView view) {
            if (isEffect(tool) && (cart == null || cart.revision() != view.revision())) proposal = null;
            cart = view;
        }
        if (result instanceof ProposalView view) proposal = view;
        for (ProductView product : productsFrom(result)) products.put(product.id(), product);
        return entry;
    }

    boolean hasExecutions() {
        return !executions.isEmpty();
    }

    TurnResponse response(String provider, String state, JsonNode selection, String warning, String errorCode) {
        List<String> facts = new ArrayList<>();
        var references = new LinkedHashSet<Integer>();
        if (selection != null && selection.path("evidence").isArray()) {
            for (JsonNode value : selection.path("evidence")) {
                if (value.isIntegralNumber() && value.canConvertToInt()
                        && value.intValue() >= 1 && value.intValue() <= executions.size()) {
                    references.add(value.intValue());
                }
            }
        }
        if (references.isEmpty()) {
            for (ToolExecution entry : executions) references.add(entry.evidence());
        }

        // Effects and rejected calls stay visible even if the model leaves them out of its selection.
        for (ToolExecution entry : executions) {
            if (entry.code() != null || isEffect(entry.tool())) references.add(entry.evidence());
        }
        var describedProducts = new LinkedHashSet<Long>();
        for (int reference : references) {
            ToolExecution entry = executions.get(reference - 1);
            if (entry.code() != null) {
                facts.add(errorText(entry.code()));
            } else {
                addFacts(entry, facts, describedProducts);
            }
        }
        if (warning != null) facts.add(warning);
        if (facts.isEmpty()) {
            String mode = selection == null ? "" : selection.path("mode").asText();
            facts.add("CLARIFY".equals(mode)
                    ? "Which product, price range, or cart action did you have in mind?"
                    : "I can search the catalog, compare products, or review your cart. What would you like to do?");
        }
        return new TurnResponse(provider, state, new Message("assistant", String.join("\n", new LinkedHashSet<>(facts))),
                List.copyOf(products.values()), cart, proposal,
                proposal == null ? null : "/?proposal=" + proposal.id() + "#checkout-review",
                List.copyOf(executions), List.copyOf(proposedActions), errorCode);
    }

    private void addFacts(ToolExecution entry, List<String> facts, LinkedHashSet<Long> describedProducts) {
        Object result = entry.result();
        if (result instanceof Inventory inventory) {
            facts.add("Product #" + inventory.productId() + " has " + inventory.stockQuantity() + " in stock.");
        } else if (result instanceof CartView view) {
            String action = switch (entry.tool()) {
                case "addToCart" -> "Added the requested quantity. ";
                case "removeFromCart" -> "Removed the requested product from the cart. ";
                case "updateBudget" -> "Updated the budget. ";
                default -> "";
            };
            String budget = view.budget() == null ? " No budget is set." : " Budget: " + view.currency() + " " + view.budget() + ".";
            String validity = view.eligible() ? " The cart is eligible for review."
                    : " Review is blocked: " + String.join(", ", view.issues().stream().map(issue -> issue.code()).toList()) + ".";
            facts.add(action + "Cart total: " + view.currency() + " " + view.total() + "." + budget + validity);
        } else if (result instanceof ProposalView view) {
            if (proposal != null && proposal.id() == view.id()) {
                facts.add("Checkout proposal #" + view.id() + " is ready to review for " + view.currency() + " "
                        + view.total() + ". Open the storefront checkout review to approve it.");
            } else {
                facts.add("Checkout proposal #" + view.id() + " is no longer the current review.");
            }
        } else {
            List<ProductView> matches = productsFrom(result);
            if (matches.isEmpty()) facts.add("No products matched those catalog filters.");
            for (ProductView product : matches) {
                if (describedProducts.size() == 12) break;
                if (describedProducts.add(product.id())) {
                    facts.add("#" + product.id() + " " + product.name() + " — " + product.currency() + " "
                            + product.unitPrice() + ", " + product.stockQuantity() + " in stock.");
                }
            }
            if (result instanceof Comparison comparison) {
                facts.add("The comparison result includes these specification fields: "
                        + String.join(", ", comparison.specKeys()) + ".");
            }
        }
    }

    private static List<ProductView> productsFrom(Object result) {
        if (result instanceof ProductPage page) return page.items();
        if (result instanceof ProductView product) return List.of(product);
        if (result instanceof Comparison comparison) return comparison.products();
        if (result instanceof List<?> list) return list.stream().map(ProductView.class::cast).toList();
        return List.of();
    }

    private static boolean isEffect(String tool) {
        return switch (tool) {
            case "addToCart", "removeFromCart", "updateBudget", "prepareCheckout" -> true;
            default -> false;
        };
    }

    private static String errorText(String code) {
        return switch (code) {
            case "ACTION_NOT_AUTHORIZED" -> "This change requires a matching action confirmed in the request.";
            case "UNKNOWN_TOOL" -> "That action is unavailable. Only a person can approve checkout through the storefront.";
            case "INVALID_REQUEST" -> "The requested tool arguments were invalid.";
            case "BUDGET_EXCEEDED" -> "The requested change would exceed the cart budget.";
            case "INSUFFICIENT_STOCK", "INACTIVE_PRODUCT" -> "The requested product or quantity is unavailable.";
            case "NOT_FOUND" -> "The requested product or resource was not found.";
            case "EMPTY_CART" -> "Add an item before preparing checkout.";
            case "SERVICE_UNAVAILABLE" -> "The commerce service could not complete that action. Refresh the cart before retrying.";
            default -> "The commerce service declined an action (" + code + ").";
        };
    }
}
