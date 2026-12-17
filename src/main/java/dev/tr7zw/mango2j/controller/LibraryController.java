package dev.tr7zw.mango2j.controller;

import dev.tr7zw.mango2j.*;
import dev.tr7zw.mango2j.db.*;
import dev.tr7zw.mango2j.service.*;
import dev.tr7zw.mango2j.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.data.domain.*;
import org.springframework.http.*;
import org.springframework.stereotype.*;
import org.springframework.ui.*;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;

@Controller
public class LibraryController {

    @Autowired
    private TitleRepository titleRepo;
    @Autowired
    private ChapterRepository chapterRepo;
    @Autowired
    private ChapterEmbeddingRepository chapterEmbeddingRepo;
    @Autowired
    private Settings settings;
    @Autowired
    private StatusUtil statusUtil;
    @Autowired
    private EmbeddingModelService embeddingModelService;

    private record TitleStats(
            Title title,
            Integer totalViews,
            Integer chapterCount,
            String newestChapterAge,
            Instant newestChapterTime
    ) {
    }

    // todo: Job that pre-calculates these stats and stores it in the Title entity?
    private TitleStats calculateTitleStats(Title title) {
        int totalViews = title.getTotalViews() == null ? 0 : title.getTotalViews();
        int chapterCount = title.getChapterCount() == null ? 0 : title.getChapterCount();
        Instant newestTime = title.getNewestChapterTime();

        String newestChapterAge = DateFormatUtil.formatTimeAgo(newestTime);
        return new TitleStats(title, totalViews, chapterCount, newestChapterAge, newestTime);
    }

    private List<TitleStats> sortTitles(List<Title> titles, String orderBy) {
        List<TitleStats> statsForAllTitles = titles.stream()
                .map(this::calculateTitleStats)
                .collect(Collectors.toList());

        switch (orderBy.toUpperCase()) {
            case "VIEWS":
                statsForAllTitles.sort((a, b) ->
                        Integer.compare(b.totalViews, a.totalViews));
                break;
            case "CHAPTERS":
                statsForAllTitles.sort((a, b) ->
                        Integer.compare(b.chapterCount, a.chapterCount));
                break;
            case "NEWEST":
                statsForAllTitles.sort((a, b) -> {
                    if (a.newestChapterTime == null && b.newestChapterTime == null) return 0;
                    if (a.newestChapterTime == null) return 1;
                    if (b.newestChapterTime == null) return -1;
                    return b.newestChapterTime.compareTo(a.newestChapterTime);
                });
                break;
            case "NAME":
            default:
                statsForAllTitles.sort((a, b) ->
                        a.title.getName().compareToIgnoreCase(b.title.getName()));
                break;
        }

        return statsForAllTitles;
    }

    @GetMapping("/")
    public String index(Model model) {
        model.addAttribute("scanStatus", statusUtil.getScanStatus());
        List<Chapter> chapters = chapterRepo.findTop100ByOrderByIdDesc();
        chapters.sort((a, b) -> Integer.compare(b.getId(), a.getId())); // newest to oldest
        model.addAttribute("chapters", chapters);
        model.addAttribute("totalChapters", chapterRepo.count());

        // Sort collections by views (most viewed first) for home page
        List<Title> titles = titleRepo.findByPath(settings.getBaseDir().getPath());
        List<TitleStats> titleStats = sortTitles(titles, "VIEWS");
        model.addAttribute("titleStats", titleStats);

        // Keep original titles for thumbnail generation
        model.addAttribute("titles", titles);
        model.addAttribute("chapterThumbnails", generateThumbnails(titles));

        model.addAttribute("name", "Latest");
        // Return the name of the Thymeleaf template without the extension
        return "home";
    }

