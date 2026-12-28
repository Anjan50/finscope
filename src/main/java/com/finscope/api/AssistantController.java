package com.finscope.api;

import com.finscope.FinScopeProperties;
import com.finscope.assistant.Assistant;
import com.finscope.assistant.Suggestions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/assistant")
public class AssistantController {
    private static final Duration LONGEST_ANSWER = Duration.ofMinutes(10);

    private final Assistant assistant;
    private final Suggestions suggestions;
    private final String model;

    public AssistantController(Assistant assistant, Suggestions suggestions, FinScopeProperties properties) {
        this.assistant = assistant;
        this.suggestions = suggestions;
        this.model = properties.ai().model();
    }

    public record Status(boolean enabled, String model) {}

    /** Leave conversation out to start a new one. Viewing is the tickers on screen, separated by commas. */
    public record Question(@Size(max = 36) String conversation, @NotBlank @Size(max = 4000) String message,
                           @NotNull @Pattern(regexp = "[A-Za-z0-9.,-]{0,80}") String viewing) {}

    @GetMapping
    public Status status() {
        return new Status(assistant.enabled(), model);
    }

    @GetMapping("/suggestions")
    public List<String> suggestions(
            @RequestParam(defaultValue = "") @Size(max = CompanyController.MAX_COMPARED) List<String> tickers) {
        return suggestions.forCompanies(tickers.stream().filter(t -> !t.isBlank()).toList());
    }

    /** Streams the answer as server-sent events. */
    // Accepting only JSON keeps other websites from posting questions through the user's browser.
    @PostMapping(value = "/chat", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@Valid @RequestBody Question question) {
        if (!assistant.enabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Add a Claude API key to use the assistant.");
        }
        if (question.conversation() != null && !assistant.hasConversation(question.conversation())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This chat has expired. Start a new chat.");
        }
        String id = question.conversation() == null ? assistant.startConversation() : question.conversation();
        var emitter = new SseEmitter(LONGEST_ANSWER.toMillis());
        Thread.ofVirtual().name("assistant").start(() -> {
            try {
                send(emitter, "conversation", Map.of("id", id));
                assistant.answer(id, question.message().strip(), question.viewing(),
                        (event, data) -> send(emitter, event, data));
            } catch (Assistant.ReaderGoneException e) {
                // Nobody is left to tell.
            } finally {
                emitter.complete();
            }
        });
        return emitter;
    }

    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            throw new Assistant.ReaderGoneException();
        }
    }
}
