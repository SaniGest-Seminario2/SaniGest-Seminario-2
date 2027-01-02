package com.sanigest.gateway.mappers.assistant;

import com.sanigest.contract.assistant.v1.AnswerOutcome;
import com.sanigest.contract.assistant.v1.AskResponse;
import com.sanigest.contract.assistant.v1.CapabilitiesResponse;
import com.sanigest.contract.assistant.v1.Suggestion;
import com.sanigest.gateway.dtos.assistant.AssistantBodies;

import io.grpc.Status;

import java.util.List;

/** Translates the assistant's gRPC contract to the public JSON, without protobuf prefixes. */
public final class AssistantRestMapper {

    private AssistantRestMapper() {}

    public static AssistantBodies.Capabilities toCapabilities(CapabilitiesResponse response) {
        return new AssistantBodies.Capabilities(response.getAvailable(), toSuggestions(response.getStartersList()),
            response.getTopicsList().stream()
                .map(topic -> new AssistantBodies.Topic(topic.getId(), topic.getName(),
                    toSuggestions(topic.getSuggestionsList())))
                .toList());
    }

    public static AssistantBodies.Answer toAnswer(AskResponse response) {
        return new AssistantBodies.Answer(response.getAnswer(), toOutcomeName(response.getOutcome()),
            response.getLinksList().stream()
            .map(answerLink -> new AssistantBodies.Link(answerLink.getLabel(), answerLink.getPath())).toList(),
            toSuggestions(response.getSuggestionsList()));
    }

    private static List<AssistantBodies.Suggestion> toSuggestions(List<Suggestion> suggestions) {
        return suggestions.stream()
            .map(suggestion -> new AssistantBodies.Suggestion(suggestion.getLabel(), suggestion.getPrompt(),
                suggestion.getComplete()))
            .toList();
    }

    private static String toOutcomeName(AnswerOutcome outcome) {
        return switch (outcome) {
            case ANSWER_OUTCOME_ANSWERED -> "ANSWERED";
            case ANSWER_OUTCOME_NO_PERMISSION -> "NO_PERMISSION";
            case ANSWER_OUTCOME_NO_DATA -> "NO_DATA";
            case ANSWER_OUTCOME_NOT_SUPPORTED -> "NOT_SUPPORTED";
            case ANSWER_OUTCOME_OFF_TOPIC -> "OFF_TOPIC";
            case ANSWER_OUTCOME_UNSPECIFIED, UNRECOGNIZED ->
                throw Status.INTERNAL.withDescription("Unknown assistant result").asRuntimeException();
        };
    }
}
