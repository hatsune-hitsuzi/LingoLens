package com.hatsune.lingolens.infrastructure.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.hatsune.lingolens.config.LingoLensLlmProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.awt.image.BufferedImage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * LLM client for Gemini-native visual grounding and OpenAI-compatible word
 * enrichment. The caller owns prompt design and JSON interpretation.
 *
 * @author hatsune_hitsuzi
 * @since 2026-06-15
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LingoLensLlmClient {

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();

    private final LingoLensLlmProperties properties;

    public boolean available() {
        return properties.enrichmentAvailable();
    }

    public JSONObject completeJson(String systemPrompt, String userPrompt) {
        return completeJson(systemPrompt, userPrompt, null);
    }

    public JSONObject completeJson(String systemPrompt, String userPrompt, String imageUrl) {
        if (!properties.enrichmentAvailable()) {
            log.warn("llm enrichment request skipped, enabled={}, endpointConfigured={}, authorizationConfigured={}",
                    properties.isEnabled(),
                    StringUtils.hasText(properties.enrichmentEndpoint()),
                    StringUtils.hasText(properties.enrichmentAuthorizationHeader()));
            return null;
        }
        try {
            JSONObject request = buildRequest(
                    systemPrompt,
                    userPrompt,
                    imageUrl,
                    properties.enrichmentModel(),
                    properties.enrichmentMaxTokens(),
                    properties.enrichmentTemperature(),
                    false);
            Instant start = Instant.now();
            log.info("llm enrichment request start, model={}, endpoint={}, stream={}, imagePresent={}, maxTokens={}, temperature={}, systemPromptLength={}, userPromptLength={}",
                    properties.enrichmentModel(),
                    properties.enrichmentEndpoint(),
                    request.getBooleanValue("stream"),
                    StringUtils.hasText(imageUrl),
                    requestMaxTokens(request),
                    request.getDouble("temperature"),
                    safeLength(systemPrompt),
                    safeLength(userPrompt));
            HttpRequest httpRequest = requestBuilder(
                    properties.enrichmentEndpoint(),
                    "application/json",
                    properties.enrichmentAuthorizationHeader())
                    .timeout(Duration.ofSeconds(normalizeTimeout(properties.getRequestTimeoutSeconds(), 90)))
                    .POST(HttpRequest.BodyPublishers.ofString(request.toJSONString()))
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            long elapsedMillis = Duration.between(start, Instant.now()).toMillis();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("llm enrichment request failed, status={}, elapsedMillis={}, body={}",
                        response.statusCode(), elapsedMillis, response.body());
                return null;
            }
            JSONObject parsed = parseChatJson(response.body());
            log.info("llm enrichment request success, status={}, elapsedMillis={}, contentSnippet={}",
                    response.statusCode(), elapsedMillis, snippet(chatContent(response.body())));
            return parsed;
        } catch (Exception e) {
            log.warn("llm enrichment request failed", e);
            return null;
        }
    }

    public JSONArray completeJsonArray(String systemPrompt, String userPrompt, String imageUrl) {
        if (!properties.groundingAvailable()) {
            log.warn("llm grounding request skipped, enabled={}, endpointConfigured={}, authorizationConfigured={}",
                    properties.isEnabled(),
                    StringUtils.hasText(properties.groundingEndpoint()),
                    StringUtils.hasText(properties.groundingAuthorizationHeader()));
            return new JSONArray();
        }
        if (properties.geminiGrounding()) {
            return parseGroundingContent(completeGeminiGrounding(systemPrompt, userPrompt, imageUrl));
        }
        try {
            JSONObject request = buildRequest(
                    systemPrompt,
                    userPrompt,
                    imageUrl,
                    properties.groundingModel(),
                    properties.groundingMaxTokens(),
                    properties.groundingTemperature(),
                    false);
            request.put("response_format", Map.of("type", "json_object"));
            request.put("stream", false);
            Instant start = Instant.now();
            log.info("llm grounding request start, model={}, endpoint={}, imagePresent={}, maxTokens={}, temperature={}, systemPromptLength={}, userPromptLength={}",
                    properties.groundingModel(),
                    properties.groundingEndpoint(),
                    StringUtils.hasText(imageUrl),
                    requestMaxTokens(request),
                    request.getDouble("temperature"),
                    safeLength(systemPrompt),
                    safeLength(userPrompt));
            HttpRequest httpRequest = requestBuilder(
                    properties.groundingEndpoint(),
                    "application/json",
                    properties.groundingAuthorizationHeader())
                    .timeout(Duration.ofSeconds(normalizeTimeout(properties.getRequestTimeoutSeconds(), 90)))
                    .POST(HttpRequest.BodyPublishers.ofString(request.toJSONString()))
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            long elapsedMillis = Duration.between(start, Instant.now()).toMillis();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("llm grounding request failed, status={}, elapsedMillis={}, body={}",
                        response.statusCode(), elapsedMillis, response.body());
                return new JSONArray();
            }
            String content = chatContent(response.body());
            JSONArray parsed = parseChatJsonArray(response.body());
            log.info("llm grounding request success, status={}, elapsedMillis={}, parsedCount={}, contentSnippet={}",
                    response.statusCode(), elapsedMillis, parsed.size(), snippet(content));
            if (!StringUtils.hasText(content)) {
                log.warn("llm grounding response content empty, rawBodySnippet={}", snippet(response.body()));
            }
            return parsed;
        } catch (Exception e) {
            log.warn("llm grounding request failed", e);
            return new JSONArray();
        }
    }

    public void completeTextLineStream(String systemPrompt,
                                       String userPrompt,
                                       String imageUrl,
                                       Consumer<String> onLine) {
        if (!properties.groundingAvailable() || onLine == null) {
            log.warn("llm stream request skipped, enabled={}, endpointConfigured={}, authorizationConfigured={}, hasLineConsumer={}",
                    properties.isEnabled(),
                    StringUtils.hasText(properties.groundingEndpoint()),
                    StringUtils.hasText(properties.groundingAuthorizationHeader()),
                    onLine != null);
            return;
        }
        if (properties.geminiGrounding()) {
            emitGeminiTextLines(systemPrompt, userPrompt, imageUrl, onLine);
            return;
        }
        try {
            JSONObject request = buildStreamRequest(
                    systemPrompt,
                    userPrompt,
                    imageUrl,
                    properties.groundingModel(),
                    properties.groundingMaxTokens(),
                    properties.groundingTemperature());
            log.info("llm stream request start, model={}, endpoint={}, imagePresent={}, systemPromptLength={}, userPromptLength={}",
                    properties.groundingModel(),
                    properties.groundingEndpoint(),
                    StringUtils.hasText(imageUrl),
                    safeLength(systemPrompt),
                    safeLength(userPrompt));
            HttpRequest httpRequest = requestBuilder(
                    properties.groundingEndpoint(),
                    "text/event-stream",
                    properties.groundingAuthorizationHeader())
                    .timeout(Duration.ofSeconds(normalizeTimeout(properties.getStreamTimeoutSeconds(), 90)))
                    .POST(HttpRequest.BodyPublishers.ofString(request.toJSONString()))
                    .build();
            HttpResponse<InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("llm stream request failed, status={}", response.statusCode());
                return;
            }
            streamSseContentLines(response.body(), onLine);
        } catch (Exception e) {
            log.warn("llm stream request failed", e);
        }
    }

    public void completeGroundingJsonLineStream(String systemPrompt,
                                                String userPrompt,
                                                String imageUrl,
                                                Consumer<String> onLine) {
        if (!properties.groundingAvailable() || onLine == null) {
            log.warn("llm grounding stream request skipped, enabled={}, endpointConfigured={}, authorizationConfigured={}, hasLineConsumer={}",
                    properties.isEnabled(),
                    StringUtils.hasText(properties.groundingEndpoint()),
                    StringUtils.hasText(properties.groundingAuthorizationHeader()),
                    onLine != null);
            return;
        }
        if (properties.geminiGrounding()) {
            emitGeminiGroundingLines(systemPrompt, userPrompt, imageUrl, onLine);
            return;
        }
        try {
            JSONObject request = buildRequest(
                    systemPrompt,
                    userPrompt,
                    imageUrl,
                    properties.groundingModel(),
                    properties.groundingMaxTokens(),
                    properties.groundingTemperature(),
                    true);
            request.remove("response_format");
            log.info("llm grounding stream request start, model={}, endpoint={}, imagePresent={}, maxTokens={}, temperature={}, systemPromptLength={}, userPromptLength={}",
                    properties.groundingModel(),
                    properties.groundingEndpoint(),
                    StringUtils.hasText(imageUrl),
                    requestMaxTokens(request),
                    request.getDouble("temperature"),
                    safeLength(systemPrompt),
                    safeLength(userPrompt));
            HttpRequest httpRequest = requestBuilder(
                    properties.groundingEndpoint(),
                    "text/event-stream",
                    properties.groundingAuthorizationHeader())
                    .timeout(Duration.ofSeconds(normalizeTimeout(properties.getStreamTimeoutSeconds(), 90)))
                    .POST(HttpRequest.BodyPublishers.ofString(request.toJSONString()))
                    .build();
            HttpResponse<InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("llm grounding stream request failed, status={}", response.statusCode());
                return;
            }
            streamSseContentLines(response.body(), onLine);
        } catch (Exception e) {
            log.warn("llm grounding stream request failed", e);
        }
    }

    /**
     * Grounding request with several images sent together, for example an
     * annotated full frame plus a zoomed crop. Gemini receives every image in
     * order; other providers only support one image and receive the first.
     */
    public void completeGroundingJsonLineStream(String systemPrompt,
                                                String userPrompt,
                                                List<String> imageReferences,
                                                Consumer<String> onLine) {
        List<String> references = imageReferences == null
                ? List.of()
                : imageReferences.stream().filter(StringUtils::hasText).toList();
        if (references.size() <= 1 || !properties.geminiGrounding() || !properties.groundingAvailable()) {
            completeGroundingJsonLineStream(
                    systemPrompt,
                    userPrompt,
                    references.isEmpty() ? null : references.get(0),
                    onLine);
            return;
        }
        if (onLine == null) {
            return;
        }
        JSONArray items = parseGroundingContent(completeGeminiGrounding(systemPrompt, userPrompt, references));
        for (int index = 0; index < items.size(); index++) {
            JSONObject item = items.getJSONObject(index);
            if (item != null) {
                onLine.accept(item.toJSONString());
            }
        }
    }

    private void emitGeminiGroundingLines(String systemPrompt,
                                          String userPrompt,
                                          String imageUrl,
                                          Consumer<String> onLine) {
        JSONArray items = parseGroundingContent(completeGeminiGrounding(systemPrompt, userPrompt, imageUrl));
        for (int index = 0; index < items.size(); index++) {
            JSONObject item = items.getJSONObject(index);
            if (item != null) {
                onLine.accept(item.toJSONString());
            }
        }
    }

    private void emitGeminiTextLines(String systemPrompt,
                                     String userPrompt,
                                     String imageUrl,
                                     Consumer<String> onLine) {
        String content = stripJsonFence(completeGeminiGrounding(systemPrompt, userPrompt, imageUrl));
        for (String line : content.split("\\R")) {
            if (StringUtils.hasText(line)) {
                onLine.accept(line.trim());
            }
        }
    }

    private String completeGeminiGrounding(String systemPrompt, String userPrompt, String imageUrl) {
        return completeGeminiGrounding(systemPrompt, userPrompt, java.util.Collections.singletonList(imageUrl));
    }

    private String completeGeminiGrounding(String systemPrompt, String userPrompt, List<String> imageReferences) {
        try {
            List<GeminiImage> images = new java.util.ArrayList<>();
            for (String imageReference : imageReferences) {
                images.add(loadGeminiImage(imageReference));
            }
            int imageBytes = images.stream().mapToInt(GeminiImage::byteLength).sum();
            LinkedHashSet<String> models = new LinkedHashSet<>();
            models.add(normalizeGeminiModel(properties.groundingModel()));
            models.add(normalizeGeminiModel(properties.getGroundingFallbackModel()));
            for (String model : models) {
                if (!StringUtils.hasText(model)) {
                    continue;
                }
                JSONObject request = buildGeminiRequest(systemPrompt, userPrompt, images);
                String endpoint = geminiEndpoint(model);
                Instant start = Instant.now();
                log.info("gemini grounding request start, model={}, endpoint={}, imageCount={}, imageBytes={}, maxTokens={}, temperature={}",
                        model,
                        endpoint,
                        images.size(),
                        imageBytes,
                        properties.groundingMaxTokens(),
                        properties.groundingTemperature());
                HttpRequest httpRequest = HttpRequest.newBuilder()
                        .uri(URI.create(endpoint))
                        .timeout(Duration.ofSeconds(normalizeTimeout(properties.getRequestTimeoutSeconds(), 90)))
                        .header("Content-Type", "application/json; charset=utf-8")
                        .header("Accept", "application/json")
                        .header("x-goog-api-key", properties.groundingApiKeyValue())
                        .POST(HttpRequest.BodyPublishers.ofString(request.toJSONString(), StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
                long elapsedMillis = Duration.between(start, Instant.now()).toMillis();
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    String content = geminiContent(response.body());
                    log.info("gemini grounding request success, model={}, status={}, elapsedMillis={}, contentSnippet={}",
                            model, response.statusCode(), elapsedMillis, snippet(content));
                    return content;
                }
                log.warn("gemini grounding request failed, model={}, status={}, elapsedMillis={}, body={}",
                        model, response.statusCode(), elapsedMillis, snippet(response.body()));
            }
        } catch (Exception e) {
            log.warn("gemini grounding request failed", e);
        }
        return "";
    }

    private JSONObject buildGeminiRequest(String systemPrompt, String userPrompt, List<GeminiImage> images) {
        JSONArray parts = new JSONArray();
        parts.add(Map.of("text", systemPrompt + "\n\n" + userPrompt));
        for (GeminiImage image : images) {
            if (image != null && StringUtils.hasText(image.base64())) {
                parts.add(Map.of("inline_data", Map.of(
                        "mime_type", image.mimeType(),
                        "data", image.base64())));
            }
        }
        JSONObject generationConfig = new JSONObject();
        generationConfig.put("temperature", properties.groundingTemperature());
        generationConfig.put("maxOutputTokens", properties.groundingMaxTokens());
        generationConfig.put("thinkingConfig", Map.of("thinkingLevel", "MINIMAL"));
        JSONObject request = new JSONObject();
        request.put("contents", List.of(Map.of("parts", parts)));
        request.put("generationConfig", generationConfig);
        return request;
    }

    private GeminiImage loadGeminiImage(String imageReference) throws Exception {
        if (!StringUtils.hasText(imageReference)) {
            return new GeminiImage("", "", 0);
        }
        String reference = imageReference.trim();
        byte[] bytes;
        String mimeType;
        if (reference.startsWith("data:")) {
            int comma = reference.indexOf(',');
            if (comma < 0) {
                throw new IllegalArgumentException("Invalid image data URL");
            }
            String metadata = reference.substring("data:".length(), comma);
            mimeType = metadata.split(";", 2)[0];
            bytes = Base64.getDecoder().decode(reference.substring(comma + 1));
        } else {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(reference))
                    .timeout(Duration.ofSeconds(normalizeTimeout(properties.getRequestTimeoutSeconds(), 30)))
                    .GET()
                    .build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Image download failed with status " + response.statusCode());
            }
            bytes = response.body();
            mimeType = response.headers().firstValue("Content-Type").orElse("image/jpeg").split(";", 2)[0];
        }
        return resizeGeminiImage(bytes, mimeType);
    }

    private GeminiImage resizeGeminiImage(byte[] bytes, String mimeType) throws Exception {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
        if (source == null) {
            return new GeminiImage(mimeType, Base64.getEncoder().encodeToString(bytes), bytes.length);
        }
        double scale = Math.min(1D, 768D / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage resized = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = resized.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(resized, "jpg", output);
        byte[] jpeg = output.toByteArray();
        return new GeminiImage("image/jpeg", Base64.getEncoder().encodeToString(jpeg), jpeg.length);
    }

    private String geminiEndpoint(String model) {
        String base = properties.groundingEndpoint().replaceAll("/+$", "");
        int modelsIndex = base.indexOf("/models/");
        if (modelsIndex >= 0) {
            base = base.substring(0, modelsIndex);
        }
        return base + "/models/" + normalizeGeminiModel(model) + ":generateContent";
    }

    private String normalizeGeminiModel(String model) {
        if (!StringUtils.hasText(model)) {
            return "";
        }
        return model.trim().replaceFirst("^/+", "").replaceFirst("^models/", "");
    }

    private String geminiContent(String responseBody) {
        JSONObject body = JSON.parseObject(responseBody);
        JSONArray candidates = body.getJSONArray("candidates");
        if (candidates == null || candidates.isEmpty()) {
            return "";
        }
        JSONObject content = candidates.getJSONObject(0).getJSONObject("content");
        if (content == null) {
            return "";
        }
        JSONArray parts = content.getJSONArray("parts");
        StringBuilder result = new StringBuilder();
        if (parts != null) {
            for (int index = 0; index < parts.size(); index++) {
                JSONObject part = parts.getJSONObject(index);
                if (part != null && !part.getBooleanValue("thought") && StringUtils.hasText(part.getString("text"))) {
                    result.append(part.getString("text"));
                }
            }
        }
        return result.toString();
    }

    private record GeminiImage(String mimeType, String base64, int byteLength) {
    }

    private JSONObject buildRequest(String systemPrompt,
                                    String userPrompt,
                                    String imageUrl,
                                    String model,
                                    int maxTokens,
                                    double temperature,
                                    boolean stream) {
        JSONObject request = new JSONObject();
        request.put("model", model);
        if (isGpt6Model(model)) {
            request.put("max_completion_tokens", maxTokens);
            request.put("reasoning_effort", "none");
            request.put("temperature", temperature);
            request.put("top_p", properties.getTopP());
        } else {
            request.put("max_tokens", maxTokens);
            request.put("temperature", temperature);
            request.put("top_p", properties.getTopP());
        }
        request.put("stream", stream);
        request.put("response_format", Map.of("type", properties.responseFormatType()));
        request.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userContent(userPrompt, imageUrl))
        ));
        return request;
    }

    private HttpRequest.Builder requestBuilder(String endpoint, String accept, String authorization) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .header("Content-Type", "application/json")
                .header("Accept", accept);
        if (StringUtils.hasText(authorization)) {
            builder.header("Authorization", authorization);
        }
        return builder;
    }

    private boolean isGpt6Model(String model) {
        return StringUtils.hasText(model) && model.trim().toLowerCase().startsWith("gpt-6");
    }

    private Integer requestMaxTokens(JSONObject request) {
        Integer maxTokens = request.getInteger("max_completion_tokens");
        return maxTokens == null ? request.getInteger("max_tokens") : maxTokens;
    }

    private JSONObject buildStreamRequest(String systemPrompt,
                                          String userPrompt,
                                          String imageUrl,
                                          String model,
                                          int maxTokens,
                                          double temperature) {
        JSONObject request = buildRequest(
                systemPrompt,
                userPrompt,
                imageUrl,
                model,
                maxTokens,
                temperature,
                true);
        request.remove("response_format");
        return request;
    }

    private Object userContent(String userPrompt, String imageUrl) {
        if (!StringUtils.hasText(imageUrl)) {
            return userPrompt;
        }
        JSONArray content = new JSONArray();
        JSONObject text = new JSONObject();
        text.put("type", "text");
        text.put("text", userPrompt);
        content.add(text);

        JSONObject image = new JSONObject();
        image.put("type", "image_url");
        image.put("image_url", Map.of("url", imageUrl.trim()));
        content.add(image);
        return content;
    }

    private JSONObject parseChatJson(String responseBody) {
        String content = stripJsonFence(chatContent(responseBody));
        if (!StringUtils.hasText(content)) {
            return null;
        }
        return JSON.parseObject(extractJsonObject(content));
    }

    private JSONArray parseChatJsonArray(String responseBody) {
        return parseGroundingContent(chatContent(responseBody));
    }

    JSONArray parseGroundingContent(String rawContent) {
        String content = stripJsonFence(StringUtils.hasText(rawContent) ? rawContent : "");
        if (!StringUtils.hasText(content)) {
            return new JSONArray();
        }
        // Gemini occasionally inserts an extra object opener between box_2d and
        // labels (e.g. {"box_2d":[...],{"labels":...}}) and may concatenate
        // all objects on one line. Repair only this known schema deviation, then
        // extract balanced top-level objects independently.
        content = content.replaceAll(",\\s*\\{\\s*(?=\"(?:labels|phonetics)\"\\s*:)", ",");
        JSONArray lineItems = new JSONArray();
        for (String candidate : extractTopLevelJsonObjects(content)) {
            try {
                JSONObject item = JSON.parseObject(candidate);
                if (item.getJSONObject("labels") != null) {
                    lineItems.add(item);
                }
            } catch (Exception ignored) {
                // Fall through to the wrapped-array repair logic below.
            }
        }
        if (!lineItems.isEmpty()) {
            return lineItems;
        }
        if (content.startsWith("[") || content.contains("[")) {
            JSONArray array = parsePossiblyTruncatedJsonArray(content);
            if (array != null && (array.isEmpty() || array.get(0) instanceof JSONObject)) {
                return array;
            }
        }
        try {
            JSONObject wrapper = JSON.parseObject(extractJsonObject(content));
            JSONArray nodes = wrapper.getJSONArray("nodes");
            if (nodes == null) {
                nodes = wrapper.getJSONArray("items");
            }
            if (nodes != null) {
                return nodes;
            }
            String nodesText = wrapper.getString("nodes");
            if (StringUtils.hasText(nodesText)) {
                JSONArray repaired = parsePossiblyTruncatedJsonArray(nodesText);
                return repaired == null ? new JSONArray() : repaired;
            }
        } catch (Exception e) {
            JSONArray repaired = parsePossiblyTruncatedJsonArray(content);
            if (repaired != null) {
                return repaired;
            }
            log.warn("llm grounding json array parse failed, contentSnippet={}", snippet(content), e);
        }
        return new JSONArray();
    }

    private List<String> extractTopLevelJsonObjects(String content) {
        List<String> objects = new java.util.ArrayList<>();
        int start = -1;
        int depth = 0;
        boolean inString = false;
        boolean escaping = false;
        for (int index = 0; index < content.length(); index++) {
            char ch = content.charAt(index);
            if (escaping) {
                escaping = false;
                continue;
            }
            if (inString && ch == '\\') {
                escaping = true;
                continue;
            }
            if (ch == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {
                continue;
            }
            if (ch == '{') {
                if (depth == 0) {
                    start = index;
                }
                depth++;
            } else if (ch == '}' && depth > 0) {
                depth--;
                if (depth == 0 && start >= 0) {
                    objects.add(content.substring(start, index + 1));
                    start = -1;
                }
            }
        }
        return objects;
    }

    private String extractJsonObject(String content) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        String trimmed = content.trim();
        int objectStart = trimmed.indexOf('{');
        if (objectStart < 0) {
            return trimmed;
        }
        String source = trimmed.substring(objectStart);
        StringBuilder json = new StringBuilder();
        List<Character> stack = new java.util.ArrayList<>();
        boolean inString = false;
        boolean escaping = false;
        for (int index = 0; index < source.length(); index++) {
            char ch = source.charAt(index);
            json.append(ch);
            if (escaping) {
                escaping = false;
                continue;
            }
            if (ch == '\\' && inString) {
                escaping = true;
                continue;
            }
            if (ch == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {
                continue;
            }
            if (ch == '{' || ch == '[') {
                stack.add(ch);
                continue;
            }
            if (ch == '}' || ch == ']') {
                popMatching(stack, ch);
                if (stack.isEmpty()) {
                    return json.toString();
                }
            }
        }
        if (inString) {
            json.append('"');
        }
        for (int index = stack.size() - 1; index >= 0; index--) {
            char opening = stack.get(index);
            json.append(opening == '{' ? '}' : ']');
        }
        return json.toString();
    }

    private JSONArray parsePossiblyTruncatedJsonArray(String content) {
        String repaired = repairJsonArray(content);
        if (!StringUtils.hasText(repaired)) {
            return null;
        }
        try {
            return JSON.parseArray(repaired);
        } catch (Exception e) {
            log.warn("llm grounding repaired json array parse failed, repairedSnippet={}", snippet(repaired), e);
            return null;
        }
    }

    private String repairJsonArray(String content) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        String trimmed = content.trim();
        int arrayStart = trimmed.indexOf('[');
        if (arrayStart < 0) {
            return "";
        }
        String source = trimmed.substring(arrayStart);
        StringBuilder json = new StringBuilder();
        List<Character> stack = new java.util.ArrayList<>();
        boolean inString = false;
        boolean escaping = false;
        boolean arrayStarted = false;
        for (int index = 0; index < source.length(); index++) {
            char ch = source.charAt(index);
            json.append(ch);
            if (escaping) {
                escaping = false;
                continue;
            }
            if (ch == '\\' && inString) {
                escaping = true;
                continue;
            }
            if (ch == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {
                continue;
            }
            if (ch == '[' || ch == '{') {
                stack.add(ch);
                arrayStarted = true;
                continue;
            }
            if (ch == ']' || ch == '}') {
                popMatching(stack, ch);
                if (arrayStarted && stack.isEmpty()) {
                    return json.toString();
                }
            }
        }
        if (!arrayStarted) {
            return "";
        }
        if (inString) {
            json.append('"');
        }
        for (int index = stack.size() - 1; index >= 0; index--) {
            char opening = stack.get(index);
            json.append(opening == '{' ? '}' : ']');
        }
        return json.toString();
    }

    private void popMatching(List<Character> stack, char closing) {
        if (stack.isEmpty()) {
            return;
        }
        char expectedOpening = closing == '}' ? '{' : '[';
        for (int index = stack.size() - 1; index >= 0; index--) {
            char opening = stack.get(index);
            stack.remove(index);
            if (opening == expectedOpening) {
                return;
            }
        }
    }

    private String chatContent(String responseBody) {
        JSONObject body = JSON.parseObject(responseBody);
        JSONArray choices = body.getJSONArray("choices");
        if (choices == null || choices.isEmpty()) {
            return firstText(body.get("content"), body.get("output_text"), body.get("text"));
        }
        JSONObject choice = choices.getJSONObject(0);
        JSONObject message = choice.getJSONObject("message");
        if (message != null) {
            String content = extractContent(message.get("content"));
            if (StringUtils.hasText(content)) {
                return content;
            }
            content = firstText(
                    message.get("output_text"),
                    message.get("text"),
                    message.get("reasoning_content")
            );
            if (StringUtils.hasText(content)) {
                return content;
            }
        }
        return firstText(choice.get("text"), choice.get("content"));
    }

    private String firstText(Object... values) {
        for (Object value : values) {
            String text = extractContent(value);
            if (StringUtils.hasText(text)) {
                return text;
            }
        }
        return "";
    }

    private String extractContent(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String text) {
            return StringUtils.hasText(text) ? text : "";
        }
        if (value instanceof JSONArray array) {
            StringBuilder builder = new StringBuilder();
            for (int index = 0; index < array.size(); index++) {
                String itemText = extractContent(array.get(index));
                if (StringUtils.hasText(itemText)) {
                    builder.append(itemText);
                }
            }
            return builder.toString();
        }
        if (value instanceof JSONObject object) {
            String text = object.getString("text");
            if (StringUtils.hasText(text)) {
                return text;
            }
            text = object.getString("content");
            if (StringUtils.hasText(text)) {
                return text;
            }
            text = object.getString("value");
            return StringUtils.hasText(text) ? text : "";
        }
        return "";
    }

    private void streamSseContentLines(InputStream body, Consumer<String> onLine) throws Exception {
        StringBuilder contentBuffer = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String sseLine;
            while ((sseLine = reader.readLine()) != null) {
                String delta = parseSseDeltaContent(sseLine);
                if (!StringUtils.hasText(delta)) {
                    continue;
                }
                contentBuffer.append(delta);
                flushCompleteLines(contentBuffer, onLine);
            }
        }
        String tail = contentBuffer.toString().trim();
        if (StringUtils.hasText(tail)) {
            onLine.accept(tail);
        }
    }

    private String parseSseDeltaContent(String sseLine) {
        if (!StringUtils.hasText(sseLine) || !sseLine.startsWith("data:")) {
            return "";
        }
        String payload = sseLine.substring("data:".length()).trim();
        if (!StringUtils.hasText(payload) || "[DONE]".equals(payload)) {
            return "";
        }
        try {
            JSONObject body = JSON.parseObject(payload);
            JSONArray choices = body.getJSONArray("choices");
            if (choices == null || choices.isEmpty()) {
                return "";
            }
            JSONObject choice = choices.getJSONObject(0);
            JSONObject delta = choice.getJSONObject("delta");
            if (delta != null) {
                return delta.getString("content");
            }
            JSONObject message = choice.getJSONObject("message");
            return message == null ? "" : message.getString("content");
        } catch (Exception e) {
            return "";
        }
    }

    private void flushCompleteLines(StringBuilder buffer, Consumer<String> onLine) {
        int newlineIndex;
        while ((newlineIndex = buffer.indexOf("\n")) >= 0) {
            String line = buffer.substring(0, newlineIndex).trim();
            buffer.delete(0, newlineIndex + 1);
            if (StringUtils.hasText(line)) {
                onLine.accept(line);
            }
        }
    }

    private String stripJsonFence(String content) {
        String trimmed = content.trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```(?:json)?\\s*", "");
            trimmed = trimmed.replaceFirst("\\s*```$", "");
        }
        return trimmed;
    }

    private int normalizeTimeout(int timeoutSeconds, int defaultValue) {
        if (timeoutSeconds < 5) {
            return defaultValue;
        }
        return Math.min(timeoutSeconds, 180);
    }

    private int safeLength(String value) {
        return value == null ? 0 : value.length();
    }

    private String snippet(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        String compact = value.replaceAll("\\s+", " ").trim();
        return compact.length() <= 500 ? compact : compact.substring(0, 500) + "...";
    }
}
