package dev.tr7zw.mango2j.util;

import jakarta.annotation.*;

import java.util.*;
import java.util.stream.*;

public class TagUtil {

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "is", "are", "of", "for", "to", "and", "or", "voted", "very", "join", "two",
            "in", "on", "at", "from", "by", "as", "about", "check", "my", "but", "off", "read", "any", "who",
            "more", "content", "http", "https", "www", "com", "org", "net", "full", "posts", "here", "was",
            "with", "that", "this", "it", "be", "have", "do", "not", "can", "want", "you", "jump", "also",
            "will", "would", "could", "should", "may", "might", "must", "shall", "enjoy", "hope", "into", "one",
            "zip", "rar", "7z", "pdf", "epub", "mobi", "cbz", "cbr", "php", "js", "css", "html", "xml", "json", "txt", "md",
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "svg", "mp4", "mkv", "avi", "mp3", "flac", "wav", "ogg",
            "patreon", "gumroad", "ko-fi", "paypal", "buymeacoffee", "discord", "twitter", "facebook", "instagram", "linkedin",
            "bit", "fanbox", "pixiv", "deviantart", "artstation", "github", "gitlab", "soon", "coming", "update", "new",
            "release", "latest", "chapter", "volume", "series", "author", "commission", "pages", "journal", "blog", "website", "store",
            "shop", "contact", "email", "subscribe", "follow", "support", "donate", "bookmarks", "your", "gets", "work", "original"
    );
    private static final java.util.regex.Pattern URL_LIKE = java.util.regex.Pattern.compile(".*[:/.].*");
    private static final java.util.regex.Pattern WORD_CHARS = java.util.regex.Pattern.compile("^[\\p{L}\\p{N}]+$");

    public static Set<String> extractTags(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }

        return Arrays.stream(text.toLowerCase().split("[,\\s/\\-_\\.!?;:]+"))
                .filter(word -> word.length() >= 3)  // min 3 characters
                .filter(word -> !URL_LIKE.matcher(word).matches())  // remove URLs and paths
                .filter(word -> !STOP_WORDS.contains(word))
                .filter(word -> WORD_CHARS.matcher(word).matches())  // Unicode letters and numbers
                .collect(Collectors.toSet());
    }

    public static Map<String, Integer> calculateTagFrequency(java.util.List<?> items, java.util.function.Function<Object, String> descriptionExtractor) {
        Map<String, Integer> tagFrequency = items.stream()
                .map(descriptionExtractor)
                .flatMap(desc -> extractTags(desc).stream())
                .collect(Collectors.groupingByConcurrent(
                        java.util.function.Function.identity(),
                        Collectors.summingInt(e -> 1)
                ));

        return tagFrequency.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (a, b) -> a,
                        LinkedHashMap::new
                ));
    }
}