    @GetMapping("/library")
    public String home(Model model,
                       @RequestParam(name = "collectionOrderBy", defaultValue = "VIEWS") String collectionOrderBy,
                       @RequestParam(name = "orderBy", defaultValue = "NEWEST") String orderBy) {
        model.addAttribute("scanStatus", statusUtil.getScanStatus());
        model.addAttribute("collectionOrderBy", collectionOrderBy.toUpperCase());
        model.addAttribute("orderBy", orderBy.toUpperCase());

        List<Title> titles = titleRepo.findByPath(settings.getBaseDir().getPath());
        List<TitleStats> titleStats = sortTitles(titles, collectionOrderBy);
        model.addAttribute("titleStats", titleStats);

        List<Chapter> chapters = chapterRepo.findByPath(settings.getBaseDir().getPath());
        switch (orderBy.toUpperCase()) {
            case "NAME":
                chapters.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                break;
            case "VIEWS":
                chapters.sort((a, b) -> Integer.compare(b.getViews() == null ? 0 : b.getViews(),
                        a.getViews() == null ? 0 : a.getViews()));
                break;
            case "PAGES":
                chapters.sort((a, b) -> Integer.compare(b.getPageCount() == null ? 0 : b.getPageCount(),
                        a.getPageCount() == null ? 0 : a.getPageCount()));
                break;
            case "LASTVIEWED":
                chapters.sort((a, b) -> {
                    if (a.getLastView() == null && b.getLastView() == null)
                        return 0;
                    if (a.getLastView() == null)
                        return 1;
                    if (b.getLastView() == null)
                        return -1;
                    return b.getLastView().compareTo(a.getLastView());
                });
                break;
            case "OLDESTVIEWED":
                chapters.sort((a, b) -> {
                    if (a.getLastView() == null && b.getLastView() == null)
                        return 0;
                    if (a.getLastView() == null)
                        return -1;
                    if (b.getLastView() == null)
                        return 1;
                    return a.getLastView().compareTo(b.getLastView());
                });
                break;
            default:
                chapters.sort((a, b) -> Integer.compare(b.getId(), a.getId()));
                break;
        }
        model.addAttribute("chapters", chapters);
        model.addAttribute("titles", titles);
        model.addAttribute("chapterThumbnails", generateThumbnails(titles));

        return "library";
    }

    @GetMapping("/library/{id}")
    public String libraryDir(@PathVariable Integer id,
                             @RequestParam(name = "collectionOrderBy", defaultValue = "VIEWS") String collectionOrderBy,
                             @RequestParam(name = "orderBy", defaultValue = "NEWEST") String orderBy, Model model) {
        Title title = titleRepo.getReferenceById(id);
        Title parent = titleRepo.findByFullPath(new File(title.getFullPath()).getParent());
        if (parent != null) {
            model.addAttribute("back", parent.getId());
        }
        model.addAttribute("scanStatus", statusUtil.getScanStatus());
        model.addAttribute("collectionOrderBy", collectionOrderBy.toUpperCase());
        model.addAttribute("orderBy", orderBy.toUpperCase());

        List<Title> titles = titleRepo.findByPath(title.getFullPath());
        List<TitleStats> titleStats = sortTitles(titles, collectionOrderBy);
        model.addAttribute("titleStats", titleStats);

        List<Chapter> chapters = chapterRepo.findByPath(title.getFullPath());
        switch (orderBy.toUpperCase()) {
            case "NAME":
                chapters.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                break;
            case "VIEWS":
                chapters.sort((a, b) -> Integer.compare(b.getViews() == null ? 0 : b.getViews(),
                        a.getViews() == null ? 0 : a.getViews()));
                break;
            case "PAGES":
                chapters.sort((a, b) -> Integer.compare(b.getPageCount() == null ? 0 : b.getPageCount(),
                        a.getPageCount() == null ? 0 : a.getPageCount()));
                break;
            case "LASTVIEWED":
                chapters.sort((a, b) -> {
                    if (a.getLastView() == null && b.getLastView() == null)
                        return 0;
                    if (a.getLastView() == null)
                        return 1;
                    if (b.getLastView() == null)
                        return -1;
                    return b.getLastView().compareTo(a.getLastView());
                });
                break;
            case "OLDESTVIEWED":
                chapters.sort((a, b) -> {
                    if (a.getLastView() == null && b.getLastView() == null)
                        return 0;
                    if (a.getLastView() == null)
                        return -1;
                    if (b.getLastView() == null)
                        return 1;
                    return a.getLastView().compareTo(b.getLastView());
                });
                break;
            default:
                chapters.sort((a, b) -> Integer.compare(b.getId(), a.getId())); // newest to oldest
                break;
        }
        model.addAttribute("chapters", chapters);
        model.addAttribute("titles", titles);
        model.addAttribute("name", title.getName());
        model.addAttribute("path", title.getPath());
        model.addAttribute("chapterThumbnails", generateThumbnails(titles));
        // Return the name of the Thymeleaf template without the extension
        return "library";
    }

