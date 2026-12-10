package com.hatsune.lingolens.module.lens.manager;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.hatsune.lingolens.infrastructure.llm.LingoLensLlmClient;
import com.hatsune.lingolens.module.lens.dto.LensGroundingNodeDTO;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.argThat;

class LensGroundingManagerTest {

    @Test
    void recognizeKeepsOnlyFirstNodeForTheSameEnglishObjectLabel() {
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        JSONArray response = JSON.parseArray("""
                [
                  {"id":"chair-1","x":20,"y":30,"polygon":[[10,20],[30,20],[30,40],[10,40]],"labels":{"en":"Chair","zh":"椅子","ja":"椅子"}},
                  {"id":"chair-2","x":70,"y":30,"polygon":[[60,20],[80,20],[80,40],[60,40]],"labels":{"en":"chair","zh":"椅子","ja":"椅子"}},
                  {"id":"desk-1","x":50,"y":70,"polygon":[[30,60],[70,60],[70,80],[30,80]],"labels":{"en":"desk","zh":"桌子","ja":"机"}}
                ]
                """);
        when(llmClient.completeJsonArray(anyString(), anyString(), anyString())).thenReturn(response);
        when(phoneticService.enrich(anyMap(), anyMap())).thenReturn(Map.of());

        List<LensGroundingNodeDTO> nodes = manager.recognize("image", "zh", "en", 100, 100);

        assertEquals(2, nodes.size());
        assertEquals(List.of("chair-1", "desk-1"), nodes.stream().map(LensGroundingNodeDTO::getId).toList());
    }

    @Test
    void recognizeStreamEmitsOnlyFirstNodeForTheSameEnglishObjectLabel() {
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        when(phoneticService.enrich(anyMap(), anyMap())).thenReturn(Map.of());
        doAnswer(invocation -> {
            Consumer<String> onLine = invocation.getArgument(3);
            onLine.accept("{\"id\":\"cup-left\",\"x\":20,\"y\":30,\"polygon\":[[10,20],[30,20],[30,40],[10,40]],\"labels\":{\"en\":\"Cup\"}}");
            onLine.accept("{\"id\":\"cup-right\",\"x\":70,\"y\":30,\"polygon\":[[60,20],[80,20],[80,40],[60,40]],\"labels\":{\"en\":\"cup\"}}");
            onLine.accept("{\"id\":\"book\",\"x\":50,\"y\":70,\"polygon\":[[30,60],[70,60],[70,80],[30,80]],\"labels\":{\"en\":\"book\"}}");
            return null;
        }).when(llmClient).completeGroundingJsonLineStream(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.any());
        List<LensGroundingNodeDTO> emitted = new java.util.ArrayList<>();

        manager.recognizeStream("image", "zh", "en", 100, 100, emitted::add);

        assertEquals(List.of("cup-left", "book"), emitted.stream().map(LensGroundingNodeDTO::getId).toList());
    }

    @Test
    void recognizeConvertsGeminiBoxToPercentagePolygonAndCenter() {
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        JSONArray response = JSON.parseArray("""
                [
                  {"box_2d":[0,368,283,827],"labels":{"en":"chair","zh":"椅子","ja":"椅子"}}
                ]
                """);
        when(llmClient.completeJsonArray(anyString(), anyString(), anyString())).thenReturn(response);
        when(phoneticService.enrich(anyMap(), anyMap())).thenReturn(Map.of());

        LensGroundingNodeDTO node = manager.recognize("image", "zh", "en", 1920, 1080).get(0);

        assertEquals("chair", node.getId());
        assertEquals(59.75D, node.getX(), 0.001D);
        assertEquals(14.15D, node.getY(), 0.001D);
        assertEquals(List.of(36.8D, 0D), node.getPolygon().get(0));
        assertEquals(List.of(82.7D, 28.3D), node.getPolygon().get(2));
    }

