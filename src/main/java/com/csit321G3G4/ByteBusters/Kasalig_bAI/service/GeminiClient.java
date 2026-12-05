package com.csit321G3G4.ByteBusters.Kasalig_bAI.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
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
 *
 * When the main model is out of quota or overloaded, the request goes once to the fallback model
 * (app.ai.fallback-model, a lighter model with its own quota), so students still get an answer.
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
    private final String fallbackModel;
    private final Duration timeout;
    private final HttpClient http;
    private final Map<String, Deque<Long>> recentCalls = new ConcurrentHashMap<>();

    public GeminiClient(ObjectMapper json,
            @Value("${app.ai.api-key:}") String apiKey,
            @Value("${app.ai.model:gemini-4-hydrogen}") String model,
            @Value("${app.ai.fallback-model:gemini-flash-lite-latest}") String fallbackModel,
            @Value("${app.ai.timeout:25s}") Duration timeout) {
        this.json = json;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model.trim();
        String fallback = fallbackModel == null ? "" : fallbackModel.trim();
        this.fallbackModel = fallback.equals(this.model) ? "" : fallback;
        this.timeout = timeout;
        // HTTP/1.1: a long wait (a study guide reading web pages) was dropped mid-answer over HTTP/2 in testing.
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();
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
        return call(system, userText, schema, temperature, timeout, false).json();
    }

    /**
     * Same, with a longer wait for a long answer (a study guide). Never shorter than the
     * configured timeout.
     */
    public JsonNode generateJson(String system, String userText, ObjectNode schema, double temperature, Duration wait) {
        return call(system, userText, schema, temperature, wait, false).json();
    }

    /**
     * Same, but Gemini may open the web pages whose URLs are written in userText (Gemini's URL
     * context tool: Google fetches the pages, not this server). The answer says which pages it
     * could read. Throws {@link Rejected} when Gemini refuses the request itself (for example a
     * model without the tool), so the caller can retry without web pages.
     */
    public UrlAnswer generateJsonReadingUrls(String system, String userText, ObjectNode schema, double temperature,
            Duration wait) {
        return call(system, userText, schema, temperature, wait, true);
    }

    /** json: Gemini's answer. urls: each page Gemini tried to open, and whether it could read it. */
    public record UrlAnswer(JsonNode json, Map<String, Boolean> urls) {
    }

    /** Gemini refused the request as invalid (4xx other than 429); retrying it unchanged fails too. */
    public static class Rejected extends ResponseStatusException {
        public Rejected() {
            super(HttpStatus.BAD_GATEWAY, "Kasalig AI is unavailable right now.");
        }
    }

    private UrlAnswer call(String system, String userText, ObjectNode schema, double temperature, Duration wait,
            boolean readUrls) {
        requireConfigured();
        Duration requestTimeout = wait != null && wait.compareTo(timeout) > 0 ? wait : timeout;
        ObjectNode req = json.createObjectNode();
        req.putObject("systemInstruction").putArray("parts").addObject().put("text", system);
        ObjectNode content = req.putArray("contents").addObject();
        content.put("role", "user");
        content.putArray("parts").addObject().put("text", userText);
        if (readUrls) {
            req.putArray("tools").addObject().putObject("url_context");
        }
        ObjectNode config = req.putObject("generationConfig");
        config.put("temperature", temperature);
        config.put("responseMimeType", "application/json");
        config.set("responseSchema", schema);

        String body = json.writeValueAsString(req);
        List<String> models = fallbackModel.isEmpty() ? List.of(model) : List.of(model, fallbackModel);
        try {
            HttpResponse<String> res = null;
            for (int i = 0; i < models.size(); i++) {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + models.get(i)
                                + ":generateContent"))
                        .timeout(requestTimeout)
                        .header("Content-Type", "application/json")
                        .header("x-goog-api-key", apiKey)
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
                try {
                    res = http.send(request, HttpResponse.BodyHandlers.ofString());
                    // "High demand" and server errors are usually gone a moment later: try once more.
                    if (res.statusCode() == 503 || res.statusCode() == 500) {
                        log.info("Gemini {} returned {}; retrying once.", models.get(i), res.statusCode());
                        Thread.sleep(1500);
                        res = http.send(request, HttpResponse.BodyHandlers.ofString());
                    }
                } catch (java.io.IOException ex) {
                    // A timeout or dropped connection: the fallback model may still answer.
                    if (i == models.size() - 1) {
                        throw ex;
                    }
                    log.warn("Gemini {} failed ({}); trying {}.", models.get(i), ex.toString(), models.get(i + 1));
                    continue;
                }
                boolean busy = res.statusCode() == 429 || res.statusCode() >= 500;
                if (!busy || i == models.size() - 1) {
                    break;
                }
                log.warn("Gemini {} returned {}; trying {}.", models.get(i), res.statusCode(), models.get(i + 1));
            }
            if (res.statusCode() == 429) {
                // The key's quota (the free tier allows only a few requests a minute). Retrying now would fail too.
                log.warn("Gemini quota exceeded: {}", abbreviate(res.body(), 300));
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Kasalig AI is busy right now. Try again in a minute.");
            }
            if (res.statusCode() >= 400 && res.statusCode() < 500) {
                log.warn("Gemini refused the request ({}): {}", res.statusCode(), abbreviate(res.body(), 500));
                throw new Rejected();
            }
            if (res.statusCode() != 200) {
                log.warn("Gemini returned {}: {}", res.statusCode(), abbreviate(res.body(), 500));
                throw unavailable();
            }
            JsonNode candidate = json.readTree(res.body()).path("candidates").path(0);
            StringBuilder text = new StringBuilder();
            candidate.path("content").path("parts").forEach(p -> {
                // Skip the model's thinking; keep only the answer.
                if (!p.path("thought").asBoolean(false)) {
                    text.append(p.path("text").asString(""));
                }
            });
            if (text.isEmpty()) {
                log.warn("Gemini returned no text: {}", abbreviate(res.body(), 500));
                throw unavailable();
            }
            Map<String, Boolean> urls = new LinkedHashMap<>();
            candidate.path("urlContextMetadata").path("urlMetadata").forEach(u -> urls.put(
                    u.path("retrievedUrl").asString(""),
                    "URL_RETRIEVAL_STATUS_SUCCESS".equals(u.path("urlRetrievalStatus").asString(""))));
            return new UrlAnswer(json.readTree(stripFences(text.toString())), urls);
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

    /** With tools on, Gemini sometimes wraps the JSON in a ```json fence. */
    private static String stripFences(String text) {
        String t = text.strip();
        if (t.startsWith("```")) {
            t = t.substring(t.indexOf('\n') + 1);
            int end = t.lastIndexOf("```");
            if (end >= 0) {
                t = t.substring(0, end);
            }
        }
        return t.strip();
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
