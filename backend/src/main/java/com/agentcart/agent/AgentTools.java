package com.agentcart.agent;

import com.agentcart.cart.CartService;
import com.agentcart.catalog.CatalogService;
import com.agentcart.checkout.CheckoutService;
import com.agentcart.config.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

@Component
final class AgentTools {
    private static final Pattern MONEY = Pattern.compile("[0-9]{1,10}(?:\\.[0-9]{1,2})?");
    private static final Field PRODUCT = id("productId");
    private static final Field QUERY = text("q", 120);
    private static final Field CATEGORY = text("category", 50);
    private static final Field MAX_PRICE = money("maxPrice", false);
    private static final Field LIMIT = integer("limit", 1, 12, false);
    private static final Field QUANTITY = integer("quantity", 1, 10000, true);
    private static final Field STOCK = new Field("inStock", false, Map.of("type", "boolean"), JsonNode::isBoolean);
    private static final Field IDS = new Field("ids", true,
            Map.of("type", "array", "minItems", 2, "maxItems", 4, "uniqueItems", true, "items", PRODUCT.schema()),
            value -> value.isArray() && value.size() >= 2 && value.size() <= 4 && validIds(value));

    enum Tool {
        SEARCH("searchProducts", "Search active products. q is a literal substring of name, description or SKU, not a natural-language request. category must exactly match Audio, Creative, Desk, Kitchen or Travel. Omit uncertain filters; try a broader search when no products match.",
                false, QUERY, CATEGORY, MAX_PRICE, STOCK, LIMIT),
        DETAILS("getProductDetails", "Get a catalog product with its description, specifications, price and stock.",
                false, PRODUCT),
        COMPARE("compareProducts", "Compare two to four distinct product IDs and aligned specifications.", false, IDS),
        INVENTORY("checkInventory", "Read current availability and stock for a product.", false, PRODUCT),
        RECOMMEND("getRecommendations", "Rank matching in-stock products by price and availability. q is a literal substring; category must exactly match Audio, Creative, Desk, Kitchen or Travel. Omit uncertain filters.",
                false, QUERY, CATEGORY, MAX_PRICE, LIMIT),
        CART("getCart", "Read the shopper's current cart and budget.", false),
        ADD("addToCart", "Add this quantity to the session cart. Requires a matching confirmed action.", true, PRODUCT, QUANTITY),
        REMOVE("removeFromCart", "Remove the entire product line. Requires a matching confirmed action.", true, PRODUCT),
        BUDGET("updateBudget", "Set a positive USD budget or clear it with null. Requires a matching confirmed action.",
                true, money("amount", true)),
        VALIDATE("validateBudget", "Validate the current cart's budget, inventory and checkout eligibility.", false),
        PREPARE("prepareCheckout", "Create a review proposal only. Requires a confirmed action. Human approval happens in the storefront.",
                true);

        final String name;
        final String description;
        final boolean writes;
        final List<Field> fields;

        Tool(String name, String description, boolean writes, Field... fields) {
            this.name = name;
            this.description = description;
            this.writes = writes;
            this.fields = List.of(fields);
        }

        Map<String, Object> definition() {
            Map<String, Object> properties = new LinkedHashMap<>();
            List<String> required = new ArrayList<>();
            for (Field field : fields) {
                properties.put(field.name(), field.schema());
                if (field.required()) required.add(field.name());
            }
            Map<String, Object> schema = Map.of("type", "object", "properties", properties,
                    "required", required, "additionalProperties", false);
            return Map.of("type", "function", "function",
                    Map.of("name", name, "description", description, "parameters", schema));
        }
    }

    private final ObjectMapper json;
    private final ObjectReader argumentsReader;
    private final CatalogService catalog;
    private final CartService carts;
    private final CheckoutService checkout;
    private final Map<String, Tool> byName = new LinkedHashMap<>();

    AgentTools(ObjectMapper json, CatalogService catalog, CartService carts, CheckoutService checkout) {
        this.json = json;
        this.catalog = catalog;
        this.carts = carts;
        this.checkout = checkout;
        this.argumentsReader = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
        for (Tool tool : Tool.values()) byName.put(tool.name, tool);
    }

    List<JsonNode> definitions() {
        return byName.values().stream().<JsonNode>map(tool -> json.valueToTree(tool.definition())).toList();
    }

