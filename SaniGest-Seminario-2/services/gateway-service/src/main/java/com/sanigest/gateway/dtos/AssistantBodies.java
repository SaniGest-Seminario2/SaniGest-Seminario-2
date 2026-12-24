package com.sanigest.gateway.dtos;

import java.util.List;

/** Cuerpos REST del asistente (docs/assistant-api.md). */
public final class AssistantBodies {

    private AssistantBodies() {}

    /** {@code complete=false}: al texto le falta un dato (un nombre) y el cliente lo deja escrito para completarlo. */
    public record Suggestion(String label, String prompt, boolean complete) {}

    public record Topic(String id, String name, List<Suggestion> suggestions) {}

    public record Capabilities(boolean available, List<Suggestion> starters, List<Topic> topics) {}

    public record Link(String label, String path) {}

    public record Answer(String answer, String outcome, List<Link> links, List<Suggestion> suggestions) {}
}
