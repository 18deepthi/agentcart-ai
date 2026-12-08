package com.agentcart.agent;

import com.agentcart.config.ShoppingSession;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;

import static com.agentcart.agent.AgentContracts.*;

@RestController
@RequestMapping("/api/agent")
class AgentController {
    private static final String SESSION_ATTRIBUTE = Conversation.class.getName();
    private final AgentService agent;

    AgentController(AgentService agent) {
        this.agent = agent;
    }

    @PostMapping("/messages")
    @Operation(summary = "Send a shopping message and execute native Groq tool calls",
            responses = {
                @ApiResponse(responseCode = "200", description = "Assistant response and tool results", useReturnTypeSchema = true),
                @ApiResponse(responseCode = "502", description = "Groq request failed", useReturnTypeSchema = true),
                @ApiResponse(responseCode = "503", description = "Groq unavailable, rate limited, or missing credentials",
                        useReturnTypeSchema = true),
                @ApiResponse(responseCode = "504", description = "Groq timed out", useReturnTypeSchema = true)
            })
    ResponseEntity<TurnResponse> send(HttpServletRequest request, @Valid @RequestBody TurnRequest body) {
        String owner = ShoppingSession.verifiedOwner(request);
        Conversation conversation = conversation(request.getSession(false));
        synchronized (conversation) {
            AgentService.TurnOutcome outcome = agent.send(owner, conversation, body);
            return ResponseEntity.status(outcome.status()).cacheControl(CacheControl.noStore()).body(outcome.response());
        }
    }

    @GetMapping("/status")
    @Operation(summary = "Check whether the assistant is configured")
    ResponseEntity<Availability> status(HttpServletRequest request) {
        ShoppingSession.owner(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(agent.availability());
    }

    @GetMapping("/history")
    @Operation(summary = "Get the session's bounded chat history and saved preferences")
    ResponseEntity<History> history(HttpServletRequest request) {
        ShoppingSession.owner(request);
        Conversation conversation = conversation(request.getSession(false));
        synchronized (conversation) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(conversation.history());
        }
    }

    @DeleteMapping("/history")
    @Operation(summary = "Clear the session's conversation and preferences")
    ResponseEntity<History> reset(HttpServletRequest request) {
        ShoppingSession.verifiedOwner(request);
        Conversation conversation = conversation(request.getSession(false));
        synchronized (conversation) {
            conversation.reset();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(conversation.history());
        }
    }

    private Conversation conversation(HttpSession session) {
        synchronized (WebUtils.getSessionMutex(session)) {
            Conversation current = (Conversation) session.getAttribute(SESSION_ATTRIBUTE);
            if (current != null) return current;
            Conversation created = new Conversation();
            session.setAttribute(SESSION_ATTRIBUTE, created);
            return created;
        }
    }
}
