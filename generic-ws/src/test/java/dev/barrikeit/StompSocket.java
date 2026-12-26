package dev.barrikeit;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A STOMP client that sends any frame and shows exactly what comes back. */
class StompSocket implements WebSocket.Listener, AutoCloseable {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();

  private final BlockingQueue<String> received = new LinkedBlockingQueue<>();
  private final StringBuilder partial = new StringBuilder();
  private final WebSocket socket;

  StompSocket(int port, String origin) {
    socket =
        CLIENT
            .newWebSocketBuilder()
            .header("Origin", origin)
            .subprotocols("v12.stomp")
            .buildAsync(URI.create("ws://localhost:" + port + "/api/v1/ws"), this)
            .join();
  }

  /** Headers are written as {@code name:value}. */
  StompSocket send(String command, String body, String... headers) {
    StringBuilder frame = new StringBuilder(command).append('\n');
    for (String header : headers) frame.append(header).append('\n');
    return raw(frame.append('\n').append(body).append('\0').toString());
  }

  StompSocket raw(String text) {
    socket.sendText(text, true).join();
    return this;
  }

  /** The next frame, or {@code CLOSED <status> <reason>}. Null if nothing arrives. */
  String next(long millis) throws InterruptedException {
    return received.poll(millis, TimeUnit.MILLISECONDS);
  }

  String next() throws InterruptedException {
    return next(5000);
  }

  @Override
  public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
    partial.append(data);
    if (last) {
      if (!partial.toString().isBlank()) received.add(partial.toString()); // not a heartbeat
      partial.setLength(0);
    }
    webSocket.request(1);
    return null;
  }

  @Override
  public CompletionStage<?> onClose(WebSocket webSocket, int status, String reason) {
    received.add("CLOSED " + status + " " + reason);
    return null;
  }

  @Override
  public void close() {
    socket.abort();
  }
}
