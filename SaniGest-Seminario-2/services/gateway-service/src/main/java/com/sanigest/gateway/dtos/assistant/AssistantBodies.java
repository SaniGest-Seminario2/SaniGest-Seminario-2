package com.sanigest.gateway.dtos.assistant;

import com.sanigest.contract.assistant.v1.AnswerOutcome;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

/** REST bodies of the assistant (docs/assistant-api.md). */
public final class AssistantBodies {

    private AssistantBodies() {}

    /** {@code complete=false}: the text is missing something (a name) and the client leaves it typed so it can be completed. */
    public record Suggestion(String label, String prompt, boolean complete) {}

    public record Topic(String id, String name, List<Suggestion> suggestions) {}

    public record Capabilities(boolean available, List<Suggestion> starters, List<Topic> topics) {}

    public record Link(String label, String path) {}

    public record Answer(
        String answer,
        @AllowedValues(of = AnswerOutcome.class) String outcome,
        List<Link> links,
        List<Suggestion> suggestions
    ) {}
}
