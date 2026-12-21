package com.forgecore.app.artifact;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
class ArtifactDiffServiceTest {
  @Test void reportsAddedAndRemovedLines() { var diff = new ArtifactDiffService().diff("a", "b", "text/plain", "one\ntwo".getBytes(), "two\nthree".getBytes()); assertThat(diff.added()).containsExactly("three"); assertThat(diff.removed()).containsExactly("one"); }
  @Test void marksImagesAsBinary() { var diff = new ArtifactDiffService().diff("a", "b", "image/png", new byte[]{1}, new byte[]{2}); assertThat(diff.binary()).isTrue(); }
}