    @GetMapping("/top")
    public String top(Model model) {
        model.addAttribute("scanStatus", statusUtil.getScanStatus());
        List<Chapter> chapters = chapterRepo.findTop100ByOrderByViewsDesc();
        model.addAttribute("chapters", chapters);
        model.addAttribute("titles", new ArrayList<>());
        model.addAttribute("name", "Top Viewed");
        // Return the name of the Thymeleaf template without the extension
        return "viewcount";
    }

    @GetMapping("/bottom")
    public String bottom(Model model) {
        model.addAttribute("scanStatus", statusUtil.getScanStatus());
        List<Chapter> chapters = chapterRepo.findTop100ByOrderByViewsAscIdDesc();
        model.addAttribute("chapters", chapters);
        model.addAttribute("titles", new ArrayList<>());
        model.addAttribute("name", "Least Viewed");
        // Return the name of the Thymeleaf template without the extension
        return "viewcount";
    }

    @GetMapping("/lucky/viewed")
    public String luckyViewed() {
        Integer id = pickWeightedByLastViewAge(chapterRepo.findViewedChapterRefs());
        if (id == null) {
            return "redirect:/";
        }
        return "redirect:/reader/" + id;
    }

    @GetMapping("/lucky/unviewed")
    public String luckyUnviewed() {
        List<Integer> ids = chapterRepo.findUnviewedChapterIds();
        if (ids.isEmpty()) {
            return "redirect:/";
        }
        return "redirect:/reader/" + ids.get(ThreadLocalRandom.current().nextInt(ids.size()));
    }

    // Weighted random pick: weight = 1 + age in days of the last view, so chapters
    // that were read longest ago are the most likely to be picked.
    private Integer pickWeightedByLastViewAge(List<ChapterViewRef> chapters) {
        if (chapters == null || chapters.isEmpty()) {
            return null;
        }
        Instant now = Instant.now();
        double[] weights = new double[chapters.size()];
        double totalWeight = 0.0;
        for (int i = 0; i < chapters.size(); i++) {
            Instant lastView = chapters.get(i).lastView();
            long ageDays = lastView == null ? 0 : Math.max(0, Duration.between(lastView, now).toDays());
            weights[i] = 1.0 + ageDays;
            totalWeight += weights[i];
        }
        double roll = ThreadLocalRandom.current().nextDouble(totalWeight);
        for (int i = 0; i < weights.length; i++) {
            roll -= weights[i];
            if (roll <= 0) {
                return chapters.get(i).id();
            }
        }
        return chapters.get(chapters.size() - 1).id();
    }

    public record DiscoverResult(Chapter chapter, long score) {}
    public record DiscoverVectorResult(Chapter chapter, long score) {}

