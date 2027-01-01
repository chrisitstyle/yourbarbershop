package pl.barbershopproject.barbershop.integration;

import tools.jackson.databind.JsonNode;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Checks JSON values against the subset of OpenAPI 3.1 schema keywords used by this API. */
public final class OpenApiSchemaValidator {

    private final JsonNode document;

    /** @param document generated OpenAPI document used to resolve local references */
    public OpenApiSchemaValidator(JsonNode document) {
        this.document = document;
    }

    /**
     * Treats properties absent from the schema as violations, so that undocumented fields are detected.
     *
     * @param value JSON value to check
     * @param schema schema expected to describe the value
     * @param location label used to identify the value in reported violations
     * @return detected violations, or an empty list for a valid value
     */
    public List<String> validate(JsonNode value, JsonNode schema, String location) {
        List<String> violations = new ArrayList<>();
        collectViolations(value, schema, location, violations);
        return violations;
    }

    private void collectViolations(JsonNode value, JsonNode schema, String location, List<String> violations) {
        if (schema.has("$ref")) {
            JsonNode target = document.at(schema.get("$ref").asString().substring(1));
            collectViolations(value, target, location, violations);
        }
        if (schema.has("anyOf") && schema.get("anyOf").valueStream()
                .noneMatch(alternative -> validate(value, alternative, location).isEmpty())) {
            violations.add("%s: %s does not match any alternative".formatted(location, value));
        }
        if (schema.has("type") && !matchesDeclaredType(value, schema.get("type"))) {
            violations.add("%s: %s does not match type %s".formatted(location, value, schema.get("type")));
            return;
        }
        if (schema.has("enum") && schema.get("enum").valueStream().noneMatch(value::equals)) {
            violations.add("%s: %s is not one of %s".formatted(location, value, schema.get("enum")));
        }

        if (value.isString()) {
            collectStringViolations(value.asString(), schema, location, violations);
        } else if (value.isNumber()) {
            collectNumberViolations(value, schema, location, violations);
        } else if (value.isArray() && schema.has("items")) {
            for (int index = 0; index < value.size(); index++) {
                collectViolations(value.get(index), schema.get("items"), location + "/" + index, violations);
            }
        } else if (value.isObject()) {
            collectObjectViolations(value, schema, location, violations);
        }
    }

    private void collectObjectViolations(JsonNode value, JsonNode schema, String location, List<String> violations) {
        for (JsonNode requiredProperty : schema.path("required")) {
            if (!value.has(requiredProperty.asString())) {
                violations.add("%s: missing required %s".formatted(location, requiredProperty));
            }
        }

        JsonNode properties = schema.path("properties");
        JsonNode additionalProperties = schema.path("additionalProperties");
        for (String name : value.propertyNames()) {
            String propertyLocation = location + "." + name;
            if (properties.has(name)) {
                collectViolations(value.get(name), properties.get(name), propertyLocation, violations);
            } else if (additionalProperties.isObject()) {
                collectViolations(value.get(name), additionalProperties, propertyLocation, violations);
            } else if (properties.isObject()) {
                violations.add(propertyLocation + ": undocumented property");
            }
        }
    }

    private static void collectStringViolations(
            String value, JsonNode schema, String location, List<String> violations) {
        int length = value.codePointCount(0, value.length());
        if (length < schema.path("minLength").asInt(0) || length > schema.path("maxLength").asInt(Integer.MAX_VALUE)) {
            violations.add("%s: invalid length of \"%s\"".formatted(location, value));
        }
        if (schema.has("pattern") && !Pattern.compile(schema.get("pattern").asString()).matcher(value).find()) {
            violations.add("%s: \"%s\" does not match the pattern".formatted(location, value));
        }
        if (!matchesDateFormat(value, schema.path("format").asString(""))) {
            violations.add("%s: \"%s\" does not match the format".formatted(location, value));
        }
    }

    private static void collectNumberViolations(
            JsonNode value, JsonNode schema, String location, List<String> violations) {
        boolean belowMinimum = schema.has("minimum")
                && value.decimalValue().compareTo(schema.get("minimum").decimalValue()) < 0;
        boolean aboveMaximum = schema.has("maximum")
                && value.decimalValue().compareTo(schema.get("maximum").decimalValue()) > 0;
        if (belowMinimum || aboveMaximum) {
            violations.add("%s: %s is out of range".formatted(location, value));
        }
    }

    private static boolean matchesDateFormat(String value, String format) {
        try {
            switch (format) {
                case "date-time" -> OffsetDateTime.parse(value);
                case "date" -> LocalDate.parse(value);
                default -> {
                    return true;
                }
            }
            return true;
        } catch (DateTimeException ignored) {
            return false;
        }
    }

    private static boolean matchesDeclaredType(JsonNode value, JsonNode declaredType) {
        if (declaredType.isArray()) {
            return declaredType.valueStream().anyMatch(type -> matchesType(value, type.asString()));
        }
        return matchesType(value, declaredType.asString());
    }

    private static boolean matchesType(JsonNode value, String type) {
        return switch (type) {
            case "null" -> value.isNull();
            case "string" -> value.isString();
            case "boolean" -> value.isBoolean();
            case "integer" -> value.isIntegralNumber();
            case "number" -> value.isNumber();
            case "array" -> value.isArray();
            case "object" -> value.isObject();
            default -> false;
        };
    }
}
