package az.facebook.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import az.facebook.exception.WorkerIdUnavailableException;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class SnowflakeIdGeneratorTest {

    private static SnowflakeIdGenerator active(long workerId) {
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator();
        generator.activate(workerId, 0, System.currentTimeMillis() + 60_000,
                System.nanoTime() + TimeUnit.SECONDS.toNanos(60));
        return generator;
    }

    @Test
    void idsAreUniqueIncreasingAndCarryWorkerAndTime() {
        SnowflakeIdGenerator generator = active(7);
        long before = System.currentTimeMillis();
        Set<Long> seen = new HashSet<>();
        long previous = 0;
        for (int i = 0; i < 20_000; i++) { // > 4096: crosses into following milliseconds
            long id = generator.nextId();
            assertThat(id).isGreaterThan(previous);
            assertThat(seen.add(id)).isTrue();
            previous = id;
        }
        assertThat(SnowflakeIdGenerator.workerIdOf(previous)).isEqualTo(7);
        assertThat(SnowflakeIdGenerator.timestampOf(previous)).isBetween(before, System.currentTimeMillis());
    }

    @Test
    void refusesWithoutALease() {
        assertThatThrownBy(() -> new SnowflakeIdGenerator().nextId()).isInstanceOf(WorkerIdUnavailableException.class);

        SnowflakeIdGenerator generator = active(1);
        generator.deactivate();
        assertThatThrownBy(generator::nextId).isInstanceOf(WorkerIdUnavailableException.class);
    }
}
