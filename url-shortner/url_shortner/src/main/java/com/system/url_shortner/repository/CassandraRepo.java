package com.system.url_shortner.repository;

import com.system.url_shortner.entity.UrlMapping;
import lombok.RequiredArgsConstructor;
import org.springframework.data.cassandra.core.CassandraTemplate;
import org.springframework.data.cassandra.core.InsertOptions;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Registered as a bean in RepoConfig, so it must not be annotated with @Repository. */
@RequiredArgsConstructor
public class CassandraRepo implements RepoInt {
    private static final String SELECT_CLICKS = "SELECT click_count FROM url_clicks WHERE short_url = ?";
    private static final String INCREMENT_CLICKS =
            "UPDATE url_clicks SET click_count = click_count + 1 WHERE short_url = ?";

    private final UrlMappingRepository repository;
    private final CassandraTemplate template;

    @Override
    public Optional<String> getRedirectionUrl(String shortUrl) {
        return repository.findById(shortUrl).map(UrlMapping::getUrl);
    }

    @Override
    public boolean addNewUrl(String shortUrl, String url, Duration ttl) {
        Instant now = Instant.now();
        UrlMapping mapping = new UrlMapping(shortUrl, url, now, now.plus(ttl), null);
        // A plain Cassandra insert would silently overwrite an existing short URL.
        InsertOptions options = InsertOptions.builder().ttl(ttl).withIfNotExists().build();
        return template.insert(mapping, options).wasApplied();
    }

    @Override
    public long getAnalyticsOnUrl(String shortUrl) {
        List<Long> counts = template.getCqlOperations().queryForList(SELECT_CLICKS, Long.class, shortUrl);
        return counts.isEmpty() ? 0 : counts.get(0);
    }

    @Override
    public void recordClick(String shortUrl) {
        template.getCqlOperations().execute(INCREMENT_CLICKS, shortUrl);
    }
}