    @GetMapping("/discover")
    public String discover(Model model) {
        model.addAttribute("scanStatus", statusUtil.getScanStatus());

        List<Chapter> allChapters = chapterRepo.findAll();

        // Build weighted tag scores from chapters that have been viewed
        Map<String, Long> tagWeights = new HashMap<>();
        for (Chapter c : allChapters) {
            if (c.getViews() != null && c.getViews() > 0 && c.getDescription() != null) {
                Set<String> tags = TagUtil.extractTags(c.getDescription());
                long views = c.getViews();
                for (String tag : tags) {
                    tagWeights.merge(tag, views, Long::sum);
                }
            }
        }

            Map<String, Long> topTags = tagWeights.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(10)
                .collect(Collectors.toMap(
                    Map.Entry::getKey,
                    Map.Entry::getValue,
                    (a, b) -> a,
                    LinkedHashMap::new
                ));

        Map<String, Double> tagStrength = new HashMap<>();
        tagWeights.forEach((tag, weight) -> tagStrength.put(tag, Math.log1p(weight)));

        List<DiscoverResult> results = new ArrayList<>();
        if (!tagWeights.isEmpty()) {
            results = allChapters.stream()
                .filter(c -> c.getViews() == null || c.getViews() == 0)
                .map(c -> {
                    double score = 0.0;
                    if (c.getDescription() != null) {
                        Set<String> tags = TagUtil.extractTags(c.getDescription());
                        if (!tags.isEmpty()) {
                            double avgStrength = tags.stream()
                                    .mapToDouble(tag -> tagStrength.getOrDefault(tag, 0.0))
                                    .average()
                                    .orElse(0.0);
                            // Use average strength to avoid a few dominant tags overwhelming everything else.
                            score = avgStrength * Math.log1p(tags.size());
                        }
                    }
                    return new AbstractMap.SimpleEntry<>(c, score);
                })
                .filter(e -> e.getValue() > 0.0)
                .sorted((a, b) -> {
                    return Double.compare(b.getValue(), a.getValue());
                })
                .limit(100)
                .map(e -> {
                    long score = Math.round(e.getValue() * 100.0);
                    return new DiscoverResult(e.getKey(), score);
                })
                .collect(Collectors.toList());
        }

            model.addAttribute("topTags", topTags);
        model.addAttribute("results", results);
        return "discover";
    }

    @GetMapping("/discoverv")
    public String discoverVector(Model model) {
        model.addAttribute("scanStatus", statusUtil.getScanStatus());

        List<Chapter> allChapters = chapterRepo.findAll();
        Map<Integer, float[]> embeddingVectors = loadEmbeddingVectors(allChapters);
        List<Chapter> viewedChapters = allChapters.stream()
                .filter(c -> c.getViews() != null && c.getViews() > 0)
                .filter(c -> {
                    float[] vector = embeddingVectors.get(c.getId());
                    return vector != null && vector.length > 0;
                })
                .toList();
        float[] profileVector = buildUserProfileVector(viewedChapters, embeddingVectors);
        List<DiscoverVectorResult> results = new ArrayList<>();

        if (profileVector.length > 0) {
            results = allChapters.stream()
                    .filter(c -> c.getViews() == null || c.getViews() == 0)
                    .map(c -> {
                        float[] chapterVector = embeddingVectors.getOrDefault(c.getId(), new float[0]);
                        double similarity = EmbeddingSearchUtil.cosineSimilarity(profileVector, chapterVector);
                        return new AbstractMap.SimpleEntry<>(c, similarity);
                    })
                    .filter(e -> e.getValue() > 0.05)
                    .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                    .limit(100)
                    .map(e -> new DiscoverVectorResult(e.getKey(), Math.round(e.getValue() * 100.0)))
                    .collect(Collectors.toList());
        }

        model.addAttribute("profileSourceCount", viewedChapters.size());
        model.addAttribute("results", results);
        return "discoverv";
    }

