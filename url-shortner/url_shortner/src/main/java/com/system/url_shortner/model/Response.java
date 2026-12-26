package com.system.url_shortner.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@JsonInclude(JsonInclude.Include.NON_NULL)
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
public class Response {
    @JsonProperty("url")
    public String originalUrl;

    @JsonProperty("short_url")
    public String shortUrl;

    @JsonProperty("owner")
    public String owner;

    @JsonProperty("created_at")
    public String createdAt;

    @JsonProperty("last_modified")
    public String lastModified;
}
