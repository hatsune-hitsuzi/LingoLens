package com.hatsune.lingolens.module.lens.manager;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.hatsune.lingolens.infrastructure.llm.LingoLensLlmClient;
import com.hatsune.lingolens.module.lens.dto.LensGroundingNodeDTO;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

@Slf4j
@Component
@RequiredArgsConstructor
public class LensGroundingManager {

    private static final int MAX_NODES = 6;
    private static final double FOCUS_TOLERANCE = 0.15D;

    private final LingoLensLlmClient llmClient;
    private final GroundingPhoneticService phoneticService;
    private final LanguagePairCatalog languageCatalog;

    public List<LensGroundingNodeDTO> recognize(String imageReference,
                                                String sourceLanguage,
                                                String targetLanguage,
                                                Integer imageWidth,
                                                Integer imageHeight) {
        log.info("lens grounding llm recognize start, sourceLanguage={}, targetLanguage={}, imagePresent={}",
                sourceLanguage, targetLanguage, StringUtils.hasText(imageReference));
        String userPrompt = """
                Analyze this frozen camera frame now.
                Return at most 6 prominent physical objects with box_2d, every configured label, and every configured pronunciation.
                box_2d must be [ymin,xmin,ymax,xmax] normalized from 0 to 1000.
                Do not include an id.

                REMINDER: Follow the System instructions.
                NO prose. NO explanations. NO Markdown blocks.
                The first output character must be '{'.
                """;
        JSONArray generated = llmClient.completeJsonArray(
                groundingSystemPrompt(false),
                userPrompt,
                imageReference);
        Map<String, LensGroundingNodeDTO> deduplicated = new LinkedHashMap<>();
        for (int index = 0; index < generated.size() && deduplicated.size() < MAX_NODES; index++) {
            JSONObject item = generated.getJSONObject(index);
            LensGroundingNodeDTO node = normalizeNode(item, sourceLanguage, targetLanguage, imageWidth, imageHeight);
            if (node != null) {
                deduplicated.putIfAbsent(deduplicationKey(node), node);
            }
        }
        log.info("lens grounding llm recognize finished, rawCount={}, acceptedCount={}, ids={}",
                generated.size(),
                deduplicated.size(),
                deduplicated.keySet());
        return List.copyOf(deduplicated.values());
    }

    public void recognizeStream(String imageReference,
                                String sourceLanguage,
                                String targetLanguage,
                                Integer imageWidth,
                                Integer imageHeight,
                                Consumer<LensGroundingNodeDTO> onNode) {
        log.info("lens grounding llm stream recognize start, sourceLanguage={}, targetLanguage={}, imagePresent={}",
                sourceLanguage, targetLanguage, StringUtils.hasText(imageReference));
        String userPrompt = """
                Analyze this frozen camera frame now.
                Output each object immediately as ONE JSON object per line.
                Include box_2d as [ymin,xmin,ymax,xmax], normalized from 0 to 1000.
                Output all configured labels and phonetics; do not output an id.

                REMINDER:
                No prose. No markdown. No JSON array.
                First output line must start with "{".
                """;
        Set<String> emitted = new HashSet<>();
        llmClient.completeGroundingJsonLineStream(groundingSystemPrompt(true), userPrompt, imageReference, line -> {
            if (emitted.size() >= MAX_NODES) {
                return;
            }
            JSONObject item = parseLineObject(line);
            LensGroundingNodeDTO node = normalizeNode(item, sourceLanguage, targetLanguage, imageWidth, imageHeight);
            if (node == null) {
                return;
            }
            String deduplicationKey = deduplicationKey(node);
            if (!emitted.add(deduplicationKey)) {
                return;
            }
            onNode.accept(node);
        });
        log.info("lens grounding llm stream recognize finished, emittedCount={}, ids={}", emitted.size(), emitted);
    }

