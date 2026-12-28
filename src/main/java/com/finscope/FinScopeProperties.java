package com.finscope;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.time.Duration;

@Validated
@ConfigurationProperties("finscope")
public record FinScopeProperties(@NotNull @Valid Sec sec, @NotNull Duration cacheTtl, @NotNull Monitor monitor,
                                 @NotNull @Valid Ai ai) {

    public record Sec(@NotNull URI dataUrl, @NotNull URI filesUrl, String contact, @NotNull Duration minInterval,
                      @NotNull Duration timeout, @Min(1) int maxAttempts, @NotNull Duration retryBackoff) {
        public boolean hasContact() {
            return contact != null && !contact.isBlank();
        }

        public String userAgent() {
            return hasContact() ? "FinScope/1.0 " + contact.strip() : "FinScope/1.0";
        }
    }

    /** The assistant is off unless there is a key. */
    public record Ai(String apiKey, @NotBlank String model, @NotNull URI url) {
        public boolean hasKey() {
            return apiKey != null && !apiKey.isBlank();
        }

        /** Leaves the key out, so it cannot reach a log. */
        @Override
        public String toString() {
            return "Ai[model=" + model + ", url=" + url + "]";
        }
    }

    public record Monitor(boolean enabled, @NotNull Duration interval) {}
}
