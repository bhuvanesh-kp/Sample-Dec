package com.system.url_shortner.service;

import com.system.url_shortner.repository.RepoInt;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
public class ServiceImpl implements ServiceInt{
    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int CODE_LENGTH = 7;
    private static final int MAX_ATTEMPTS = 10;
    private static final Duration URL_TTL = Duration.ofDays(30);

    private final SecureRandom random = new SecureRandom();
    private final RepoInt repo;

    @Override
    public String getOriginalUrl(String shortUrl) {
        String url = repo.getRedirectionUrl(shortUrl)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown short URL"));
        recordClick(shortUrl);
        return url;
    }

    @Override
    public String addNewUrl(String url) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String code = generateCode();
            if (repo.addNewUrl(code, url, URL_TTL)) {
                return code;
            }
        }
        throw new IllegalStateException("No free short URL found after " + MAX_ATTEMPTS + " attempts");
    }

    @Override
    public long getAnalytics(String shortUrl) {
        return repo.getAnalyticsOnUrl(shortUrl);
    }

    @Override
    public String createNewUser() {
        return "";
    }

    private void recordClick(String shortUrl) {
        try {
            repo.recordClick(shortUrl);
        } catch (RuntimeException e) {
            // Losing a click is better than failing the redirect.
            log.warn("Could not record click for {}", shortUrl, e);
        }
    }

    private String generateCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
