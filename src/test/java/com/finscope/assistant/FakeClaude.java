package com.finscope.assistant;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** A local stand-in for the Claude API that replays planned answers, so tests are free and need no key. */
public class FakeClaude implements AutoCloseable {
    private record Reply(int status, String type, String body) {}

    private final HttpServer server;
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    public final List<String> requests = new CopyOnWriteArrayList<>();

    public FakeClaude() {
        this(0);
    }

    FakeClaude(int port) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/v1/messages", this::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    public URI url() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    public void reset() {
        replies.clear();
        requests.clear();
    }

    public void says(String... parts) {
        var blocks = new StringBuilder(start(0, "{\"type\":\"text\",\"text\":\"\"}"));
        for (String part : parts) {
            blocks.append(delta(0, "{\"type\":\"text_delta\",\"text\":\"" + part.replace("\n", "\\n") + "\"}"));
        }
        stream(blocks + stop(0), "end_turn");
    }

    /** Takes pairs of tool name and JSON input. */
    public void callsTools(String... calls) {
        var blocks = new StringBuilder(start(0, "{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}")
                + delta(0, "{\"type\":\"signature_delta\",\"signature\":\"signed\"}") + stop(0));
        for (int i = 0; i < calls.length; i += 2) {
            int index = i / 2 + 1;
            blocks.append(start(index, "{\"type\":\"tool_use\",\"id\":\"toolu_%d\",\"name\":\"%s\",\"input\":{}}"
                    .formatted(index, calls[i])));
            blocks.append(delta(index, "{\"type\":\"input_json_delta\",\"partial_json\":\"%s\"}"
                    .formatted(calls[i + 1].replace("\"", "\\\""))));
            blocks.append(stop(index));
        }
        stream(blocks.toString(), "tool_use");
    }

    public void stops(String reason) {
        stream(start(0, "{\"type\":\"text\",\"text\":\"\"}") + delta(0, "{\"type\":\"text_delta\",\"text\":\"Well\"}")
                + stop(0), reason);
    }

    public void refusesWith(int status, String type, String message) {
        replies.add(new Reply(status, "application/json",
                "{\"type\":\"error\",\"error\":{\"type\":\"%s\",\"message\":\"%s\"}}".formatted(type, message)));
    }

    private void stream(String blocks, String stopReason) {
        replies.add(new Reply(200, "text/event-stream", event("message_start", """
                {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-6",\
                "content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":1}}}""")
                + blocks + event("message_delta", """
                {"type":"message_delta","delta":{"stop_reason":"%s","stop_sequence":null},"usage":{"output_tokens":5}}"""
                .formatted(stopReason)) + event("message_stop", "{\"type\":\"message_stop\"}")));
    }

    private static String start(int index, String block) {
        return event("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":%d,\"content_block\":%s}".formatted(index, block));
    }

    private static String delta(int index, String delta) {
        return event("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":%d,\"delta\":%s}".formatted(index, delta));
    }

    private static String stop(int index) {
        return event("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":%d}".formatted(index));
    }

    private static String event(String name, String data) {
        return "event: " + name + "\ndata: " + data + "\n\n";
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        Reply reply = replies.poll();
        if (reply == null) {
            reply = new Reply(400, "application/json",
                    "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":\"No reply planned\"}}");
        }
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", reply.type());
        exchange.sendResponseHeaders(reply.status(), body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
