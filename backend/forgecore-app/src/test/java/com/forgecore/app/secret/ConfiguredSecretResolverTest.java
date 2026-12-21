package com.forgecore.app.secret;
import static org.assertj.core.api.Assertions.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
class ConfiguredSecretResolverTest {
  @TempDir Path temp;
  @Test void resolvesFileAndRejectsUnsupportedSchemes() throws Exception { Path secret = temp.resolve("secret.txt"); Files.writeString(secret, "value-123\n"); assertThat(new ConfiguredSecretResolver().resolve("file:" + secret)).isEqualTo("value-123"); assertThatThrownBy(() -> new ConfiguredSecretResolver().resolve("plain:value")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unsupported secretRef"); }
}
