package com.system.url_shortner.entity;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.cassandra.core.mapping.Column;
import org.springframework.data.cassandra.core.mapping.PrimaryKey;
import org.springframework.data.cassandra.core.mapping.Table;

import java.time.Instant;
import java.util.UUID;

@NoArgsConstructor
@Table("url_mapping")
@Getter
@Setter
@AllArgsConstructor
public class UrlMapping {
    @PrimaryKey("short_url")
    private String shortUrl;

    private String url;

    @Column("created_at")
    private Instant creationAt;

    @Column("expires_at")
    private Instant expirationTimeStamp;

    @Column("owner_id")
    private UUID ownerId;
}
