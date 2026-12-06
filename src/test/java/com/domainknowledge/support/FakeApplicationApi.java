package com.domainknowledge.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A API da aplicação, falsa, pros testes da avaliação: um servidor HTTP do
 * JDK numa porta livre que responde o roteiro de cada rota, em ordem, e
 * repete a última resposta quando o roteiro acaba.
 */
public final class FakeApplicationApi implements AutoCloseable {

    /** Uma resposta do roteiro. */
    public record Reply(int status, String body, Map<String, String> headers) {
    }

    /** Uma requisição recebida, com o primeiro valor de cada cabeçalho. */
    public record Received(String route, Map<String, String> headers, String body) {
    }

    private final HttpServer server;
    private final Map<String, Deque<Reply>> script = new ConcurrentHashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();

    private FakeApplicationApi(HttpServer server) {
        this.server = server;
        server.createContext("/", this::handle);
        server.start();
    }

    public static FakeApplicationApi start() {
        try {
            return new FakeApplicationApi(HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public URI uri() {
        return URI.create("http://localhost:" + server.getAddress().getPort());
    }

    /** {@code route} é o método e o caminho: {@code "POST /v1/search"}. */
    public FakeApplicationApi reply(String route, int status, String body) {
        return reply(route, status, body, Map.of());
    }

    public FakeApplicationApi reply(String route, int status, String body, Map<String, String> headers) {
        script.computeIfAbsent(route, key -> new ArrayDeque<>()).add(new Reply(status, body, headers));
        return this;
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public List<Received> received(String route) {
        return received.stream().filter(request -> request.route().equals(route)).toList();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        Map<String, String> headers = new ConcurrentHashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(), values.getFirst()));
        received.add(new Received(route, headers,
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));

        Reply reply = next(route);
        reply.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private synchronized Reply next(String route) {
        Deque<Reply> replies = script.get(route);
        if (replies == null || replies.isEmpty()) {
            return new Reply(404, "{\"title\":\"Rota sem roteiro\",\"detail\":\"" + route + "\"}", Map.of());
        }
        return replies.size() == 1 ? replies.peek() : replies.poll();
    }
}
