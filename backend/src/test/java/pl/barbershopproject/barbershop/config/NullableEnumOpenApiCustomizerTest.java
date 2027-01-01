package pl.barbershopproject.barbershop.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class NullableEnumOpenApiCustomizerTest {

    private final NullableEnumOpenApiCustomizer customizer = new NullableEnumOpenApiCustomizer();

    @Test
    void addsNullOnlyToNullableEnums() {
        Schema<String> nullableEnum = enumSchema("string", "null");
        Schema<String> requiredEnum = enumSchema("string");
        Schema<String> nullableText = new Schema<String>().types(Set.of("string", "null"));

        customizer.customise(documentWith(new Schema<>()
                .addProperty("nullableEnum", nullableEnum)
                .addProperty("requiredEnum", requiredEnum)
                .addProperty("nullableText", nullableText)));

        assertThat(nullableEnum.getEnum()).containsExactly("FIRST", "SECOND", null);
        assertThat(requiredEnum.getEnum()).containsExactly("FIRST", "SECOND");
        assertThat(nullableText.getEnum()).isNull();
    }

    @Test
    void leavesSharedEnumComponentsAndTheirReferencesUnchanged() {
        Schema<String> sharedEnum = enumSchema("string", "null");
        Schema<Object> reference = new Schema<>().$ref("#/components/schemas/SharedEnum");
        OpenAPI document = documentWith(new Schema<>().addProperty("shared", reference));
        document.getComponents().addSchemas("SharedEnum", sharedEnum);

        customizer.customise(document);

        assertThat(sharedEnum.getEnum()).containsExactly("FIRST", "SECOND");
        assertThat(reference.getEnum()).isNull();
        assertThat(reference.get$ref()).isEqualTo("#/components/schemas/SharedEnum");
    }

    @Test
    void repeatedCustomizationAddsNullOnce() {
        Schema<String> nullableEnum = enumSchema("string", "null");
        OpenAPI document = documentWith(new Schema<>().addProperty("nullableEnum", nullableEnum));

        customizer.customise(document);
        customizer.customise(document);
        customizer.customise(document);

        assertThat(nullableEnum.getEnum()).containsExactly("FIRST", "SECOND", null);
    }

    private static Schema<String> enumSchema(String... types) {
        Schema<String> schema = new Schema<>();
        schema.setTypes(new LinkedHashSet<>(List.of(types)));
        schema.setEnum(List.of("FIRST", "SECOND"));
        return schema;
    }

    private static OpenAPI documentWith(Schema<?> component) {
        return new OpenAPI().components(new Components().addSchemas("Component", component));
    }
}
