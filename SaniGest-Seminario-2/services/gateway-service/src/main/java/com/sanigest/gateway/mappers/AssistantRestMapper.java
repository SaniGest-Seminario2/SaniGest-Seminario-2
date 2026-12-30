package com.sanigest.gateway.mappers;

import com.sanigest.contract.assistant.v1.AnswerOutcome;
import com.sanigest.contract.assistant.v1.AskResponse;
import com.sanigest.contract.assistant.v1.CapabilitiesResponse;
import com.sanigest.contract.assistant.v1.Suggestion;
import com.sanigest.gateway.dtos.AssistantBodies;

import io.grpc.Status;

import java.util.List;

/** Translates the assistant's gRPC contract to the public JSON, without protobuf prefixes. */
public final class AssistantRestMapper {

    private AssistantRestMapper() {}

    public static AssistantBodies.Capabilities toCapabilities(CapabilitiesResponse response) {
        return new AssistantBodies.Capabilities(response.getAvailable(), suggestions(response.getStartersList()),
            response.getTopicsList().stream()
                .map(t -> new AssistantBodies.Topic(t.getId(), t.getName(), suggestions(t.getSuggestionsList())))
                .toList());
    }

    public static AssistantBodies.Answer toAnswer(AskResponse response) {
        return new AssistantBodies.Answer(response.getAnswer(), outcome(response.getOutcome()),
            response.getLinksList().stream().map(l -> new AssistantBodies.Link(l.getLabel(), l.getPath())).toList(),
            suggestions(response.getSuggestionsList()));
    }

    private static List<AssistantBodies.Suggestion> suggestions(List<Suggestion> suggestions) {
        return suggestions.stream()
            .map(s -> new AssistantBodies.Suggestion(s.getLabel(), s.getPrompt(), s.getComplete()))
            .toList();
    }

    private static String outcome(AnswerOutcome outcome) {
        return switch (outcome) {
            case ANSWER_OUTCOME_ANSWERED -> "ANSWERED";
            case ANSWER_OUTCOME_NO_PERMISSION -> "NO_PERMISSION";
            case ANSWER_OUTCOME_NO_DATA -> "NO_DATA";
            case ANSWER_OUTCOME_NOT_SUPPORTED -> "NOT_SUPPORTED";
            case ANSWER_OUTCOME_OFF_TOPIC -> "OFF_TOPIC";
            case ANSWER_OUTCOME_UNSPECIFIED, UNRECOGNIZED ->
                throw Status.INTERNAL.withDescription("Resultado del asistente desconocido").asRuntimeException();
        };
    }
}
