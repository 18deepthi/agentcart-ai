package com.agentcart.agent;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;

import static com.agentcart.agent.AgentContracts.*;

final class Conversation {
    private static final int MAX_PREFERENCES = 6;
    private final ArrayDeque<Turn> turns = new ArrayDeque<>();
    private final LinkedHashSet<String> preferences = new LinkedHashSet<>();

    History history() {
        return new History(turns.stream().flatMap(turn -> List.of(turn.user(), turn.assistant()).stream()).toList(),
                List.copyOf(preferences));
    }

    void remember(Message user, Message assistant, String preference, int limit) {
        if (preference != null) {
            preferences.remove(preference);
            if (preferences.size() == MAX_PREFERENCES) preferences.remove(preferences.iterator().next());
            preferences.add(preference);
        }
        turns.addLast(new Turn(user, assistant));
        if (turns.size() > limit) turns.removeFirst();
    }

    void reset() {
        turns.clear();
        preferences.clear();
    }

    private record Turn(Message user, Message assistant) {}
}
