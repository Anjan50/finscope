package com.finscope;

import com.finscope.company.ListingDirectory;
import com.finscope.sec.FakeSec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** The full company list, on the H2 database FinScope uses out of the box. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:h2:mem:directory;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "finscope.monitor.enabled=false", "finscope.sec.contact=contact@example.com", "finscope.sec.min-interval=1ms"})
class DirectorySyncTest {
    private static final FakeSec SEC = new FakeSec();
    private static final String PATH = "/files/company_tickers_exchange.json";

    @Autowired ListingDirectory directory;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("finscope.sec.files-url", SEC::url);
    }

    @AfterAll
    static void stop() {
        SEC.close();
    }

    @Test
    void replacesTheListButNeverWithATruncatedOne() {
        SEC.serve(PATH, listOf(3));
        ReflectionTestUtils.invokeMethod(directory, "syncWithSec");
        assertThat(directory.require("AAPL").getName()).isEqualTo("Apple Inc.");
        assertThat(directory.status().complete()).isFalse();

        SEC.serve(PATH, listOf(1_500));
        ReflectionTestUtils.invokeMethod(directory, "syncWithSec");
        assertThat(directory.status()).isEqualTo(new ListingDirectory.Status(1_500, true));
        assertThat(directory.search("company 1499", 5)).singleElement()
                .satisfies(l -> assertThat(l.getTicker()).isEqualTo("T1499"));
    }

    private static String listOf(int count) {
        return IntStream.range(0, count).mapToObj(i -> "[%d,\"Company %d\",\"T%d\",null]".formatted(i + 1, i, i))
                .collect(Collectors.joining(",", "{\"fields\":[\"cik\",\"name\",\"ticker\",\"exchange\"],\"data\":[", "]}"));
    }
}