    /**
     * Recognizes the single object the user circled. The model receives the
     * full frame with a red outline plus a zoomed crop of the circled area,
     * and must return box_2d relative to the full frame. When the returned
     * box is not inside the circled area, the circled area itself is used so
     * the result always points at what the user marked.
     */
    public void recognizeFocusStream(FocusImageComposer.FocusImages images,
                                     FocusImageComposer.FocusRegion region,
                                     String sourceLanguage,
                                     String targetLanguage,
                                     Integer imageWidth,
                                     Integer imageHeight,
                                     Consumer<LensGroundingNodeDTO> onNode) {
        log.info("lens grounding focus recognize start, sourceLanguage={}, targetLanguage={}, region={}",
                sourceLanguage, targetLanguage, region);
        String userPrompt = """
                Image 1 is the full camera frame. The user drew a red outline on it around
                the object they want identified. Image 2 is a zoomed crop of that outlined area.
                Identify the ONE main object inside the red outline.
                box_2d must be [ymin,xmin,ymax,xmax] normalized 0 to 1000 relative to IMAGE 1.
                Output all configured labels and phonetics; do not output an id.

                REMINDER:
                Exactly one JSON object. No prose. No markdown. No JSON array.
                The first output character must be '{'.
                """;
        AtomicBoolean emitted = new AtomicBoolean(false);
        llmClient.completeGroundingJsonLineStream(
                focusSystemPrompt(),
                userPrompt,
                List.of(images.annotatedDataUrl(), images.cropDataUrl()),
                line -> {
                    if (emitted.get()) {
                        return;
                    }
                    JSONObject item = parseLineObject(line);
                    if (item == null) {
                        return;
                    }
                    constrainToFocusRegion(item, region);
                    LensGroundingNodeDTO node = normalizeNode(
                            item, sourceLanguage, targetLanguage, imageWidth, imageHeight);
                    if (node != null && emitted.compareAndSet(false, true)) {
                        onNode.accept(node);
                    }
                });
        log.info("lens grounding focus recognize finished, emitted={}", emitted.get());
    }

    /**
     * Keeps the result on what the user circled. A box whose center is inside
     * the circled area (with 15% tolerance) is clipped to that tolerance zone,
     * so an overreaching box cannot drag the anchor onto a neighbor; any other
     * box is replaced by the circled area itself.
     */
    private void constrainToFocusRegion(JSONObject item, FocusImageComposer.FocusRegion region) {
        JSONArray box = item.get("box_2d") instanceof JSONArray array ? array : null;
        List<Integer> constrained = region.toBox2d();
        if (box != null && box.size() >= 4) {
            Double ymin = box.getDouble(0);
            Double xmin = box.getDouble(1);
            Double ymax = box.getDouble(2);
            Double xmax = box.getDouble(3);
            if (ymin != null && xmin != null && ymax != null && xmax != null
                    && region.containsPoint((xmin + xmax) / 2D, (ymin + ymax) / 2D, FOCUS_TOLERANCE)) {
                constrained = region.clipBox2d(ymin, xmin, ymax, xmax, FOCUS_TOLERANCE);
            }
        }
        item.put("box_2d", JSONArray.of(constrained.toArray()));
        item.remove("polygon");
        item.remove("x");
        item.remove("y");
    }

    private JSONObject parseLineObject(String line) {
        if (!StringUtils.hasText(line)) {
            return null;
        }
        String text = line.trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        text = text.substring(start, end + 1);
        try {
            return JSONObject.parseObject(text);
        } catch (Exception e) {
            log.debug("lens grounding stream line parse skipped, line={}", line);
            return null;
        }
    }

    private LensGroundingNodeDTO normalizeNode(JSONObject item,
                                              String sourceLanguage,
                                              String targetLanguage,
                                              Integer imageWidth,
                                              Integer imageHeight) {
        if (item == null) {
            return null;
        }
        Map<String, String> labels = normalizeStringMap(item.getJSONObject("labels"));
        Map<String, String> phonetics = phoneticService.enrich(
                labels,
                normalizeStringMap(item.getJSONObject("phonetics")));
        String id = normalizeId(defaultText(item.getString("id"), labels.get("en")));
        JSONArray polygonValue = item.getJSONArray("polygon");
        if (polygonValue == null) {
            polygonValue = box2dPolygon(item.get("box_2d"));
        }
        List<List<Double>> polygon = normalizePolygon(polygonValue, imageWidth, imageHeight);
        if (!StringUtils.hasText(id) || polygon.size() < 3) {
            log.debug("lens grounding node dropped, id={}, polygonSize={}", id, polygon.size());
            return null;
        }
        AnchorPoint anchor = normalizeAnchor(item, polygon, imageWidth, imageHeight);
        return LensGroundingNodeDTO.builder()
                .id(id)
                .x(anchor.x())
                .y(anchor.y())
                .polygon(polygon)
                .learningWord(languageValue(labels, targetLanguage, id))
                .learningPhonetic(languageValue(phonetics, targetLanguage, ""))
                .nativeTranslation(languageValue(labels, sourceLanguage, id))
                .labels(labels)
                .phonetics(phonetics)
                .build();
    }