    Tool find(String name) {
        return byName.get(name);
    }

    JsonNode parse(Tool tool, String raw) {
        if (raw.length() > 2048) throw invalid();
        try {
            return validate(tool, argumentsReader.readTree(raw));
        } catch (JsonProcessingException exception) {
            throw invalid();
        }
    }

    JsonNode validate(Tool tool, JsonNode args) {
        if (args == null || !args.isObject() || args.size() > tool.fields.size()) throw invalid();
        var supplied = args.fieldNames();
        while (supplied.hasNext()) {
            String name = supplied.next();
            if (tool.fields.stream().noneMatch(field -> field.name().equals(name))) throw invalid();
        }
        ObjectNode normalized = json.createObjectNode();
        for (Field field : tool.fields) {
            JsonNode value = args.get(field.name());
            if (value == null) {
                if (field.required()) throw invalid();
            } else {
                if (!field.valid().test(value)) throw invalid();
                normalized.set(field.name(), value);
            }
        }
        if (tool == Tool.BUDGET && !normalized.path("amount").isNull()) {
            normalized.put("amount", decimal(normalized, "amount").setScale(2).toPlainString());
        }
        return normalized;
    }

    Object execute(Tool tool, JsonNode args, String owner) {
        long id = args.path("productId").asLong();
        return switch (tool) {
            case SEARCH -> catalog.search(args.path("q").asText(null), args.path("category").asText(null),
                    decimal(args, "maxPrice"), args.path("inStock").asBoolean(), 0, args.path("limit").asInt(6));
            case DETAILS -> catalog.get(id);
            case COMPARE -> {
                List<Long> ids = new ArrayList<>();
                args.path("ids").forEach(value -> ids.add(value.longValue()));
                yield catalog.compare(ids);
            }
            case INVENTORY -> catalog.inventory(id);
            case RECOMMEND -> catalog.recommend(args.path("q").asText(null), args.path("category").asText(null),
                    decimal(args, "maxPrice"), args.path("limit").asInt(6));
            case CART, VALIDATE -> carts.get(owner);
            case ADD -> carts.add(owner, id, args.path("quantity").intValue());
            case REMOVE -> carts.remove(owner, id);
            case BUDGET -> carts.setBudget(owner, decimal(args, "amount"));
            case PREPARE -> checkout.prepare(owner);
        };
    }

    private static BigDecimal decimal(JsonNode args, String key) {
        JsonNode value = args.path(key);
        return value.isTextual() ? new BigDecimal(value.textValue()) : null;
    }

    private static Field id(String name) {
        return new Field(name, true, Map.of("type", "integer", "minimum", 1),
                value -> value.isIntegralNumber() && value.canConvertToLong() && value.longValue() > 0);
    }

    private static Field integer(String name, int minimum, int maximum, boolean required) {
        return new Field(name, required, Map.of("type", "integer", "minimum", minimum, "maximum", maximum),
                value -> value.isIntegralNumber() && value.canConvertToInt()
                        && value.intValue() >= minimum && value.intValue() <= maximum);
    }

    private static Field text(String name, int max) {
        return new Field(name, false, Map.of("type", "string", "maxLength", max),
                value -> value.isTextual() && value.textValue().length() <= max);
    }

    private static Field money(String name, boolean budget) {
        Map<String, Object> string = Map.of("type", "string", "pattern", "^" + MONEY.pattern() + "$");
        Map<String, Object> schema = budget ? Map.of("anyOf", List.of(string, Map.of("type", "null"))) : string;
        return new Field(name, budget, schema, value -> (budget && value.isNull()) ||
                (value.isTextual() && MONEY.matcher(value.textValue()).matches()
                        && (!budget || new BigDecimal(value.textValue()).signum() > 0)));
    }

    private static boolean validIds(JsonNode list) {
        var ids = new HashSet<Long>();
        for (JsonNode id : list) {
            if (!PRODUCT.valid().test(id) || !ids.add(id.longValue())) return false;
        }
        return true;
    }

    private static ApiException invalid() {
        return ApiException.invalid("Tool arguments do not match the declared schema.");
    }

    private record Field(String name, boolean required, Map<String, Object> schema, Predicate<JsonNode> valid) {}
}
