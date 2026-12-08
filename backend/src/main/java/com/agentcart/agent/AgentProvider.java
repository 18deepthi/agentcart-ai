package com.agentcart.agent;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

interface AgentProvider {
    Reply complete(List<JsonNode> messages, List<JsonNode> tools, boolean allowTools, boolean retryAllowed);
    String source();
    boolean configured();

    record Call(String id, String name, String arguments) {}
    record Reply(String content, List<Call> calls) {}
}
