package com.csit321G3G4.ByteBusters.Kasalig_bAI.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The one place that talks to Google Gemini. Every AI feature sends a system prompt, the user
 * content and a JSON schema, and gets back the parsed JSON object Gemini wrote.
 *
 * Failures never leak details to the browser: 503 when no key is set, 429 past a student's
 * hourly limit, 502 for anything Gemini does wrong. The callers' frontends fall back to their
 * non-AI behaviour on any of these.
 */
@Component
public class GeminiClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);

    /** Language codes the app uses, as Gemini should write them. */
    public static final Map<String, String> LANGUAGES = Map.of(
            "en", "simple English", "fil", "simple Filipino (Tagalog)", "ceb", "simple Cebuano (Bisaya)");

    private final ObjectMapper json;
    private final String apiKey;
    private final String model;
    private final Duration timeout;
    private final HttpClient http;
    private final Map<String, Deque<Long>> recentCalls = new ConcurrentHashMap<>();

    public GeminiClient(ObjectMapper json,
            @Value("${app.ai.api-key:}") String apiKey,
            @Value("${app.ai.model:gemini-4-hydrogen}") String model,
            @Value("${app.ai.timeout:25s}") Duration timeout) {
        this.json = json;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model.trim();
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    public String model() {
        return model;
    }

    public ObjectMapper json() {
        return json;
    }

    /** The language name for a code, English when unknown. */
    public static String language(String code) {
        return LANGUAGES.getOrDefault(code == null ? "en" : code, LANGUAGES.get("en"));
    }

    /** Fails with 503 when no key is set, before any other work is done. */
    public void requireConfigured() {
        if (apiKey.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Kasalig AI is not set up. Add GEMINI_API_KEY to the backend's .env file.");
        }
    }

    /**
     * Counts one call for this student in this feature and fails with 429 past the hourly limit.
     * In memory, so it resets when the server restarts; enough to stop one account draining the key.
     */
    public void checkRate(String feature, int studentId, int perHour) {
        long now = System.currentTimeMillis();
        Deque<Long> calls = recentCalls.computeIfAbsent(feature + ":" + studentId, k -> new ArrayDeque<>());
        synchronized (calls) {
            while (!calls.isEmpty() && now - calls.peekFirst() > 3_600_000L) {
                calls.pollFirst();
            }
            if (calls.size() >= perHour) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "You have used Kasalig AI a lot this hour. Try again later.");
            }
            calls.addLast(now);
        }
    }

    /** Sends one request and returns the JSON object Gemini answered with (shaped by schema). */
    public JsonNode generateJson(String system, String userText, ObjectNode schema, double temperature) {
        requireConfigured();
        ObjectNode req = json.createObjectNode();
        req.putObject("systemInstruction").putArray("parts").addObject().put("text", system);
        ObjectNode content = req.putArray("contents").addObject();
        content.put("role", "user");
        content.putArray("parts").addObject().put("text", userText);
        ObjectNode config = req.putObject("generationConfig");
        config.put("temperature", temperature);
        config.put("responseMimeType", "application/json");
        config.set("responseSchema", schema);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(req)))
                .build();
        try {
            HttpResponse<String> res = http.send(request, HttpResponse.BodyHandlers.ofString());
            // "High demand" and server errors are usually gone a moment later: try once more.
            if (res.statusCode() == 503 || res.statusCode() == 500) {
                log.info("Gemini returned {}; retrying once.", res.statusCode());
                Thread.sleep(1500);
                res = http.send(request, HttpResponse.BodyHandlers.ofString());
            }
            if (res.statusCode() == 429) {
                // The key's quota (the free tier allows only a few requests a minute). Retrying now would fail too.
                log.warn("Gemini quota exceeded: {}", abbreviate(res.body(), 300));
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Kasalig AI is busy right now. Try again in a minute.");
            }
            if (res.statusCode() != 200) {
                log.warn("Gemini returned {}: {}", res.statusCode(), abbreviate(res.body(), 500));
                throw unavailable();
            }
            StringBuilder text = new StringBuilder();
            json.readTree(res.body()).path("candidates").path(0).path("content").path("parts")
                    .forEach(p -> text.append(p.path("text").asString("")));
            if (text.isEmpty()) {
                log.warn("Gemini returned no text: {}", abbreviate(res.body(), 500));
                throw unavailable();
            }
            return json.readTree(text.toString());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Gemini call failed: {}", ex.toString());
            throw unavailable();
        }
    }

    /* ---------- Schema helpers (Gemini's OpenAPI subset) ---------- */

    public ObjectNode object(String... required) {
        ObjectNode node = json.createObjectNode().put("type", "OBJECT");
        node.putObject("properties");
        ArrayNode req = node.putArray("required");
        for (String r : required) {
            req.add(r);
        }
        return node;
    }

    public static ObjectNode prop(ObjectNode object, String name, String type) {
        return ((ObjectNode) object.get("properties")).putObject(name).put("type", type);
    }

    /* ---------- Text helpers ---------- */

    /** Trimmed, never null, at most max characters. */
    public static String text(String s, int max) {
        String t = s == null ? "" : s.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    public static String abbreviate(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max) + "…";
    }

    public static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Kasalig AI is unavailable right now.");
    }
}
