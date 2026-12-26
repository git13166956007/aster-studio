package io.github.git13166956007.aster.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

class ApplicationConfigBindingTest {
    @Test
    void bindsKmsPropertiesUnderAsterSecurityKms() throws Exception {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load("application", new ClassPathResource("application.yml"));

        assertThat(sources).isNotEmpty();
        assertThat(sources.stream().anyMatch(s -> s.containsProperty("aster.security.kms.previous-secret-id"))).isTrue();
        assertThat(sources.stream().anyMatch(s -> s.containsProperty("aster.security.kms.previous-secret-field"))).isTrue();
        assertThat(sources.stream().anyMatch(s -> s.containsProperty("aster.security.kms.region"))).isTrue();
        assertThat(sources.stream().anyMatch(s -> s.containsProperty("aster.security.kms.endpoint"))).isTrue();
    }
}