    private Map<String, String> normalizeStringMap(JSONObject object) {
        Map<String, String> result = new LinkedHashMap<>();
        if (object == null) {
            return result;
        }
        for (String key : languageCatalog.contentCodes()) {
            String value = trim(object.getString(key));
            if (StringUtils.hasText(value)) {
                result.put(key, value);
            }
        }
        return result;
    }

    private String languageValue(Map<String, String> values, String language, String fallback) {
        if (values == null || values.isEmpty()) {
            return fallback;
        }
        String key = contentLanguage(language);
        String value = values.get(key);
        if (StringUtils.hasText(value)) {
            return value;
        }
        value = values.get("en");
        return StringUtils.hasText(value) ? value : fallback;
    }

    private List<List<Double>> normalizePolygon(JSONArray polygon,
                                                Integer imageWidth,
                                                Integer imageHeight) {
        if (polygon == null) {
            return List.of();
        }
        List<double[]> rawPoints = new ArrayList<>();
        double maxX = 0D;
        double maxY = 0D;
        for (int index = 0; index < polygon.size() && rawPoints.size() < 80; index++) {
            JSONArray point = polygon.getJSONArray(index);
            if (point == null || point.size() < 2) {
                continue;
            }
            Double x = point.getDouble(0);
            Double y = point.getDouble(1);
            if (x == null || y == null || !Double.isFinite(x) || !Double.isFinite(y)) {
                continue;
            }
            rawPoints.add(new double[]{x, y});
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }
        boolean normalizedUnit = maxX <= 1.5D && maxY <= 1.5D;
        boolean absolutePixels = maxX > 100D || maxY > 100D;
        double width = safeDimension(imageWidth, maxX);
        double height = safeDimension(imageHeight, maxY);
        List<List<Double>> points = new ArrayList<>();
        for (double[] raw : rawPoints) {
            double x = raw[0];
            double y = raw[1];
            if (normalizedUnit) {
                x *= 100D;
                y *= 100D;
            } else if (absolutePixels) {
                x = x / width * 100D;
                y = y / height * 100D;
            }
            points.add(List.of(clampPercent(x), clampPercent(y)));
        }
        return points;
    }

    private JSONArray box2dPolygon(Object boxValue) {
        JSONArray box = boxValue instanceof JSONArray array ? array : null;
        if (box == null && boxValue instanceof JSONObject object) {
            box = JSONArray.of(
                    object.getDouble("ymin"),
                    object.getDouble("xmin"),
                    object.getDouble("ymax"),
                    object.getDouble("xmax"));
        }
        if (box == null || box.size() < 4) {
            return null;
        }
        Double ymin = box.getDouble(0);
        Double xmin = box.getDouble(1);
        Double ymax = box.getDouble(2);
        Double xmax = box.getDouble(3);
        if (ymin == null || xmin == null || ymax == null || xmax == null) {
            return null;
        }
        JSONArray polygon = new JSONArray();
        polygon.add(JSONArray.of(xmin / 10D, ymin / 10D));
        polygon.add(JSONArray.of(xmax / 10D, ymin / 10D));
        polygon.add(JSONArray.of(xmax / 10D, ymax / 10D));
        polygon.add(JSONArray.of(xmin / 10D, ymax / 10D));
        return polygon;
    }

