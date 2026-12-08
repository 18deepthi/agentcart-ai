package com.agentcart.config;

import com.agentcart.cart.CartService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@RestController
public class ShoppingSession {
    private static final String SESSION_STATE = ShoppingSession.class.getName();
    private final CartService carts;

    ShoppingSession(CartService carts) {
        this.carts = carts;
    }

    @GetMapping("/api/session")
    ResponseEntity<SessionView> bootstrap(HttpServletRequest request) {
        HttpSession session = request.getSession();
        synchronized (WebUtils.getSessionMutex(session)) {
            State state = (State) session.getAttribute(SESSION_STATE);
            if (state == null) {
                state = new State(UUID.randomUUID().toString(), UUID.randomUUID().toString());
                carts.create(state.owner());
                session.setAttribute(SESSION_STATE, state);
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new SessionView(state.csrf()));
        }
    }

    public static String owner(HttpServletRequest request) {
        State state = state(request);
        if (state == null) {
            throw ApiException.notFound("Start a shopping session at /api/session.");
        }
        return state.owner();
    }

    public static String verifiedOwner(HttpServletRequest request) {
        State state = state(request);
        String supplied = request.getHeader("X-CSRF-Token");
        if (state == null || supplied == null || !MessageDigest.isEqual(
                state.csrf().getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.csrf();
        }
        return state.owner();
    }

    private static State state(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (State) session.getAttribute(SESSION_STATE);
    }

    private record State(String owner, String csrf) {}
    record SessionView(String csrfToken) {}
}
