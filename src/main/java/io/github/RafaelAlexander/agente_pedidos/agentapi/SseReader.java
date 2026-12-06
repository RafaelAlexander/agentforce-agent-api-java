package io.github.RafaelAlexander.agente_pedidos.agentapi;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.function.Consumer;

/**
 * Minimal Server-Sent Events reader: calls {@code onData} once per event with its "data" payload.
 *
 * Format (one event):
 *   event: TEXT_CHUNK
 *   id: 123
 *   data: {"message":{...}}
 *   (blank line ends the event)
 *
 * We only need "data". "event:" is ignored on purpose: the Agent API sends TEXT_CHUNK / INFORM /
 * END_OF_TURN there, while the documented type lives in message.type inside the JSON.
 */
public final class SseReader {

    private SseReader() {
    }

    public static void read(BufferedReader reader, Consumer<String> onData) throws IOException {
        StringBuilder data = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {                 // end of event
                dispatch(data, onData);
            } else if (line.startsWith("data:")) {
                if (!data.isEmpty()) {
                    data.append('\n');            // multi-line data
                }
                data.append(stripOneLeadingSpace(line.substring(5)));
            }
            // "event:", "id:", "retry:" and ":" comments are ignored
        }
        dispatch(data, onData);                   // stream ended without a trailing blank line
    }

    private static void dispatch(StringBuilder data, Consumer<String> onData) {
        if (!data.isEmpty()) {
            onData.accept(data.toString());
            data.setLength(0);
        }
    }

    private static String stripOneLeadingSpace(String value) {
        return value.startsWith(" ") ? value.substring(1) : value;
    }
}
