package com.finscope.assistant;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Numbers the filings Claude has been shown. Claude cites a number and the browser turns it into a link,
 * so an answer can never carry a web address that Claude made up.
 */
class Sources {
    record Source(int id, String label, String url) {}

    private final Map<String, Source> byUrl = new LinkedHashMap<>();
    private Consumer<Source> onNew = source -> {};

    void onNew(Consumer<Source> listener) {
        onNew = listener;
    }

    int add(String label, String url) {
        Source known = byUrl.get(url);
        if (known != null) {
            return known.id();
        }
        Source added = new Source(byUrl.size() + 1, label, url);
        byUrl.put(url, added);
        onNew.accept(added);
        return added.id();
    }
}
