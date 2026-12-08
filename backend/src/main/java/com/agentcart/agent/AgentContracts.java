package com.agentcart.agent;

import com.agentcart.cart.CartService.CartView;
import com.agentcart.catalog.CatalogService.ProductView;
import com.agentcart.checkout.CheckoutService.ProposalView;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

final class AgentContracts {
    private AgentContracts() {}

    record TurnRequest(@NotBlank @Size(max = 2000) String message,
                       @Size(max = 4) List<@NotNull @Valid Action> actions) {}
    record Action(@NotBlank @Size(max = 40) String tool, @NotNull JsonNode arguments) {}

    record Message(String role, String content) {}
    record Availability(String provider, boolean configured) {}
    record History(List<Message> messages, List<String> preferences) {}
    record ToolExecution(int evidence, String tool, String status, String code, Object result) {}

    record TurnResponse(String provider, String state, Message assistant, List<ProductView> products,
                        CartView cart, ProposalView checkoutProposal, String checkoutReviewPath, List<ToolExecution> tools,
                        List<Action> proposedActions, String errorCode) {}
}
