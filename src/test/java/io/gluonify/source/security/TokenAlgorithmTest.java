package io.gluonify.source.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/**
 * Charm signs its tokens ES256 only: a restriction of the algorithm in the production configuration, if there is one, must be that one, or every real token is
 * answered 401.
 *
 * @author David CABILLIC
 */
class TokenAlgorithmTest {

    private static final String ALGORITHM = "quarkus\\.oidc\\.(.+\\.)?token\\.signature-algorithm";

    @Test
    void noRestrictionOfTheAlgorithmExcludesTheOneOfCharm() throws IOException {

        final SmallRyeConfig config = new SmallRyeConfigBuilder().addDefaultInterceptors().withProfile("prod")
                .withSources(new PropertiesConfigSource(Path.of("src/main/resources/application.properties").toUri().toURL(), 250)).build();
        final List<String> others = StreamSupport.stream(config.getPropertyNames().spliterator(), false).filter(name -> name.matches(ALGORITHM))
                .map(name -> name + "=" + config.getConfigValue(name).getValue()).filter(line -> !line.toUpperCase(Locale.ROOT).endsWith("=ES256")).toList();
        assertEquals(List.of(), others);
    }
}
