package com.system.url_shortner.service;

public interface ServiceInt {
    public String getOriginalUrl(String shortUrl);
    public String addNewUrl(String url);
    public String getAnalytics();
    public String createNewUser();
}
