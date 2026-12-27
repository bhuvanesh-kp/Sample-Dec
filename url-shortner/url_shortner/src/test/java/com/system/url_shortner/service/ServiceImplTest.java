package com.system.url_shortner.service;

import com.system.url_shortner.repository.RepoInt;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceImplTest {
    private static final String BASE_URL = "https://sho.rt";

    private final FakeRepo repo = new FakeRepo();
    private final ServiceImpl service = new ServiceImpl(repo, BASE_URL + "/");

    @Test
    void savesUrlForThirtyDaysAndReadsItBack() {
        String code = addAndGetCode();

        assertTrue(code.matches("[0-9A-Za-z]{7}"), code);
        assertEquals(Duration.ofDays(30), repo.lastTtl);
        assertEquals("https://example.com", service.getOriginalUrl(code));
    }

    @Test
    void sameUrlGetsDifferentCodes() {
        assertNotEquals(addAndGetCode(), addAndGetCode());
    }

    @Test
    void rejectsAnythingThatIsNotAnHttpUrl() {
        for (String url : new String[] {null, "", "example.com", "javascript:alert(1)", "https://", "https://a b"}) {
            ResponseStatusException e =
                    assertThrows(ResponseStatusException.class, () -> service.addNewUrl(url), url);
            assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
        }
        assertEquals(0, repo.insertAttempts);
    }

    @Test
    void retriesWhenCodeIsTaken() {
        repo.rejectedInserts = 2;

        String code = addAndGetCode();

        assertEquals(3, repo.insertAttempts);
        assertEquals("https://example.com", service.getOriginalUrl(code));
    }

    @Test
    void stopsRetryingWhenNoCodeIsFree() {
        repo.rejectedInserts = Integer.MAX_VALUE;

        assertThrows(IllegalStateException.class, () -> service.addNewUrl("https://example.com"));
    }

    @Test
    void unknownCodeIsNotFoundAndNotCounted() {
        ResponseStatusException e =
                assertThrows(ResponseStatusException.class, () -> service.getOriginalUrl("missing"));

        assertEquals(HttpStatus.NOT_FOUND, e.getStatusCode());
        assertEquals(0, service.getAnalytics("missing"));
    }

    @Test
    void countsEachLookup() {
        String code = addAndGetCode();

        service.getOriginalUrl(code);
        service.getOriginalUrl(code);

        assertEquals(2, service.getAnalytics(code));
    }

    @Test
    void lookupSucceedsWhenClickCannotBeRecorded() {
        String code = addAndGetCode();
        repo.failClicks = true;

        assertEquals("https://example.com", service.getOriginalUrl(code));
    }

    private String addAndGetCode() {
        String shortUrl = service.addNewUrl("https://example.com");
        assertTrue(shortUrl.startsWith(BASE_URL + "/"), shortUrl);
        return shortUrl.substring(BASE_URL.length() + 1);
    }

    private static class FakeRepo implements RepoInt {
        private final Map<String, String> urls = new HashMap<>();
        private final Map<String, Long> clicks = new HashMap<>();
        private int rejectedInserts;
        private int insertAttempts;
        private boolean failClicks;
        private Duration lastTtl;

        @Override
        public Optional<String> getRedirectionUrl(String shortUrl) {
            return Optional.ofNullable(urls.get(shortUrl));
        }

        @Override
        public boolean addNewUrl(String shortUrl, String url, Duration ttl) {
            insertAttempts++;
            lastTtl = ttl;
            if (insertAttempts <= rejectedInserts) {
                return false;
            }
            return urls.putIfAbsent(shortUrl, url) == null;
        }

        @Override
        public long getAnalyticsOnUrl(String shortUrl) {
            return clicks.getOrDefault(shortUrl, 0L);
        }

        @Override
        public void recordClick(String shortUrl) {
            if (failClicks) {
                throw new IllegalStateException("clicks unavailable");
            }
            clicks.merge(shortUrl, 1L, Long::sum);
        }
    }
}
