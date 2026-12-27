package com.system.url_shortner.service;

import com.system.url_shortner.repository.RepoInt;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigInteger;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.UUID;

@Slf4j
@Service
public class ServiceImpl implements ServiceInt{
    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int CODE_LENGTH = 7;
    private static final int MAX_ATTEMPTS = 10;
    private static final Duration URL_TTL = Duration.ofDays(30);

    private final RepoInt repo;
    private final String baseUrl;

    public ServiceImpl(RepoInt repo, @Value("${app.base-url}") String baseUrl) {
        this.repo = repo;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    @Override
    public String getOriginalUrl(String shortUrl) {
        String url = repo.getRedirectionUrl(shortUrl)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown short URL"));
        recordClick(shortUrl);
        return url;
    }

    @Override
    public String addNewUrl(String url) {
        requireHttpUrl(url);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            // The random value gives every attempt a different code, even for the same URL.
            String code = hash(url + UUID.randomUUID());
            if (repo.addNewUrl(code, url, URL_TTL)) {
                return baseUrl + "/" + code;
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

    private static void requireHttpUrl(String url) {
        try {
            URI uri = new URI(url == null ? "" : url);
            boolean isHttp = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            if (isHttp && uri.getHost() != null) {
                return;
            }
        } catch (URISyntaxException e) {
            // Rejected below.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "url must be a valid http or https URL");
    }

    private void recordClick(String shortUrl) {
        try {
            repo.recordClick(shortUrl);
        } catch (RuntimeException e) {
            log.warn("Could not record click for {}", shortUrl, e);
        }
    }

    private static String hash(String input) {
        byte[] digest;
        try {
            digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }

        BigInteger number = new BigInteger(1, digest);
        BigInteger base = BigInteger.valueOf(ALPHABET.length());
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(ALPHABET.charAt(number.mod(base).intValue()));
            number = number.divide(base);
        }
        return code.toString();
    }
}
