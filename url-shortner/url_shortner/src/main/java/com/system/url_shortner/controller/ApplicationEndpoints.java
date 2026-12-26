package com.system.url_shortner.controller;

import com.system.url_shortner.model.Response;
import com.system.url_shortner.service.ServiceInt;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/api")
@RequiredArgsConstructor
public class ApplicationEndpoints {
    private final ServiceInt serviceInt;

    @GetMapping("/{url}")
    public ResponseEntity<Response> getRedirectionURL(@PathVariable String url){
        Object response = serviceInt.getOriginalUrl(url);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/")
    public ResponseEntity<Response> postRedirectionURL(@RequestBody String req){
        Object response = serviceInt.addNewUrl(req);
        return ResponseEntity.ok().build();
    }
}
