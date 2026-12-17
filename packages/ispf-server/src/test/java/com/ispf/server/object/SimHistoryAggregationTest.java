package com.ispf.server.object;

import com.ispf.server.history.VariableHistoryService.VariableHistoryBucket;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SimHistoryAggregationTest {
    @Test
    void includesBothPartialBucketsAndNeverRequestsATruncatedWindow() {
        Instant origin = Instant.EPOCH;
        assertThat(SimObjectAccessService.historyBucket(origin, origin.plusSeconds(300 * 3600))).isEqualTo("1h");
        assertThat(SimObjectAccessService.historyBucket(origin, origin.plusSeconds(1998 * 3600))).isEqualTo("1h");
        assertThat(SimObjectAccessService.historyBucket(origin, origin.plusSeconds(1999 * 3600))).isEqualTo("6h");
        assertThat(SimObjectAccessService.historyBucket(origin, origin.plusSeconds(2000 * 3600))).isEqualTo("6h");
        assertThat(SimObjectAccessService.historyBucket(origin, origin.plusSeconds(12000 * 3600))).isEqualTo("1d");
        assertThatThrownBy(() -> SimObjectAccessService.historyBucket(origin, origin.plusSeconds(2000L * 86400)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void weightsPartialHoursByValidSampleCount() {
        assertThat(SimObjectAccessService.weightedMean(List.of(
                new VariableHistoryBucket(Instant.EPOCH, 10.0, null, null, 1),
                new VariableHistoryBucket(Instant.EPOCH.plusSeconds(3600), 30.0, null, null, 3),
                new VariableHistoryBucket(Instant.EPOCH.plusSeconds(7200), null, null, null, 7))))
                .contains(25.0);
    }
}
