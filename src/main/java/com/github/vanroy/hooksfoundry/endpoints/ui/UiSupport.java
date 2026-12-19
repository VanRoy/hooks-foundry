package com.github.vanroy.hooksfoundry.endpoints.ui;

import com.github.vanroy.hooksfoundry.domain.ports.Slice;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Pager;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Helpers shared by the console controllers.
 */
final class UiSupport {

    static final int PAGE_SIZE = 25;

    private UiSupport() {
    }

    /**
     * Actions render their resulting page directly (no redirect, so one-time secrets never go
     * through a URL or a session); this tells htmx which URL to show in the address bar.
     */
    static void pushUrl(HttpServletResponse response, String url) {
        response.setHeader("HX-Push-Url", url);
    }

    static ResponseStatusException notFound(String what) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, what + " not found");
    }

    static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static String nullToEmpty(@Nullable String value) {
        return value == null ? "" : value;
    }

    /** Previous / next links keep every other query parameter of the current request. */
    static Pager pager(Slice<?> slice) {
        int from = slice.page() * slice.size() + (slice.items().isEmpty() ? 0 : 1);
        int to = slice.page() * slice.size() + slice.items().size();
        String summary = slice.items().isEmpty() ? "No results" : "Showing " + from + "–" + to;
        return new Pager(summary,
                slice.hasPrevious() ? pageUrl(slice.page() - 1) : null,
                slice.hasMore() ? pageUrl(slice.page() + 1) : null);
    }

    static String currentUrl() {
        return ServletUriComponentsBuilder.fromCurrentRequest().scheme(null).host(null).port(null).build().toUriString();
    }

    private static String pageUrl(int page) {
        var builder = ServletUriComponentsBuilder.fromCurrentRequest().scheme(null).host(null).port(null);
        return (page == 0 ? builder.replaceQueryParam("page") : builder.replaceQueryParam("page", page))
                .build().toUriString();
    }
}
