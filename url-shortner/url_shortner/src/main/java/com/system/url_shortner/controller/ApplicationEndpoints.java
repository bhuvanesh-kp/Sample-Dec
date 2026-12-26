package com.system.url_shortner.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/api")
public class ApplicationEndpoints {
    @GetMapping("/")
    public ResponseEntity<String> getRedirectionURL(){
        // TODO: Add service layer for getting stored url
        return ResponseEntity.ok().build();
    }

    @PostMapping("/")
    public ResponseEntity<String> postRedirectionURL(){
        // TODO: Add service layer for adding new url
        return ResponseEntity.ok().build();
    }
}
