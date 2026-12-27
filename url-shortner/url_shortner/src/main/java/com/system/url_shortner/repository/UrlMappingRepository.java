package com.system.url_shortner.repository;

import com.system.url_shortner.entity.UrlMapping;
import org.springframework.data.cassandra.repository.CassandraRepository;

public interface UrlMappingRepository extends CassandraRepository<UrlMapping, String> {
}