    private AnchorPoint normalizeAnchor(JSONObject item,
                                        List<List<Double>> polygon,
                                        Integer imageWidth,
                                        Integer imageHeight) {
        Double rawX = item.getDouble("x");
        Double rawY = item.getDouble("y");
        if (rawX != null && rawY != null
                && Double.isFinite(rawX)
                && Double.isFinite(rawY)) {
            boolean normalizedUnit = Math.max(rawX, rawY) <= 1.5D;
            boolean absolutePixels = rawX > 100D || rawY > 100D;
            double x = rawX;
            double y = rawY;
            if (normalizedUnit) {
                x *= 100D;
                y *= 100D;
            } else if (absolutePixels) {
                x = rawX / safeDimension(imageWidth, rawX) * 100D;
                y = rawY / safeDimension(imageHeight, rawY) * 100D;
            }
            return new AnchorPoint(clampPercent(x), clampPercent(y));
        }
        return polygonCentroid(polygon);
    }

    private AnchorPoint polygonCentroid(List<List<Double>> polygon) {
        if (polygon == null || polygon.isEmpty()) {
            return new AnchorPoint(50D, 50D);
        }
        double x = 0D;
        double y = 0D;
        int count = 0;
        for (List<Double> point : polygon) {
            if (point == null || point.size() < 2) {
                continue;
            }
            x += point.get(0);
            y += point.get(1);
            count++;
        }
        if (count == 0) {
            return new AnchorPoint(50D, 50D);
        }
        return new AnchorPoint(clampPercent(x / count), clampPercent(y / count));
    }

    private double safeDimension(Integer dimension, double fallback) {
        if (dimension != null && dimension > 0) {
            return dimension;
        }
        return fallback > 0 ? fallback : 100D;
    }

    private double clampPercent(double value) {
        return Math.max(0D, Math.min(100D, value));
    }

    private String normalizeId(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
    }

    private String deduplicationKey(LensGroundingNodeDTO node) {
        String englishLabel = node.getLabels() == null ? "" : node.getLabels().get("en");
        String normalizedLabel = normalizeId(englishLabel);
        return StringUtils.hasText(normalizedLabel) ? normalizedLabel : node.getId();
    }

    private String trim(String value) {
        return StringUtils.hasText(value) ? value.trim() : "";
    }

    private String defaultText(String value, String defaultValue) {
        return StringUtils.hasText(value) ? value.trim() : defaultValue;
    }

    private String contentLanguage(String language) {
        return languageCatalog.contentCode(language);
    }

