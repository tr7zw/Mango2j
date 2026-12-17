package dev.tr7zw.mango2j.controller;

import dev.tr7zw.mango2j.db.*;
import dev.tr7zw.mango2j.service.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.*;
import org.springframework.stereotype.*;
import org.springframework.ui.*;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;

@Controller
public class ShuffleController {

    private static final int MAX_ATTEMPTS = 10;

    private final FileService fileService;
    private final TitleRepository titleRepo;
    private final ChapterRepository chapterRepo;

    @Autowired
    public ShuffleController(FileService fileService, TitleRepository titleRepo, ChapterRepository chapterRepo) {
        this.fileService = fileService;
        this.titleRepo = titleRepo;
        this.chapterRepo = chapterRepo;
    }

    @GetMapping("/shuffle/chapter/{id}")
    public String shuffleChapter(@PathVariable Integer id, Model model) {
        Chapter chapter = chapterRepo.getReferenceById(id);
        Title title = titleRepo.findByFullPath(chapter.getPath());
        model.addAttribute("apiUrl", "/shuffle/api/chapter/" + id);
        model.addAttribute("exit_url", title != null ? "/library/" + title.getId() : "/library");
        model.addAttribute("shuffleName", chapter.getName());
        return "shuffle";
    }

    @GetMapping("/shuffle/title/{id}")
    public String shuffleTitle(@PathVariable Integer id, Model model) {
        Title title = titleRepo.getReferenceById(id);
        model.addAttribute("apiUrl", "/shuffle/api/title/" + id);
        model.addAttribute("exit_url", "/library/" + id);
        model.addAttribute("shuffleName", title.getName());
        return "shuffle";
    }

    public record ShuffleItem(int chapterId, int itemId, String type, String chapterName) {
    }

    // Recently played chapters that are skipped when choosing the next chapter of a collection
    private static final int CHAPTER_COOLDOWN = 8;

    /**
     * The client sends its play history (oldest first, entries as "chapterId:itemId").
     * Items are never repeated until every item of the chapter was shown, then the
     * least recently shown one comes first. Collections also avoid recent chapters.
     */
    @PostMapping("/shuffle/api/chapter/{id}")
    @ResponseBody
    public ResponseEntity<ShuffleItem> nextFromChapter(@PathVariable Integer id,
            @RequestBody(required = false) List<String> history) {
        Chapter chapter = chapterRepo.getReferenceById(id);
        ShuffleItem item = pickFromChapter(chapter.getId(), chapter.getName(), chapter.getFullPath(),
                parseHistory(history));
        return item == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(item);
    }

    @PostMapping("/shuffle/api/title/{id}")
    @ResponseBody
    public ResponseEntity<ShuffleItem> nextFromTitle(@PathVariable Integer id,
            @RequestBody(required = false) List<String> historyRaw) {
        Title title = titleRepo.getReferenceById(id);
        String base = title.getFullPath();
        List<int[]> history = parseHistory(historyRaw);
        List<ChapterRef> candidates = chapterRepo.findAllChapterRefs().stream()
                .filter(ref -> ref.path() != null && isInside(ref.path(), base))
                .filter(ref -> ref.pageCount() == null || ref.pageCount() > 0)
                .collect(Collectors.toCollection(ArrayList::new));

        Set<Integer> cooldown = new HashSet<>();
        int cooldownSize = Math.min(CHAPTER_COOLDOWN, candidates.size() - 1);
        for (int i = history.size() - 1; i >= 0 && cooldown.size() < cooldownSize; i--) {
            cooldown.add(history.get(i)[0]);
        }
        List<ChapterRef> eligible = candidates.stream().filter(ref -> !cooldown.contains(ref.id()))
                .collect(Collectors.toCollection(ArrayList::new));

        for (int i = 0; i < MAX_ATTEMPTS && !eligible.isEmpty(); i++) {
            ChapterRef ref = eligible.remove(ThreadLocalRandom.current().nextInt(eligible.size()));
            ShuffleItem item = pickFromChapter(ref.id(), new File(ref.fullPath()).getName(), ref.fullPath(),
                    history);
            if (item != null) {
                return ResponseEntity.ok(item);
            }
        }
        return ResponseEntity.noContent().build();
    }

    private static List<int[]> parseHistory(List<String> raw) {
        List<int[]> result = new ArrayList<>();
        if (raw == null) {
            return result;
        }
        for (String entry : raw) {
            try {
                String[] parts = entry.split(":");
                result.add(new int[] { Integer.parseInt(parts[0]), Integer.parseInt(parts[1]) });
            } catch (RuntimeException e) {
                // ignore malformed entries
            }
        }
        return result;
    }

    private static boolean isInside(String path, String base) {
        if (path.equals(base)) {
            return true;
        }
        return path.startsWith(base) && path.length() > base.length()
                && (path.charAt(base.length()) == '/' || path.charAt(base.length()) == '\\');
    }

    private ShuffleItem pickFromChapter(int chapterId, String name, String fullPath, List<int[]> history) {
        try (ChapterWrapper wrapper = fileService.getChapterWrapper(new File(fullPath).toPath())) {
            List<ChapterWrapper.Entry> entries = wrapper.getFilesTyped();
            if (entries == null || entries.isEmpty()) {
                return null;
            }
            Map<Integer, Integer> lastSeen = new HashMap<>();
            for (int i = 0; i < history.size(); i++) {
                if (history.get(i)[0] == chapterId) {
                    lastSeen.put(history.get(i)[1], i);
                }
            }
            List<ChapterWrapper.Entry> unseen = entries.stream().filter(e -> !lastSeen.containsKey(e.id())).toList();
            ChapterWrapper.Entry entry;
            if (!unseen.isEmpty()) {
                entry = unseen.get(ThreadLocalRandom.current().nextInt(unseen.size()));
            } else {
                entry = entries.stream().min(Comparator.comparingInt(e -> lastSeen.get(e.id()))).orElseThrow();
            }
            return new ShuffleItem(chapterId, entry.id(), entry.type(), name);
        } catch (Exception e) {
            return null;
        }
    }
}
