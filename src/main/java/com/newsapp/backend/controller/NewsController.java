package com.newsapp.backend.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.newsapp.backend.News;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
public class NewsController {

    private final RestTemplate restTemplate = new RestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${news.api.key}")
    private String newsApiKey;

    @Value("${news.api.key2:}")
    private String newsApiKey2;

    @GetMapping(value = "/news", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<News>> getNews(
            @RequestParam(required = false) String category
    ) throws Exception {

        List<News> aggregated = new ArrayList<>();

        // ----------- NEWS API -----------
        String newsApiUrl = UriComponentsBuilder
                .fromUriString("https://newsapi.org/v2/everything")
                .queryParam("q", category != null ? category : "india")
                .queryParam("sortBy", "publishedAt")
                .queryParam("apiKey", newsApiKey)
                .toUriString();

        try {
            String response = restTemplate.getForObject(newsApiUrl, String.class);
            JsonNode articles = objectMapper.readTree(response).path("articles");

            if (articles.isArray()) {
                for (JsonNode article : articles) {
                    News news = mapArticleToNews(article);

                    if (news.getTitle() == null || news.getTitle().length() < 10)
                        continue;

                    aggregated.add(news);
                }
            }
        } catch (Exception e) {
            System.out.println("NewsAPI failed: " + e.getMessage());
        }

        // ----------- GNEWS API -----------
        if (newsApiKey2 != null && !newsApiKey2.isBlank()) {

            String gnewsUrl = UriComponentsBuilder
                    .fromUriString("https://gnews.io/api/v4/top-headlines")
                    .queryParam("apikey", newsApiKey2)
                    .queryParam("lang", "en")
                    .toUriString();

            try {
                String response = restTemplate.getForObject(gnewsUrl, String.class);
                JsonNode articles = objectMapper.readTree(response).path("articles");

                if (articles.isArray()) {
                    for (JsonNode article : articles) {
                        aggregated.add(mapArticleToNews(article));
                    }
                }
            } catch (Exception e) {
                System.out.println("GNews failed: " + e.getMessage());
            }
        }

        // ----------- REMOVE DUPLICATES -----------
        Map<String, News> dedup = new HashMap<>();
        Map<String, Instant> seenTimes = new HashMap<>();

        for (News n : aggregated) {
            String key = n.getTitle() != null ? n.getTitle().trim().toLowerCase() : n.getUrl();
            Instant time = parsePublishedAt(n.getPublishedAt());

            if (!dedup.containsKey(key)) {
                dedup.put(key, n);
                seenTimes.put(key, time);
            } else {
                Instant prev = seenTimes.get(key);
                if (time != null && (prev == null || time.isAfter(prev))) {
                    dedup.put(key, n);
                    seenTimes.put(key, time);
                }
            }
        }

        List<News> result = new ArrayList<>(dedup.values());

        // ----------- SORT (LATEST FIRST) -----------
        result.sort(Comparator.comparing(
                (News n) -> parsePublishedAt(n.getPublishedAt()),
                Comparator.nullsLast(Comparator.naturalOrder())
        ).reversed());

        // ----------- LIMIT RESULTS -----------
        int LIMIT = 20;
        if (result.size() > LIMIT) {
            result = result.subList(0, LIMIT);
        }

        return ResponseEntity.ok(result);
    }

    // ----------- MAP JSON → OBJECT -----------
    private News mapArticleToNews(JsonNode article) {
        News news = new News();

        news.setTitle(article.path("title").asText(null));

        String description = article.path("description").asText("");
        if (description.isEmpty()) description = article.path("content").asText("");
        if (description.isEmpty()) description = "No description available";
        news.setDescription(description);

        news.setUrl(article.path("url").asText(null));

        String image = article.hasNonNull("urlToImage")
                ? article.path("urlToImage").asText(null)
                : article.path("image").asText(null);

        if (image == null || image.isBlank()) {
            image = "https://via.placeholder.com/150";
        }

        news.setImageUrl(image);

        String published = article.hasNonNull("publishedAt")
                ? article.path("publishedAt").asText(null)
                : article.path("published").asText(null);

        news.setPublishedAt(published);

        return news;
    }

    // ----------- DATE PARSER -----------
    private Instant parsePublishedAt(String s) {
        if (s == null) return null;

        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(s);
            } catch (DateTimeParseException ex) {
                return null;
            }
        }
    }
}