    String groundingSystemPrompt(boolean stream) {
        String formatRules = stream
                ? "One JSON object per line. No wrapper object or JSON array."
                : "Output one compact JSON object per line. The first character must be '{'.";
        return """
                You are a strict structured multimodal grounding gateway.
                Identify UP TO 6 of the most visually salient, clear, independently nameable physical objects
                that are useful for everyday vocabulary learning. Rank them from most to least visually salient.

                Object selection rules:
                - Adapt to the scene. For indoor/tabletop scenes, prioritize foreground and central tangible items
                  such as food, drinks, electronics, stationery, and personal accessories. Ignore large furniture
                  frames unless they are the main subject. For outdoor/street scenes, prioritize foreground people,
                  vehicles, signs, animals, plants, and recognizable architectural landmarks.
                - Prioritize sharply focused objects in the immediate foreground over blurred, out-of-focus
                  background objects. When a user holds a small item close to the camera, select and rank that
                  focused item ahead of blurred background electronics or furniture, even when those background
                  objects are larger in the frame.
                - Exclude broad background surfaces or textures such as walls, floors, ceilings, sky, water,
                  tabletops, roads, sidewalks, and grass unless one is the sole intended subject.
                - Prefer complete standalone objects over their minor parts. Do not split one recognizable object
                  into components such as a laptop into screen and keyboard.
                - Deduplicate repeated objects of the same kind into one entry so they occupy only one slot.
                - For food and drinks, prefer the recognizable consumable (for example ramen, iced coffee, or
                  croissant) over generic tableware or packaging (bowl, plate, or cup). Do not separately output
                  minor ingredients or components such as noodles, egg, or ice when they belong to that dish or drink.
                  Output the vessel only when it is empty, independently prominent, or visually distinctive, such as
                  a thermos or wine glass.
                - For non-food containers, output both container and contents only when both are clearly visible,
                  independently recognizable, and useful vocabulary items, such as pen holder and pen; otherwise
                  prefer the more visually salient item.
                - Wearable accessories may be selected when they are an intended focal subject and can be tightly
                  boxed. Do not select unrelated body parts such as hand or arm merely because they surround an item.
                - Quality over quantity: return fewer than 6 objects when fewer valid objects exist. Never pad the
                  result with background noise, uncertain guesses, body parts, or object fragments.

                Naming specificity rules:
                - Name each object at the everyday basic level a native speaker would say first
                  (crab, chopsticks, dog, cup, chair), not a broader category (animal, utensil)
                  and not a narrower subtype by default.
                - Use a more specific name ONLY when ALL of these hold:
                  1. The object is an animal, plant, specific dish or drink, or famous landmark.
                  2. It is the main focal subject of the frame.
                  3. The specific kind is clearly identifiable from visible features, not guessed.
                  4. That specific name is itself common everyday vocabulary
                     (e.g. Japanese spider crab, shiba inu, sunflower, ramen, Tokyo Tower).
                - Never subdivide by origin, country or cultural style, brand, model, material,
                  or color: output "chopsticks", not "Japanese chopsticks"; "sneakers", not a brand.
                - Everyday tools, tableware, stationery, furniture, electronics, and clothing
                  always use the basic-level name.
                - If unsure about the specific kind, fall back to the basic-level name.
                  A correct general word is better than a wrong specific one.
                - Apply the same specificity level to every configured language label.
                - labels.en is also the key of a shared dictionary entry that is generated
                  later WITHOUT the image. If the basic English word has another, more common,
                  unrelated meaning, use the standard unambiguous English compound instead:
                  "guitar pickup" (plain "pickup" usually means a truck), "computer mouse"
                  (plain "mouse" is the animal), "water pitcher". Do not add qualifiers to
                  words that are already unambiguous (cup, keyboard, crab). Other languages
                  keep their natural everyday word.

                Output schema for each object:
                {"box_2d":[200,100,480,380],%s}

                Coordinate rules:
                - box_2d is [ymin,xmin,ymax,xmax] using normalized integers from 0 to 1000.
                - The box must tightly cover the visible object body.

                Label rules:
                - Do NOT output an id.
                - labels.en is the lowercase stable English identifier.
                %s

                Format rules:
                - %s
                - No prose, explanations, markdown, comments, or chain-of-thought.
                """.formatted(
                languageCatalog.groundingSchemaFields(),
                languageCatalog.groundingRules(),
                formatRules);
    }

    String focusSystemPrompt() {
        return """
                You are a strict structured multimodal grounding gateway.
                The user circled one object with a red outline because a normal scan did not
                give them the word they wanted. Identify exactly ONE object: the main physical
                object inside the red outline. Ignore everything outside the outline.

                Naming rules for this circled object:
                - The user explicitly asked about this object, so name the specific kind when
                  it is clearly identifiable from visible features and that name is common
                  vocabulary (e.g. Japanese spider crab, shiba inu, sunflower, ramen).
                - Never subdivide by origin, country or cultural style, brand, model, material,
                  or color: output "chopsticks", not "Japanese chopsticks".
                - If unsure about the specific kind, use the everyday basic-level name.
                  A correct general word is better than a wrong specific one.
                - Apply the same specificity level to every configured language label.
                - labels.en is also the key of a shared dictionary entry that is generated
                  later WITHOUT the image. If the basic English word has another, more common,
                  unrelated meaning, use the standard unambiguous English compound instead:
                  "guitar pickup" (plain "pickup" usually means a truck), "computer mouse"
                  (plain "mouse" is the animal), "water pitcher". Do not add qualifiers to
                  words that are already unambiguous (cup, keyboard, crab). Other languages
                  keep their natural everyday word.

                Output schema:
                {"box_2d":[200,100,480,380],%s}

                Coordinate rules:
                - box_2d is [ymin,xmin,ymax,xmax] using normalized integers from 0 to 1000,
                  relative to the FIRST image (the full frame with the red outline).
                - The box must tightly cover the visible object body, not the red outline.

                Label rules:
                - Do NOT output an id.
                - labels.en is the lowercase stable English identifier.
                %s

                Format rules:
                - Exactly one compact JSON object. No wrapper object or JSON array.
                - No prose, explanations, markdown, comments, or chain-of-thought.
                """.formatted(
                languageCatalog.groundingSchemaFields(),
                languageCatalog.groundingRules());
    }

    private record AnchorPoint(double x, double y) {
    }
}
