package com.finscope.assistant;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.helpers.BetaMessageAccumulator;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.finscope.FinScopeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** Answers questions with Claude, which looks figures up through {@link AssistantTools}. */
@Service
public class Assistant {
    private static final Logger log = LoggerFactory.getLogger(Assistant.class);
    private static final long MAX_TOKENS = 16_000;
    private static final int MAX_ROUNDS = 8;
    private static final int MAX_QUESTIONS = 30;
    private static final int MAX_CONVERSATIONS = 50;

    private static final String INSTRUCTIONS = """
            You are the assistant inside FinScope, a dashboard of company financials taken from SEC filings. The \
            people using it want to understand a company's finances, and many are not accountants.

            Take every company figure from your tools, never from memory. After each figure, cite the filing it came \
            from by copying its source number in square brackets, like [3]. Ratios have no source number, so cite the \
            figures behind them only where it helps. If the tools do not have something, say so.

            The tools hold annual figures and a list of filings, not the text of the filings. They show what changed, \
            not why management says it changed. You may add well-known background from general knowledge when it helps \
            explain a figure, but say plainly that it does not come from the filings, and never present a guess as \
            the reason. Growth across years where a company sold or spun off a business can mislead, because only \
            recent years are restated.

            Answer first, then explain. Use everyday words, and explain an accounting term the first time you need \
            it. Write amounts as people say them, such as $391.0 billion. Keep most answers under 200 words. Use \
            short paragraphs, "-" lists, **bold** and small tables where they help, but no headings.

            Do not tell anyone to buy, sell or hold a security, and do not predict prices. If asked, say that you \
            cannot give investment advice and offer what the figures do show.

            End every answer with two short follow-up questions the user might ask next, which your tools can \
            answer, in exactly this form on a new line:
            <next>First question?|Second question?</next>
            """;

    /** Receives an answer as it is written. */
    public interface Listener {
        void on(String event, Object data);
    }

    /** Thrown by a listener whose reader has gone, to stop paying for an answer nobody will see. */
    public static class ReaderGoneException extends RuntimeException {}

    /** The history only ever grows, which prompt caching and Claude's replayed reasoning both depend on. */
    private static final class Conversation {
        final ReentrantLock lock = new ReentrantLock();
        final Sources sources = new Sources();
        List<BetaMessageParam> history = List.of();
        int questions;
    }

    private static final class CannotAnswerException extends RuntimeException {
        CannotAnswerException(String message) {
            super(message);
        }
    }

