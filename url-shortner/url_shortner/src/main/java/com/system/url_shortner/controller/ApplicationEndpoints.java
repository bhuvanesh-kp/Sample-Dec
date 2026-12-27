package com.system.url_shortner.controller;

import com.system.url_shortner.model.Response;
import com.system.url_shortner.model.ShortenRequest;
import com.system.url_shortner.service.ServiceInt;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@RestController
@RequestMapping("/v1/api")
@RequiredArgsConstructor
public class ApplicationEndpoints {
    private final ServiceInt serviceInt;

    // 302, not 301: browsers cache a 301, so repeat clicks would not be counted.
    @GetMapping("/{url}")
    public ResponseEntity<Void> getRedirectionURL(@PathVariable String url){
        String originalUrl = serviceInt.getOriginalUrl(url);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(originalUrl)).build();
    }

    @PostMapping({"", "/"})
    public ResponseEntity<Response> postRedirectionURL(@RequestBody ShortenRequest req){
        String shortUrl = serviceInt.addNewUrl(req.url());
        Response response = Response.builder()
                .originalUrl(req.url())
                .shortUrl(shortUrl)
                .build();
        return ResponseEntity.created(URI.create(shortUrl)).body(response);
    }
}
