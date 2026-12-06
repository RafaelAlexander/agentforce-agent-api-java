package io.github.RafaelAlexander.agente_pedidos.agentapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SseReaderTest {

    /** Trimmed from a real Agent API response. */
    private static final String REAL_STREAM = """
            event: TEXT_CHUNK
            id: 1796527632039-REQ
            data: {"offset":0,"message":{"type":"TextChunk","offset":0,"message":"Order "}}

            event: TEXT_CHUNK
            id: 1796527632039-REQ
            data: {"offset":1,"message":{"type":"TextChunk","offset":1,"message":"100 "}}

            event: INFORM
            id: 1796527632039-REQ
            data: {"offset":0,"message":{"type":"Inform","message":"Order 100 status: Draft."}}

            event: END_OF_TURN
            id: 1796527632039-REQ
            data: {"offset":0,"message":{"type":"EndOfTurn"}}

            """;

    private static List<String> readAll(String stream) throws IOException {
        List<String> events = new ArrayList<>();
        SseReader.read(new BufferedReader(new StringReader(stream)), events::add);
        return events;
    }

    @Test
    void readsOneDataPayloadPerEventInOrder() throws IOException {
        List<String> events = readAll(REAL_STREAM);

        assertThat(events).hasSize(4);
        assertThat(events.get(0)).contains("\"message\":\"Order \"");
        assertThat(events.get(2)).contains("\"type\":\"Inform\"");
        assertThat(events.get(3)).contains("\"type\":\"EndOfTurn\"");
    }

    @Test
    void ignoresEventIdAndCommentLines() throws IOException {
        List<String> events = readAll("""
                : this is a comment
                event: X
                id: 1
                retry: 1000
                data: hello

                """);

        assertThat(events).containsExactly("hello");
    }

    @Test
    void joinsMultiLineData() throws IOException {
        List<String> events = readAll("data: line 1\ndata: line 2\n\n");

        assertThat(events).containsExactly("line 1\nline 2");
    }

    @Test
    void dispatchesLastEventWithoutTrailingBlankLine() throws IOException {
        assertThat(readAll("data: last")).containsExactly("last");
    }

    @Test
    void keepsSpacesInsideData() throws IOException {
        // Only ONE leading space after "data:" is part of the syntax.
        assertThat(readAll("data:  two spaces\n\n")).containsExactly(" two spaces");
    }
}
