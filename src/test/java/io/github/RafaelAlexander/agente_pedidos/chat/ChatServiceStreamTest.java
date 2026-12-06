package io.github.RafaelAlexander.agente_pedidos.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.RafaelAlexander.agente_pedidos.agentapi.AgentApiClient;
import io.github.RafaelAlexander.agente_pedidos.agentapi.AgentApiDtos.AgentMessage;
import io.github.RafaelAlexander.agente_pedidos.agentapi.AgentApiDtos.AgentResponse;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.StreamTurn;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatExceptions.SessionNotFoundException;
import io.github.RafaelAlexander.agente_pedidos.config.CustomerProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChatServiceStreamTest {

    private AgentApiClient agent;
    private ChatService chat;
    private RecordingListener listener;

    @BeforeEach
    void setUp() {
        agent = mock(AgentApiClient.class);
        chat = new ChatService(agent, new SessionRegistry(), new CustomerProperties(Map.of("alice", "003A")));
        listener = new RecordingListener();
        when(agent.startSession(anyString()))
                .thenReturn(new AgentResponse("s1", List.of(new AgentMessage("Inform", "Hi"))));
        chat.start("alice");
    }

    /** Makes the mocked Agent API emit these events, in order, to the stream consumer. */
    @SuppressWarnings("unchecked")
    private void agentStreams(AgentMessage... events) {
        doAnswer(invocation -> {
            Consumer<AgentMessage> onEvent = invocation.getArgument(3);
            for (AgentMessage event : events) {
                onEvent.accept(event);
            }
            return null;
        }).when(agent).streamMessage(anyString(), anyLong(), anyString(), any(Consumer.class));
    }

    @Test
    void forwardsChunksInOrderAndFinishesWithTheInformText() {
        // Real behavior: chunks carry markdown, the final Inform text is cleaned.
        agentStreams(
                new AgentMessage("TextChunk", "Order 100 status: "),
                new AgentMessage("TextChunk", "**Draft**."),
                new AgentMessage("Inform", "Order 100 status: Draft."),
                new AgentMessage("EndOfTurn", null));

        StreamTurn turn = chat.prepareStream("alice", "s1");
        chat.stream(turn, "status?", listener);

        assertThat(listener.events).containsExactly(
                "chunk:Order 100 status: ",
                "chunk:**Draft**.",
                "done:Order 100 status: Draft.");
    }

    @Test
    void validationFailureResetsWhatWasShown() {
        agentStreams(
                new AgentMessage("TextChunk", "wrong text"),
                new AgentMessage("ValidationFailureChunk", null),
                new AgentMessage("TextChunk", "right text"),
                new AgentMessage("EndOfTurn", null));

        chat.stream(chat.prepareStream("alice", "s1"), "status?", listener);

        assertThat(listener.events).containsExactly(
                "chunk:wrong text", "reset", "chunk:right text", "done:right text");
    }

    @Test
    void withoutInformTheFinalTextIsTheJoinedChunks() {
        agentStreams(
                new AgentMessage("ProgressIndicator", "Working on it"),
                new AgentMessage("TextChunk", "Hello "),
                new AgentMessage("TextChunk", "there"));

        chat.stream(chat.prepareStream("alice", "s1"), "hi", listener);

        assertThat(listener.events).containsExactly("chunk:Hello ", "chunk:there", "done:Hello there");
    }

    @Test
    void anotherUserCannotStreamToTheSessionAndTheAgentIsNeverCalled() {
        assertThatThrownBy(() -> chat.prepareStream("bob", "s1"))
                .isInstanceOf(SessionNotFoundException.class);

        verify(agent, never()).streamMessage(anyString(), anyLong(), anyString(), any());
    }

    @Test
    void streamingUsesTheNextSequenceId() {
        agentStreams(new AgentMessage("EndOfTurn", null));

        chat.stream(chat.prepareStream("alice", "s1"), "first", listener);
        chat.stream(chat.prepareStream("alice", "s1"), "second", listener);

        verify(agent).streamMessage(eq("s1"), eq(1L), eq("first"), any());
        verify(agent).streamMessage(eq("s1"), eq(2L), eq("second"), any());
    }

    private static final class RecordingListener implements ChatStreamListener {
        final List<String> events = new ArrayList<>();

        @Override
        public void chunk(String text) {
            events.add("chunk:" + text);
        }

        @Override
        public void reset() {
            events.add("reset");
        }

        @Override
        public void done(String fullText) {
            events.add("done:" + fullText);
        }
    }
}
