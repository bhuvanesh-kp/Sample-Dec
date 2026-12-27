package com.system.url_shortner.controller;

import com.system.url_shortner.service.ServiceInt;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ApplicationEndpoints.class)
class ApplicationEndpointsTest {
    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ServiceInt service;

    @Test
    void postReturnsShortUrlWithAndWithoutTrailingSlash() throws Exception {
        when(service.addNewUrl("https://example.com")).thenReturn("https://sho.rt/abc1234");

        for (String path : new String[] {"/v1/api", "/v1/api/"}) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"url\":\"https://example.com\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(header().string("Location", "https://sho.rt/abc1234"))
                    .andExpect(content().string(
                            "{\"url\":\"https://example.com\",\"short_url\":\"https://sho.rt/abc1234\"}"));
        }
    }

    @Test
    void getRedirectsToOriginalUrl() throws Exception {
        when(service.getOriginalUrl("abc1234")).thenReturn("https://example.com/a?b=1");

        mvc.perform(get("/v1/api/abc1234"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/a?b=1"));
    }

    @Test
    void getUnknownCodeIsNotFound() throws Exception {
        when(service.getOriginalUrl("missing")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));

        mvc.perform(get("/v1/api/missing")).andExpect(status().isNotFound());
    }
}
