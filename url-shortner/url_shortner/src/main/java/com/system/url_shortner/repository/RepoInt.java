package com.system.url_shortner.repository;

import java.time.Duration;
import java.util.Optional;

public interface RepoInt {
    Optional<String> getRedirectionUrl(String shortUrl);

    boolean addNewUrl(String shortUrl, String url, Duration ttl);

    long getAnalyticsOnUrl(String shortUrl);

    void recordClick(String shortUrl);
}
