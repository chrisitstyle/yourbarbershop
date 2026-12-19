package pl.barbershopproject.barbershop.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPatternParser;

import static org.assertj.core.api.Assertions.assertThat;

/** Tests the MVC parser in isolation, including the shared defaults before any profile overrides. */
class MvcPathMatchingTest {

    @ParameterizedTest
    @CsvSource({"main, ''", "main, dev", "main, prod", "test, test", "test, integration-test"})
    void mvcUsesSpringSecurityDefaultPathParser(String resources, String profile) {
        new WebApplicationContextRunner()
                .withPropertyValues("spring.config.location=file:./src/" + resources + "/resources/",
                        "spring.profiles.active=" + profile)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(WebMvcAutoConfiguration.class))
                .withUserConfiguration(WebConfig.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var mapping = context.getBean(RequestMappingHandlerMapping.class);
                    var parser = mapping.getPatternParser();
                    assertThat(parser).isNotNull();
                    assertThat(parser.isCaseSensitive()).isEqualTo(PathPatternParser.defaultInstance.isCaseSensitive());
                    assertThat(parser.getPathOptions()).isEqualTo(PathPatternParser.defaultInstance.getPathOptions());
                });
    }
}
