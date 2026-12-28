package com.finscope.sec;

import com.finscope.FinScopeProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecClientTest {
    private static final String APPLE = "/submissions/CIK0000320193.json";
    private final FakeSec sec = new FakeSec();

    @AfterEach
    void stop() {
        sec.close();
    }

    @Test
    void readsCompressedJsonAndIdentifiesItself() {
        sec.serve(APPLE, "{\"name\":\"Apple Inc.\"}");
        assertThat(client(1).submissions(320193).orElseThrow().path("name").asString()).isEqualTo("Apple Inc.");
        assertThat(sec.requests.getFirst().userAgent()).isEqualTo("FinScope/1.0 contact@example.com");
    }

    @Test
    void retriesTemporaryFailures() {
        sec.serve(APPLE, "{}");
        sec.failFirst(APPLE, 503, 429);
        assertThat(client(1).submissions(320193)).isPresent();
        assertThat(sec.requests).hasSize(3);
    }

    @Test
    void givesUpAfterTheLastAttempt() {
        sec.failFirst(APPLE, 503, 503, 503, 503);
        assertThatThrownBy(() -> client(1).submissions(320193)).isInstanceOf(SecUnavailableException.class);
        assertThat(sec.requests).hasSize(3);
    }

    @Test
    void doesNotRetryARefusal() {
        sec.failFirst(APPLE, 403);
        assertThatThrownBy(() -> client(1).submissions(320193)).hasMessageContaining("403");
        assertThat(sec.requests).hasSize(1);
    }

    @Test
    void missingCompanyIsEmptyNotAnError() {
        assertThat(client(1).companyFacts(1)).isEmpty();
    }

    @Test
    void spacesOutRequests() {
        SecClient client = client(100);
        long start = System.nanoTime();
        for (int i = 0; i < 4; i++) {
            client.companyFacts(1);
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(300));
    }

    private SecClient client(int intervalMillis) {
        var settings = new FinScopeProperties.Sec(sec.url(), sec.url(), "contact@example.com",
                Duration.ofMillis(intervalMillis), Duration.ofSeconds(5), 3, Duration.ofMillis(1));
        return new SecClient(new FinScopeProperties(settings, Duration.ofHours(24), null, null), JsonMapper.builder().build());
    }
}