    @Test
    void recognizeStreamAcceptsGeminiObjectShapedBox() {
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        when(phoneticService.enrich(anyMap(), anyMap())).thenReturn(Map.of("ja", "リストバンド (risutobando)"));
        doAnswer(invocation -> {
            Consumer<String> onLine = invocation.getArgument(3);
            onLine.accept("""
                    {"box_2d":{"ymin":302,"xmin":444,"ymax":591,"xmax":875},"labels":{"zh":"手镯","en":"wristband","ja":"リストバンド"},"phonetics":{"ja":"リストバンド (risutobando)"}}
                    """);
            return null;
        }).when(llmClient).completeGroundingJsonLineStream(
                anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.any());
        List<LensGroundingNodeDTO> emitted = new java.util.ArrayList<>();

        manager.recognizeStream("image", "zh-CN", "ja", 1000, 1000, emitted::add);

        assertEquals(1, emitted.size());
        assertEquals("wristband", emitted.get(0).getId());
        assertEquals("リストバンド", emitted.get(0).getLearningWord());
        assertEquals("手镯", emitted.get(0).getNativeTranslation());
        assertEquals(List.of(44.4D, 30.2D), emitted.get(0).getPolygon().get(0));
        assertEquals(List.of(87.5D, 59.1D), emitted.get(0).getPolygon().get(2));
    }

    @Test
    void groundingPromptUsesOneValidObjectSchema() {
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        when(llmClient.completeJsonArray(
                argThat(prompt -> prompt.contains("{\"box_2d\":[200,100,480,380],\"labels\":")),
                anyString(),
                anyString())).thenReturn(new JSONArray());

        manager.recognize("image", "ja", "zh-CN", 100, 100);

        org.mockito.Mockito.verify(llmClient).completeJsonArray(
                argThat(prompt -> !prompt.contains("],{\"labels\"")), anyString(), anyString());
    }

    @Test
    void groundingPromptPrioritizesMeaningfulObjectsAndFoodContents() {
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        String[] capturedPrompt = new String[1];
        when(llmClient.completeJsonArray(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            capturedPrompt[0] = invocation.getArgument(0);
            return new JSONArray();
        });

        manager.recognize("image", "zh-CN", "ja", 100, 100);

        String prompt = capturedPrompt[0].replaceAll("\\s+", " ");
        assertTrue(prompt.contains("Adapt to the scene"));
        assertTrue(prompt.contains("Prioritize sharply focused objects"));
        assertTrue(prompt.contains("blurred background electronics"));
        assertTrue(prompt.contains("Exclude broad background surfaces"));
        assertTrue(prompt.contains("Deduplicate repeated objects"));
        assertTrue(prompt.contains("For food and drinks, prefer the recognizable consumable"));
        assertTrue(prompt.contains("croissant) over generic tableware"));
        assertTrue(prompt.contains("Do not separately output minor ingredients"));
        assertTrue(prompt.contains("For non-food containers"));
        assertTrue(prompt.contains("Quality over quantity"));
    }
    @Test
    void recognizeFocusStreamKeepsModelBoxInsideRegionAndEmitsOnlyOneNode() {
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        when(phoneticService.enrich(anyMap(), anyMap())).thenReturn(Map.of());
        List<List<String>> sentImages = new java.util.ArrayList<>();
        doAnswer(invocation -> {
            sentImages.add(invocation.getArgument(2));
            Consumer<String> onLine = invocation.getArgument(3);
            onLine.accept("{\"box_2d\":[420,420,580,580],\"labels\":{\"en\":\"japanese spider crab\"}}");
            onLine.accept("{\"box_2d\":[0,0,100,100],\"labels\":{\"en\":\"rock\"}}");
            return null;
        }).when(llmClient).completeGroundingJsonLineStream(anyString(), anyString(),
                org.mockito.ArgumentMatchers.<List<String>>any(), org.mockito.ArgumentMatchers.any());
        List<LensGroundingNodeDTO> emitted = new java.util.ArrayList<>();
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(400, 400, 600, 600));

        manager.recognizeFocusStream(
                new FocusImageComposer.FocusImages("data:annotated", "data:crop"),
                region, "zh", "en", 1000, 1000, emitted::add);

