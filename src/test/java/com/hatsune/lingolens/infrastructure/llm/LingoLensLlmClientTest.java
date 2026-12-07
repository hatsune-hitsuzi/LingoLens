package com.hatsune.lingolens.infrastructure.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.hatsune.lingolens.config.LingoLensLlmProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LingoLensLlmClientTest {

    @Test
    void geminiGroundingFallsBackAndUsesNativeRequestFormat() throws Exception {
        AtomicReference<String> fallbackBody = new AtomicReference<>();
        AtomicReference<String> apiKey = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1beta/models/gemini-3.5-flash-lite:generateContent",
                exchange -> respond(exchange, 400, "{\"error\":{\"message\":\"invalid argument\"}}"));
        server.createContext("/v1beta/models/gemini-flash-lite-latest:generateContent", exchange -> {
            fallbackBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            apiKey.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            JSONObject response = new JSONObject();
            response.put("candidates", List.of(Map.of(
                    "content", Map.of("parts", List.of(Map.of(
                            "text", "{\"box_2d\":[0,368,283,827],\"labels\":{\"en\":\"chair\",\"zh\":\"椅子\",\"ja\":\"椅子\"}}"))))));
            respond(exchange, 200, response.toJSONString());
        });
        server.start();
        try {
            LingoLensLlmProperties properties = new LingoLensLlmProperties();
            properties.setEnabled(true);
            properties.setGroundingProvider("gemini");
            properties.setGroundingInvokeUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta");
            properties.setGroundingApiKey("test-key");
            properties.setGroundingModel("gemini-3.5-flash-lite");
            properties.setGroundingFallbackModel("/gemini-flash-lite-latest");
            LingoLensLlmClient client = new LingoLensLlmClient(properties);

            JSONArray result = client.completeJsonArray("system", "user", onePixelPng());

            assertEquals(1, result.size());
            assertEquals("chair", result.getJSONObject(0).getJSONObject("labels").getString("en"));
            assertEquals("test-key", apiKey.get());
            JSONObject body = JSON.parseObject(fallbackBody.get());
            JSONObject generationConfig = body.getJSONObject("generationConfig");
            assertEquals("MINIMAL", generationConfig.getJSONObject("thinkingConfig").getString("thinkingLevel"));
            JSONArray parts = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts");
            assertTrue(parts.getJSONObject(1).getJSONObject("inline_data").containsKey("data"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void groundingParserRepairsGeminiExtraObjectOpenerAndConcatenatedObjects() {
        LingoLensLlmClient client = new LingoLensLlmClient(new LingoLensLlmProperties());

        JSONArray result = client.parseGroundingContent("""
                {"box_2d":[284,52,545,642],{"labels":{"en":"wallet","ja":"財布","zh":"钱包"},"phonetics":{"ja":"さいふ"}}} {"box_2d":[484,584,622,796],{"labels":{"en":"key","ja":"鍵","zh":"钥匙"},"phonetics":{"ja":"かぎ"}}}
                """);

        assertEquals(2, result.size());
        assertEquals("wallet", result.getJSONObject(0).getJSONObject("labels").getString("en"));
        assertEquals("key", result.getJSONObject(1).getJSONObject("labels").getString("en"));
    }

    private String onePixelPng() {
        byte[] png = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
