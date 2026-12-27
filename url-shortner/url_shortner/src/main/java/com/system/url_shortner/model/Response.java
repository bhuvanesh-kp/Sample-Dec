package com.system.url_shortner.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@JsonInclude(JsonInclude.Include.NON_NULL)
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@Builder
public class Response {
    @JsonProperty("url")
    private String originalUrl;

    @JsonProperty("short_url")
    private String shortUrl;

    @JsonProperty("owner")
    private String owner;

    @JsonProperty("created_at")
    private String createdAt;

    @JsonProperty("last_modified")
    private String lastModified;
}