    private Map<Integer, float[]> loadEmbeddingVectors(List<Chapter> chapters) {
        if (chapters == null || chapters.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Integer> chapterIds = chapters.stream().filter(Objects::nonNull).map(Chapter::getId).filter(Objects::nonNull).toList();
        if (chapterIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return chapterEmbeddingRepo.findByChapterIdIn(chapterIds).stream()
                .filter(embedding -> embedding != null && embedding.getVectorBytes() != null && embedding.getVectorBytes().length > 0)
                .collect(Collectors.toMap(
                        embedding -> embedding.getChapter() != null ? embedding.getChapter().getId() : null,
                        embedding -> EmbeddingSearchUtil.fromBytes(embedding.getVectorBytes()),
                        (left, right) -> right,
                        HashMap::new));
    }

    private float[] buildUserProfileVector(List<Chapter> viewedChapters, Map<Integer, float[]> embeddingVectors) {
        float[] weightedSum = null;
        double totalWeight = 0.0;
        Instant now = Instant.now();

        for (Chapter chapter : viewedChapters) {
            float[] vector = embeddingVectors.getOrDefault(chapter.getId(), new float[0]);
            if (vector.length == 0) {
                continue;
            }
            if (weightedSum == null) {
                weightedSum = new float[vector.length];
            }
            if (vector.length != weightedSum.length) {
                continue;
            }

            float[] normalizedVector = normalizeVector(vector);
            double weight = Math.log1p(chapter.getViews());
            if (chapter.getLastView() != null) {
                long ageDays = Math.max(0L, Duration.between(chapter.getLastView(), now).toDays());
                weight *= Math.exp(-0.02 * ageDays);
            }
            if (weight <= 0.0) {
                continue;
            }

            for (int i = 0; i < weightedSum.length; i++) {
                weightedSum[i] += (float) (normalizedVector[i] * weight);
            }
            totalWeight += weight;
        }

        if (weightedSum == null || totalWeight == 0.0) {
            return new float[0];
        }

        for (int i = 0; i < weightedSum.length; i++) {
            weightedSum[i] /= (float) totalWeight;
        }
        return normalizeVector(weightedSum);
    }

    private float[] normalizeVector(float[] vector) {
        if (vector == null || vector.length == 0) {
            return new float[0];
        }
        double mag = 0.0;
        for (float v : vector) {
            mag += v * v;
        }
        if (mag == 0.0) {
            return new float[vector.length];
        }
        float inv = (float) (1.0 / Math.sqrt(mag));
        float[] normalized = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            normalized[i] = vector[i] * inv;
        }
        return normalized;
    }

    @GetMapping("/search")
    public String search(@RequestParam(name = "query", required = false) String query,
                        @RequestParam(name = "mode", required = false) String mode,
                        @RequestParam(name = "semantic", required = false) Boolean useSemantic,
                        Model model) {
        List<Chapter> chapters = new ArrayList<>();
        Map<String, Integer> suggestedTags = new LinkedHashMap<>();
        String resolvedMode = resolveSearchMode(mode, useSemantic);

        if (query != null && !query.isBlank()) {
            if ("vector".equals(resolvedMode)) {
                // Vector search: use precomputed chapter embeddings when available.
                chapters = EmbeddingSearchUtil.findClosestBySearch(
                        query,
                        embeddingModelService,
                        chapterEmbeddingRepo,
                        chapterRepo.findAll(),
                        100,
                        0.1
                );
                if (chapters.isEmpty()) {
                    chapters = chapterRepo.findAll(ChapterRepository.descriptionMatches(query));
                    model.addAttribute("name", "No vector results; fell back to keyword search for: " + query);
                } else {
                    model.addAttribute("name", "Vector search for: " + query);
                }
            } else if ("semantic".equals(resolvedMode)) {
                // Semantic search: lexical TF-IDF similarity.
                List<Chapter> allChapters = chapterRepo.findAll();
                Map<String, Integer> documentFrequency = getDocumentFrequency(allChapters);
                Map<String, Double> queryVector = SimilarityUtil.toVector(query, allChapters.size(), documentFrequency);
                chapters = allChapters.stream()
                        .map(c -> new AbstractMap.SimpleEntry<>(c,
                                SimilarityUtil.cosineSimilarity(
                                        queryVector,
                                        SimilarityUtil.toVector(c.getDescription(), allChapters.size(), documentFrequency)
                                )))
                        .filter(e -> e.getValue() > 0.1)
                        .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                        .limit(100)
                        .map(AbstractMap.SimpleEntry::getKey)
                        .collect(Collectors.toList());
                model.addAttribute("name", "Semantic search for: " + query);
            } else {
                // Keyword search
                chapters = chapterRepo.findAll(ChapterRepository.descriptionMatches(query));
                model.addAttribute("name", "Search results for: " + query);
                if (chapters.isEmpty()) {
                    Page<Chapter> result = chapterRepo.findAll(ChapterRepository.descriptionRankedSearch(query), PageRequest.of(0, 20));
                    chapters = result.getContent();
                    model.addAttribute("name", "Closest search results for: " + query);
                }
            }

            // Extract and suggest tags from search results
            if (!chapters.isEmpty()) {
                suggestedTags = TagUtil.calculateTagFrequency(
                    chapters,
                    c -> ((Chapter) c).getDescription()
                );

                // Get already-searched tokens (case-insensitive)
                Set<String> searchedTokens = Arrays.stream(query.toLowerCase().split("[,\\s]+"))
                    .filter(token -> !token.isBlank())
                    .collect(Collectors.toSet());

                suggestedTags = suggestedTags.entrySet().stream()
                    .filter(entry -> !searchedTokens.contains(entry.getKey()))
                    .limit(25)
                    .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (a, b) -> a,
                        LinkedHashMap::new
                    ));
            }

        } else {
            model.addAttribute("name", "Search");
        }
        model.addAttribute("scanStatus", statusUtil.getScanStatus());
        model.addAttribute("chapters", chapters);
        model.addAttribute("query", query);
        model.addAttribute("mode", resolvedMode);
        model.addAttribute("suggestedTags", suggestedTags);
        model.addAttribute("titles", new ArrayList<>());
        // Return the name of the Thymeleaf template without the extension
        return "search";
    }

    private String resolveSearchMode(String mode, Boolean useSemantic) {
        if (mode != null && !mode.isBlank()) {
            String lower = mode.toLowerCase(Locale.ROOT);
            if ("keyword".equals(lower) || "semantic".equals(lower) || "vector".equals(lower)) {
                return lower;
            }
        }
        // Backward compatibility for existing links using ?semantic=true|false
        if (Boolean.TRUE.equals(useSemantic)) {
            return "semantic";
        }
        return "keyword";
    }

    private Map<String, Integer> getDocumentFrequency(List<Chapter> chapters) {
        Map<String, Integer> documentFrequency = new HashMap<>();
        for (Chapter chapter : chapters) {
            String desc = chapter.getDescription();
            Set<String> tags = TagUtil.extractTags(desc);
            for (String tag : tags) {
                documentFrequency.put(tag, documentFrequency.getOrDefault(tag, 0) + 1);
            }
        }
        return documentFrequency;
    }

    private Map<Integer, Integer> generateThumbnails(List<Title> titles) {
        Map<Integer, Integer> map = new HashMap<>();
        if (titles.isEmpty()) {
            return map;
        }
        Map<String, Integer> thumbChapterIdByPath = new HashMap<>();
        for (ChapterThumbRef ref : chapterRepo.findThumbRefs()) {
            thumbChapterIdByPath.putIfAbsent(ref.path(), ref.id());
        }
        Map<String, List<Title>> childTitlesByPath = new HashMap<>();
        for (Title t : titleRepo.findAll()) {
            childTitlesByPath.computeIfAbsent(t.getPath(), k -> new ArrayList<>()).add(t);
        }
        for (Title t : titles) {
            map.put(t.getId(), findThumbnail(t, thumbChapterIdByPath, childTitlesByPath));
        }
        return map;
    }

    private Integer findThumbnail(Title title, Map<String, Integer> thumbChapterIdByPath, Map<String, List<Title>> childTitlesByPath) {
        Integer id = thumbChapterIdByPath.get(title.getFullPath());
        if (id != null) {
            return id;
        }
        for (Title child : childTitlesByPath.getOrDefault(title.getFullPath(), Collections.emptyList())) {
            Integer found = findThumbnail(child, thumbChapterIdByPath, childTitlesByPath);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @GetMapping("/title/{id}/info")
    @ResponseBody
    public ResponseEntity<String> titleInfo(@PathVariable Integer id) {
        Title title = titleRepo.getReferenceById(id);

        String html = String.format("""
            <div class="fixed inset-0 bg-black/50 flex items-center justify-center z-50 p-4" id="title-info-modal" onclick="if(event.target.id === 'title-info-modal') document.getElementById('title-info-modal').remove()">
                <div class="bg-surface-container rounded-2xl max-w-md w-full max-h-[80vh] overflow-y-auto shadow-lg">
                    <!-- Header -->
                    <div class="sticky top-0 bg-surface-container-high border-b border-surface-container-highest p-6 flex justify-between items-center">
                        <h2 class="text-xl font-bold font-headline text-on-surface">Collection Info</h2>
                        <button class="text-on-surface/60 hover:text-on-surface transition-colors" onclick="document.getElementById('title-info-modal').remove()">
                            <span class="material-symbols-outlined">close</span>
                        </button>
                    </div>

                    <!-- Content -->
                    <div class="p-6 space-y-4">
                        <!-- Collection Name -->
                        <div>
                            <p class="text-xs font-bold text-on-surface/60 uppercase tracking-widest mb-1">Collection Name</p>
                            <p class="text-lg font-headline font-bold text-on-surface">%s</p>
                        </div>

                        <!-- Folder Path -->
                        <div>
                            <p class="text-xs font-bold text-on-surface/60 uppercase tracking-widest mb-1">Folder Path</p>
                            <p class="text-sm text-on-surface/80 break-all font-mono">%s</p>
                        </div>

                        <!-- Stats Grid -->
                        <div class="grid grid-cols-3 gap-3">
                            <div class="bg-surface-container-low rounded-lg p-3">
                                <p class="text-xs font-bold text-on-surface/60 uppercase tracking-widest mb-2 truncate">Total Views</p>
                                <p class="text-2xl font-bold font-headline text-primary">%d</p>
                            </div>
                            <div class="bg-surface-container-low rounded-lg p-3">
                                <p class="text-xs font-bold text-on-surface/60 uppercase tracking-widest mb-2 truncate">Chapters</p>
                                <p class="text-2xl font-bold font-headline text-secondary">%d</p>
                            </div>
                            <div class="bg-surface-container-low rounded-lg p-3">
                                <p class="text-xs font-bold text-on-surface/60 uppercase tracking-widest mb-2 truncate">Size</p>
                                <p class="text-lg font-bold font-headline text-tertiary">%s</p>
                            </div>
                        </div>

                        <!-- Newest Chapter -->
                        %s

                        <!-- Quick Actions -->
                        <div class="pt-4 border-t border-surface-container-highest space-y-2">
                            <a href="/library/%d" class="block w-full px-4 py-2 bg-primary text-on-primary font-bold rounded text-sm text-center transition-all hover:bg-primary-container">
                                Open Collection
                            </a>
                            <a href="/shuffle/title/%d" class="block w-full px-4 py-2 bg-secondary text-on-secondary font-bold rounded text-sm text-center transition-all hover:opacity-90">
                                Shuffle Collection
                            </a>
                            <button onclick="document.getElementById('title-info-modal').remove()" class="w-full px-4 py-2 bg-surface-container-high text-on-surface font-bold rounded text-sm transition-all hover:bg-surface-container-highest">
                                Close
                            </button>
                        </div>
                    </div>
                </div>
            </div>
            """,
            FormatUtil.escapeHtml(title.getName()),
            FormatUtil.escapeHtml(title.getFullPath()),
            title.getTotalViews() != null ? title.getTotalViews() : 0,
            title.getChapterCount() != null ? title.getChapterCount() : 0,
            title.getFileSize() != null ? FormatUtil.formatFileSize(title.getFileSize()) : "0 B",
            title.getNewestChapterTime() != null ? String.format("<div><p class=\"text-xs font-bold text-on-surface/60 uppercase tracking-widest mb-1\">Newest Chapter</p><p class=\"text-sm text-on-surface/80\">%s</p></div>", FormatUtil.escapeHtml(DateFormatUtil.formatTimeAgo(title.getNewestChapterTime()))) : "",
            title.getId(),
            title.getId()
        );

        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_HTML)
                .body(html);
    }

}