    private final AssistantTools tools;
    private final FinScopeProperties.Ai settings;
    private final Clock clock;
    private final Optional<AnthropicClient> claude;
    private final Map<String, Conversation> conversations = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Conversation> eldest) {
            return size() > MAX_CONVERSATIONS;
        }
    };

    Assistant(AssistantTools tools, FinScopeProperties properties, Clock clock) {
        this.tools = tools;
        this.settings = properties.ai();
        this.clock = clock;
        this.claude = settings.hasKey() ? Optional.of(AnthropicOkHttpClient.builder()
                .apiKey(settings.apiKey().strip()).baseUrl(settings.url().toString()).build()) : Optional.empty();
    }

    public boolean enabled() {
        return claude.isPresent();
    }

    public String startConversation() {
        String id = UUID.randomUUID().toString();
        synchronized (conversations) {
            conversations.put(id, new Conversation());
        }
        return id;
    }

    public boolean hasConversation(String id) {
        return find(id) != null;
    }

    /** Sends the listener "lookup", "source", "text" and "working" events, then exactly one "done" or "failed". */
    public void answer(String conversationId, String question, String viewing, Listener listener) {
        Conversation conversation = find(conversationId);
        if (conversation == null || !lock(conversation)) {
            listener.on("failed", Map.of("message", "This chat is still answering your last question."));
            return;
        }
        try {
            conversation.sources.onNew(source -> listener.on("source", source));
            converse(conversation, question, viewing, listener);
            listener.on("done", Map.of());
        } catch (ReaderGoneException e) {
            log.debug("The reader left before the answer finished");
        } catch (CannotAnswerException e) {
            listener.on("failed", Map.of("message", e.getMessage()));
        } catch (AnthropicException e) {
            log.warn("Claude request failed: {}", e.toString());
            listener.on("failed", Map.of("message", explain(e)));
        } catch (RuntimeException e) {
            log.error("Could not answer", e);
            listener.on("failed", Map.of("message", "Something went wrong. Try again."));
        } finally {
            conversation.lock.unlock();
        }
    }

    private void converse(Conversation conversation, String question, String viewing, Listener listener) {
        if (conversation.questions >= MAX_QUESTIONS) {
            throw new CannotAnswerException("This chat has reached its limit. Start a new chat to continue.");
        }
        // Work on a copy, so a question that fails leaves no half-finished turn behind.
        List<BetaMessageParam> messages = new ArrayList<>(conversation.history);
        messages.add(BetaMessageParam.ofUser("Today is %s. %s\n\n%s".formatted(LocalDate.now(clock),
                viewing.isEmpty() ? "No company is open." : "Open in the dashboard: " + viewing + ".", question)));

        for (int round = 0; round < MAX_ROUNDS; round++) {
            BetaMessage reply = ask(messages, listener);
            messages.add(reply.toParam());
            BetaStopReason stop = reply.stopReason().orElse(null);
            if (BetaStopReason.END_TURN.equals(stop)) {
                conversation.history = List.copyOf(messages);
                conversation.questions++;
                return;
            }
            if (!BetaStopReason.TOOL_USE.equals(stop)) {
                log.warn("Claude stopped early: {}", stop);
                throw new CannotAnswerException(BetaStopReason.REFUSAL.equals(stop)
                        ? "Claude declined to answer that. Try asking it another way."
                        : BetaStopReason.MAX_TOKENS.equals(stop)
                        ? "That answer ran too long to finish. Ask about fewer companies or years."
                        : "Claude stopped before finishing. Try again.");
            }
            messages.add(lookUp(reply, conversation.sources, listener));
        }
        throw new CannotAnswerException("That question needed too many lookups. Ask about fewer companies at once.");
    }

    private BetaMessage ask(List<BetaMessageParam> messages, Listener listener) {
        var request = MessageCreateParams.builder()
                .model(settings.model())
                .maxTokens(MAX_TOKENS)
                .system(INSTRUCTIONS)
                .messages(messages)
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.MEDIUM).build())
                // Later questions reread the conversation so far at a fraction of the price.
                .cacheControl(BetaCacheControlEphemeral.builder().build())
                // If a safety check wrongly declines a question, another Claude model answers it instead.
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault();
        AssistantTools.ALL.forEach(request::addTool);

        var whole = BetaMessageAccumulator.create();
        try (StreamResponse<BetaRawMessageStreamEvent> stream =
                     claude.orElseThrow().beta().messages().createStreaming(request.build())) {
            stream.stream().forEach(event -> {
                whole.accumulate(event);
                event.contentBlockDelta().ifPresent(delta -> delta.delta().text().ifPresentOrElse(
                        text -> listener.on("text", Map.of("text", text.text())),
                        // Sent while Claude thinks, so that a reader who has gone is noticed within seconds.
                        () -> listener.on("working", Map.of())));
            });
        }
        BetaMessage reply = whole.message();
        var usage = reply.usage();
        log.info("Claude tokens: {} new, {} cached, {} written", usage.inputTokens()
                + usage.cacheCreationInputTokens().orElse(0L), usage.cacheReadInputTokens().orElse(0L),
                usage.outputTokens());
        return reply;
    }

    /** Claude can ask for several lookups at once, and expects all the results in one message. */
    private BetaMessageParam lookUp(BetaMessage reply, Sources sources, Listener listener) {
        List<BetaContentBlockParam> results = new ArrayList<>();
        for (BetaToolUseBlock call : reply.content().stream().flatMap(b -> b.toolUse().stream()).toList()) {
            listener.on("lookup", Map.of("text", AssistantTools.describe(call)));
            var result = tools.run(call, sources);
            results.add(BetaContentBlockParam.ofToolResult(BetaToolResultBlockParam.builder()
                    .toolUseId(call.id()).content(result.text()).isError(result.failed()).build()));
        }
        return BetaMessageParam.ofUserOfContentBlockParams(results);
    }

    /** Waits briefly, because an answer the user just stopped takes a moment to wind down. */
    private static boolean lock(Conversation conversation) {
        try {
            return conversation.lock.tryLock(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private Conversation find(String id) {
        synchronized (conversations) {
            return conversations.get(id);
        }
    }

    private static String explain(AnthropicException e) {
        if (e instanceof UnauthorizedException) {
            return "Claude did not accept the API key. Check ANTHROPIC_API_KEY, then restart FinScope.";
        }
        if (e instanceof AnthropicServiceException service && (service.statusCode() == 402
                || String.valueOf(service.getMessage()).contains("credit balance"))) {
            return "Your Claude API account is out of credit. Add some under Billing in the Claude Console.";
        }
        if (e instanceof PermissionDeniedException) {
            return "This API key is not allowed to use the chosen Claude model.";
        }
        if (e instanceof RateLimitException) {
            return "Claude is limiting requests from your account. Wait a minute, then try again.";
        }
        if (e instanceof AnthropicIoException) {
            return "Could not reach Claude. Check your internet connection, then try again.";
        }
        if (e instanceof AnthropicServiceException service && service.statusCode() >= 400
                && service.statusCode() < 500) {
            return "Claude rejected the request. The FinScope log has the details.";
        }
        return "Claude is having trouble right now. Try again in a minute.";
    }
}