        assertEquals(List.of(List.of("data:annotated", "data:crop")), sentImages);
        assertEquals(1, emitted.size());
        assertEquals("japanese-spider-crab", emitted.get(0).getId());
        assertEquals(List.of(42D, 42D), emitted.get(0).getPolygon().get(0));
    }

    @Test
    void recognizeFocusStreamReplacesBoxOutsideRegionWithCircledArea() {
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        when(phoneticService.enrich(anyMap(), anyMap())).thenReturn(Map.of());
        doAnswer(invocation -> {
            Consumer<String> onLine = invocation.getArgument(3);
            onLine.accept("{\"box_2d\":[0,0,100,100],\"labels\":{\"en\":\"crab\"}}");
            return null;
        }).when(llmClient).completeGroundingJsonLineStream(anyString(), anyString(),
                org.mockito.ArgumentMatchers.<List<String>>any(), org.mockito.ArgumentMatchers.any());
        List<LensGroundingNodeDTO> emitted = new java.util.ArrayList<>();
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(300, 500, 700, 900));

        manager.recognizeFocusStream(
                new FocusImageComposer.FocusImages("data:annotated", "data:crop"),
                region, "zh", "en", 1000, 1000, emitted::add);

        LensGroundingNodeDTO node = emitted.get(0);
        assertEquals(List.of(50D, 30D), node.getPolygon().get(0));
        assertEquals(List.of(90D, 70D), node.getPolygon().get(2));
        assertEquals(70D, node.getX(), 0.001D);
        assertEquals(50D, node.getY(), 0.001D);
    }
    @Test
    void recognizeFocusStreamClipsOverreachingBoxToTheCircledArea() {
        // Real case from the logs: the user circled a tissue, the model's box
        // ran far below the circle onto a candle and pulled the anchor with it.
        LingoLensLlmClient llmClient = mock(LingoLensLlmClient.class);
        GroundingPhoneticService phoneticService = mock(GroundingPhoneticService.class);
        LensGroundingManager manager = new LensGroundingManager(llmClient, phoneticService, new LanguagePairCatalog());
        when(phoneticService.enrich(anyMap(), anyMap())).thenReturn(Map.of());
        doAnswer(invocation -> {
            Consumer<String> onLine = invocation.getArgument(3);
            onLine.accept("{\"box_2d\":[333,447,783,804],\"labels\":{\"en\":\"facial tissue\"}}");
            return null;
        }).when(llmClient).completeGroundingJsonLineStream(anyString(), anyString(),
                org.mockito.ArgumentMatchers.<List<String>>any(), org.mockito.ArgumentMatchers.any());
        List<LensGroundingNodeDTO> emitted = new java.util.ArrayList<>();
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(324, 433, 570, 676));

        manager.recognizeFocusStream(
                new FocusImageComposer.FocusImages("data:annotated", "data:crop"),
                region, "zh", "en", 1000, 1000, emitted::add);

        LensGroundingNodeDTO node = emitted.get(0);
        // Clipped to the circle plus 15%: bottom 570+36.9 -> 607, right 676+36.45 -> 712.
        assertEquals(List.of(44.7D, 33.3D), node.getPolygon().get(0));
        assertEquals(List.of(71.2D, 60.7D), node.getPolygon().get(2));
        assertTrue(node.getY() < 57D, "anchor must stay on the circled tissue, was " + node.getY());
    }
    @Test
    void groundingAndFocusPromptsAskForUnambiguousEnglishKeys() {
        LensGroundingManager manager = new LensGroundingManager(
                mock(LingoLensLlmClient.class), mock(GroundingPhoneticService.class), new LanguagePairCatalog());

        for (String prompt : List.of(
                manager.groundingSystemPrompt(false),
                manager.groundingSystemPrompt(true),
                manager.focusSystemPrompt())) {
            assertTrue(prompt.contains("generated\n                  later WITHOUT the image")
                    || prompt.contains("later WITHOUT the image"), "missing dictionary-key rule");
            assertTrue(prompt.contains("\"guitar pickup\""));
            assertTrue(prompt.contains("\"computer mouse\""));
        }
    }
}
