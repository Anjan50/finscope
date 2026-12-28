package com.finscope.sec;

import com.finscope.FinScopeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;
import java.util.zip.GZIPInputStream;

/** The only class that talks to SEC. Paces requests and retries temporary failures. */
@Component
public class SecClient {
    private static final Logger log = LoggerFactory.getLogger(SecClient.class);

    private final FinScopeProperties.Sec settings;
    private final ObjectMapper json;
    private final HttpClient http;
    private final RequestPacer pacer;

    public SecClient(FinScopeProperties properties, ObjectMapper json) {
        this.settings = properties.sec();
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(settings.timeout()).build();
        this.pacer = new RequestPacer(settings.minInterval());
    }

    /** Company profile and recent filings. Empty if SEC has no such company. */
    public Optional<JsonNode> submissions(long cik) {
        return get(settings.dataUrl().resolve("/submissions/CIK%010d.json".formatted(cik)));
    }

    /** Every tagged figure the company has filed. Empty if it has never filed tagged financials. */
    public Optional<JsonNode> companyFacts(long cik) {
        return get(settings.dataUrl().resolve("/api/xbrl/companyfacts/CIK%010d.json".formatted(cik)));
    }

    /** SEC's list of every listed company. Refused unless a contact is configured. */
    public Optional<JsonNode> tickerDirectory() {
        return get(settings.filesUrl().resolve("/files/company_tickers_exchange.json"));
    }

    private Optional<JsonNode> get(URI uri) {
        var request = HttpRequest.newBuilder(uri)
                .timeout(settings.timeout())
                .header("User-Agent", settings.userAgent())
                .header("Accept-Encoding", "gzip")
                .build();
        for (int attempt = 1; ; attempt++) {
            boolean lastAttempt = attempt >= settings.maxAttempts();
            try {
                pacer.awaitTurn();
                HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream body = response.body()) {
                    int status = response.statusCode();
                    if (status == 200) {
                        return Optional.of(json.readTree(decoded(response, body)));
                    }
                    if (status == 404) {
                        return Optional.empty();
                    }
                    boolean temporary = status == 429 || status >= 500;
                    if (!temporary || lastAttempt) {
                        throw new SecUnavailableException("SEC answered with status " + status + ".");
                    }
                    log.warn("SEC returned {} for {}, attempt {}", status, uri.getPath(), attempt);
                }
                Thread.sleep(settings.retryBackoff().multipliedBy(attempt));
            } catch (IOException | JacksonException e) {
                if (lastAttempt) {
                    throw new SecUnavailableException("Could not read data from SEC.", e);
                }
                log.warn("SEC request for {} failed, attempt {}: {}", uri.getPath(), attempt, e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SecUnavailableException("The SEC request was interrupted.", e);
            }
        }
    }

    private static InputStream decoded(HttpResponse<?> response, InputStream body) throws IOException {
        boolean gzip = response.headers().firstValue("Content-Encoding").filter("gzip"::equalsIgnoreCase).isPresent();
        return gzip ? new GZIPInputStream(body) : body;
    }
}
