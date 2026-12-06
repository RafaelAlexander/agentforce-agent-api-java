package io.github.RafaelAlexander.agente_pedidos.chat;

/** Receives a streamed agent reply, independent of how it's delivered (SSE, WebSocket, test...). */
public interface ChatStreamListener {

    /** A fragment of the reply, to append to what's already shown. */
    void chunk(String text);

    /** Discard every fragment shown so far (the platform re-validated the reply). */
    void reset();

    /** The final, authoritative reply. Replace the streamed fragments with it. */
    void done(String fullText);
}
