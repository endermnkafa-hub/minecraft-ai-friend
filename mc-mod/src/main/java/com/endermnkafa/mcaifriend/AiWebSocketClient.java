package com.endermnkafa.mcaifriend;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

public class AiWebSocketClient {
    private static final Logger LOGGER = LogUtils.getLogger();

    @FunctionalInterface
    public interface AiReplyHandler {
        void onReply(String aiName, String reply, List<JsonObject> steps);
    }

    private final URI serverUri;
    private final HttpClient httpClient;
    private final AiReplyHandler replyHandler;
    private final AtomicBoolean connecting = new AtomicBoolean(false);
    private volatile WebSocket webSocket;

    public AiWebSocketClient(String wsUrl, AiReplyHandler replyHandler) {
        this.serverUri = URI.create(wsUrl);
        this.replyHandler = replyHandler;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public boolean isConnected() {
        WebSocket ws = this.webSocket;
        return ws != null && !ws.isOutputClosed() && !ws.isInputClosed();
    }

    public void connectAsync() {
        if (isConnected() || !connecting.compareAndSet(false, true)) return;
        httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(serverUri, new Listener())
                .whenComplete((ws, err) -> {
                    connecting.set(false);
                    if (err != null) {
                        this.webSocket = null;
                    } else {
                        this.webSocket = ws;
                        LOGGER.info("[McAiFriend] AI sunucusuna baglanildi.");
                    }
                });
    }

    public void disconnect() {
        WebSocket ws = this.webSocket;
        this.webSocket = null;
        if (ws != null) {
            try { ws.sendClose(WebSocket.NORMAL_CLOSURE, "Server stopping"); } catch (Exception ignored) {}
        }
    }

    public boolean sendPlayerChat(String sender, String message, JsonObject gameContext) {
        if (!isConnected()) { connectAsync(); return false; }
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "player_chat");
        payload.addProperty("sender", sender);
        payload.addProperty("message", message);
        if (gameContext != null) payload.add("game_context", gameContext);
        return sendRaw(payload);
    }

    public boolean sendGameEvent(String eventName, String detail, JsonObject gameContext) {
        if (!isConnected()) return false;
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "game_event");
        payload.addProperty("event", eventName);
        payload.addProperty("detail", detail);
        if (gameContext != null) payload.add("game_context", gameContext);
        return sendRaw(payload);
    }

    public boolean sendAutonomyTick(JsonObject gameContext) {
        if (!isConnected()) return false;
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "autonomy_tick");
        if (gameContext != null) payload.add("game_context", gameContext);
        return sendRaw(payload);
    }

    public boolean sendActionResult(boolean success, String detail, JsonObject gameContext) {
        if (!isConnected()) return false;
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "action_result");
        payload.addProperty("success", success);
        payload.addProperty("detail", detail);
        if (gameContext != null) payload.add("game_context", gameContext);
        return sendRaw(payload);
    }

    private boolean sendRaw(JsonObject payload) {
        try {
            webSocket.sendText(payload.toString(), true);
            return true;
        } catch (Exception e) {
            this.webSocket = null;
            return false;
        }
    }

    private class Listener implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();
        @Override public void onOpen(WebSocket ws) { ws.request(1); }
        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String fullText = buffer.toString();
                buffer.setLength(0);
                handleIncoming(fullText);
            }
            ws.request(1);
            return null;
        }
        @Override public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) { webSocket = null; return null; }
        @Override public void onError(WebSocket ws, Throwable error) { webSocket = null; }
    }

    private void handleIncoming(String jsonText) {
        try {
            JsonObject obj = JsonParser.parseString(jsonText).getAsJsonObject();
            String type = obj.has("type") ? obj.get("type").getAsString() : "";
            if ("ai_chat".equals(type)) {
                String aiName = obj.has("ai_name") ? obj.get("ai_name").getAsString() : "Kaya";
                String reply = obj.has("reply") ? obj.get("reply").getAsString() : "";
                List<JsonObject> steps = new ArrayList<>();
                if (obj.has("steps") && obj.get("steps").isJsonArray()) {
                    JsonArray arr = obj.getAsJsonArray("steps");
                    for (JsonElement el : arr) {
                        if (el.isJsonObject()) steps.add(el.getAsJsonObject());
                    }
                }
                if (!reply.isEmpty() || !steps.isEmpty()) {
                    replyHandler.onReply(aiName, reply, steps);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[McAiFriend] Gelen JSON islenemedi: {}", e.getMessage());
        }
    }
}
