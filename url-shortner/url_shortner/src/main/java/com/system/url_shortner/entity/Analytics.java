package com.system.url_shortner.entity;

import lombok.NoArgsConstructor;
import org.springframework.data.cassandra.core.mapping.Table;

@Table("analytics")
@NoArgsConstructor
public class Analytics {
    private String shortUrl;
    private Long clickCount;
}
