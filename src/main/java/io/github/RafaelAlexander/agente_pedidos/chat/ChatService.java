package io.github.RafaelAlexander.agente_pedidos.chat;

import io.github.RafaelAlexander.agente_pedidos.agentapi.AgentApiClient;
import io.github.RafaelAlexander.agente_pedidos.agentapi.AgentApiDtos.AgentMessage;
import io.github.RafaelAlexander.agente_pedidos.agentapi.AgentApiDtos.AgentResponse;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.ChatReply;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.SessionStarted;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.StreamTurn;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatExceptions.CustomerNotLinkedException;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatExceptions.SessionNotFoundException;
import io.github.RafaelAlexander.agente_pedidos.config.CustomerProperties;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class ChatService {

    private final AgentApiClient agent;
    private final SessionRegistry registry;
    private final CustomerProperties customers;

    public ChatService(AgentApiClient agent, SessionRegistry registry, CustomerProperties customers) {
        this.agent = agent;
        this.registry = registry;
        this.customers = customers;
    }

    /** The contactId comes from the authenticated user, never from the client's request. */
    public SessionStarted start(String username) {
        String contactId = customers.customers().get(username);
        if (contactId == null) {
            throw new CustomerNotLinkedException(username);
        }
        AgentResponse response = agent.startSession(contactId);
        registry.register(response.sessionId(), username);
        return new SessionStarted(response.sessionId(), joinMessages(response));
    }

    public ChatReply send(String username, String sessionId, String text) {
        long sequenceId = registry.nextSequence(sessionId, username)
                .orElseThrow(SessionNotFoundException::new);
        return new ChatReply(joinMessages(agent.sendMessage(sessionId, sequenceId, text)));
    }

    /**
     * Ownership check for a streamed message. Runs BEFORE the stream opens, so a foreign or unknown
     * session gets a normal 404 instead of an SSE stream.
     */
    public StreamTurn prepareStream(String username, String sessionId) {
        long sequenceId = registry.nextSequence(sessionId, username)
                .orElseThrow(SessionNotFoundException::new);
        return new StreamTurn(sessionId, sequenceId);
    }

    /**
     * Streams the agent's reply. TextChunk fragments go out as they arrive; the Inform message is the
     * final text (the platform may clean it, e.g. remove markdown), so it's sent at the end via done().
     */
    public void stream(StreamTurn turn, String text, ChatStreamListener listener) {
        StringBuilder streamed = new StringBuilder();
        String[] finalText = {null};

        agent.streamMessage(turn.sessionId(), turn.sequenceId(), text, event -> {
            String type = event.type() == null ? "" : event.type();
            switch (type) {
                case "TextChunk" -> {
                    if (event.message() != null) {
                        streamed.append(event.message());
                        listener.chunk(event.message());
                    }
                }
                case "ValidationFailureChunk" -> {
                    streamed.setLength(0);
                    listener.reset();
                }
                case "Inform" -> finalText[0] = event.message();
                default -> {
                    // ProgressIndicator, EndOfTurn and unknown types: nothing to show
                }
            }
        });

        listener.done(finalText[0] != null ? finalText[0] : streamed.toString());
    }

    public void end(String username, String sessionId) {
        if (!registry.remove(sessionId, username)) {
            throw new SessionNotFoundException();
        }
        agent.endSession(sessionId);
    }

    private static String joinMessages(AgentResponse response) {
        if (response == null || response.messages() == null) {
            return "";
        }
        return response.messages().stream()
                .map(AgentMessage::message)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
    }
}
