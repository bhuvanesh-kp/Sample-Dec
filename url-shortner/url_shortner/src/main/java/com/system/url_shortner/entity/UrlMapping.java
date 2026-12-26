package com.system.url_shortner.entity;

import jakarta.persistence.Entity;
import lombok.NoArgsConstructor;

@Entity
@NoArgsConstructor
public class UrlMapping {
    private String shortUrl;
    private String url;
    private String creationTimeStamp;
    private String expirationTimeStamp;
    private Long ownerId;
    private Long clickCount;
}
