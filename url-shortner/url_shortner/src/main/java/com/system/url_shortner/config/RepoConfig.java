package com.system.url_shortner.config;

import com.system.url_shortner.repository.CassandraRepo;
import com.system.url_shortner.repository.RepoInt;
import com.system.url_shortner.repository.UrlMappingRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.cassandra.core.CassandraTemplate;

/** Chooses the RepoInt implementation from app.database. Add one bean method per database. */
@Configuration
public class RepoConfig {

    @Bean
    @ConditionalOnProperty(name = "app.database", havingValue = "cassandra", matchIfMissing = true)
    public RepoInt cassandraRepo(UrlMappingRepository repository, CassandraTemplate template) {
        return new CassandraRepo(repository, template);
    }
}
