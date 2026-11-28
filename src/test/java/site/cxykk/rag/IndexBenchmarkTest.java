package site.cxykk.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import site.cxykk.rag.IndexBenchmark.Hit;

class IndexBenchmarkTest {
  @Test
  void countsSharedIdsWhenApproximateResultsAreShortOrReordered() {
    var exact = List.of(new Hit(1, .1), new Hit(2, .2), new Hit(3, .3));
    var actual = List.of(new Hit(2, .2), new Hit(4, .4));
    assertThat(IndexBenchmark.overlap(exact, actual)).isEqualTo(1);
    assertThat(IndexBenchmark.overlap(exact, List.of())).isZero();
  }

  @Test
  void usesNearestRankOnCombinedLatencySamples() {
    var times = List.of(.9, .1, .6, .2, .4, .3, .5, .7, .8);
    assertThat(IndexBenchmark.percentile(times, .5)).isEqualTo(.5);
    assertThat(IndexBenchmark.percentile(times, .95)).isEqualTo(.9);
  }
}
