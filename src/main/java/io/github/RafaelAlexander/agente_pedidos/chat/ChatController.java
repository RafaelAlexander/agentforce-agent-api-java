package io.github.RafaelAlexander.agente_pedidos.chat;

import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.ChatReply;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.MessageRequest;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.SessionStarted;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.StreamChunk;
import io.github.RafaelAlexander.agente_pedidos.chat.ChatDtos.StreamTurn;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.Principal;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/chat/sessions")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);
    private static final long STREAM_TIMEOUT_MS = Duration.ofMinutes(2).toMillis();

    private final ChatService chat;
    /** One cheap virtual thread per open stream: it blocks reading Salesforce's SSE. */
    private final ExecutorService streams = Executors.newVirtualThreadPerTaskExecutor();

    public ChatController(ChatService chat) {
        this.chat = chat;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SessionStarted start(Principal principal) {
        return chat.start(principal.getName());
    }

    @PostMapping("/{sessionId}/messages")
    public ChatReply send(Principal principal,
                          @PathVariable String sessionId,
                          @Valid @RequestBody MessageRequest request) {
        return chat.send(principal.getName(), sessionId, request.text());
    }

    /**
     * Streams the reply as SSE. Events sent to the client:
     *   chunk  {"text": "..."}  append to the screen
     *   reset  {}               clear what was shown
     *   done   {"reply": "..."} final text: replace the fragments with it
     *   error  {"detail": ...}  something failed mid-stream
     */
    @PostMapping(value = "/{sessionId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(Principal principal,
                             @PathVariable String sessionId,
                             @Valid @RequestBody MessageRequest request) {
        // Ownership check here, in the request thread: a foreign session gets a plain 404.
        StreamTurn turn = chat.prepareStream(principal.getName(), sessionId);
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);

        streams.execute(() -> {
            try {
                chat.stream(turn, request.text(), new ChatStreamListener() {
                    @Override
                    public void chunk(String text) {
                        send(emitter, "chunk", new StreamChunk(text));
                    }

                    @Override
                    public void reset() {
                        send(emitter, "reset", Map.of());
                    }

                    @Override
                    public void done(String fullText) {
                        send(emitter, "done", new ChatReply(fullText));
                    }
                });
                emitter.complete();
            } catch (UncheckedIOException e) {
                // The client closed the connection: nothing left to send.
                log.debug("Client disconnected from stream {}", sessionId);
                emitter.complete();
            } catch (RuntimeException e) {
                log.error("Streaming failed for session {}", sessionId, e);
                try {
                    send(emitter, "error", Map.of("detail", "The agent service returned an error"));
                } catch (UncheckedIOException ignored) {
                    // client already gone
                }
                emitter.complete();
            }
        });
        return emitter;
    }

    @DeleteMapping("/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(Principal principal, @PathVariable String sessionId) {
        chat.end(principal.getName(), sessionId);
    }

    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
