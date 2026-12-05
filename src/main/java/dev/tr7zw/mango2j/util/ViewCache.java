package dev.tr7zw.mango2j.util;

import org.springframework.stereotype.*;

import java.time.*;
import java.util.concurrent.*;

@Component
public class ViewCache {

    private static final Duration VIEW_WINDOW = Duration.ofDays(1);

    private final ConcurrentHashMap<Integer, Instant> lastCounted = new ConcurrentHashMap<>();

    public boolean tryCountView(int chapterId) {
        Instant now = Instant.now();
        Instant last = lastCounted.get(chapterId);
        if (last == null || last.isBefore(now.minus(VIEW_WINDOW))) {
            lastCounted.put(chapterId, now);
            return true;
        }
        return false;
    }
}