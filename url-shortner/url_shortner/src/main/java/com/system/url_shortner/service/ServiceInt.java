package com.system.url_shortner.service;

public interface ServiceInt {
    public String getOriginalUrl(String shortUrl);
    public String addNewUrl(String url);
    public long getAnalytics(String shortUrl);
    public String createNewUser();
}
