package dev.tr7zw.mango2j.jobs;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import dev.tr7zw.mango2j.Settings;
import dev.tr7zw.mango2j.db.Chapter;
import dev.tr7zw.mango2j.db.ChapterEmbeddingRepository;
import dev.tr7zw.mango2j.db.ChapterRef;
import dev.tr7zw.mango2j.db.ChapterRepository;
import dev.tr7zw.mango2j.db.Title;
import dev.tr7zw.mango2j.db.TitleRepository;
import dev.tr7zw.mango2j.service.FileService;
import dev.tr7zw.mango2j.service.TitleWrapper;
import lombok.Getter;
import lombok.extern.java.Log;

@Component
@Log
public class FileScanner implements DisposableBean {

    @Autowired
    private JobLock jobLock;
    @Autowired
    private Settings settings;
    @Autowired
    private TitleRepository titleRepo;
    @Autowired
    private ChapterRepository chapterRepo;
    @Autowired
    private ChapterEmbeddingRepository chapterEmbeddingRepo;
    @Autowired
    private FileService fileService;
    private final Lock lock = new ReentrantLock();
    @Getter
    private boolean isRunning = false;
    private boolean cancel = false;

    public void executeLongRunningTask() {
        if (lock.tryLock()) {
            jobLock.getLock().lock();
            try {
                if (!isRunning) {
                    isRunning = true;
                    log.info("File Scanner task started.");
                    scanTitle(settings.getBaseDir().toPath());
                    if (cancel)
                        return;
                    deleteRemovedTitles();
                    if (cancel)
                        return;
                    scanChapters();
                    if (cancel)
                        return;
                    deleteRemovedChapters();
                    if (cancel)
                        return;
                    deleteEmptyTitles();
                    if (cancel)
                        return;
                    log.info("File Scanner task completed.");
                } else {
                    log.info("File Scanner task is already in progress.");
                }
            } finally {
                jobLock.getLock().unlock();
                lock.unlock();
                isRunning = false;
            }
        } else {
            log.info("File Scanner task is already locked.");
        }
    }

    private void deleteRemovedTitles() {
        titleRepo.findAll().forEach(dbTitle -> {
            File f = new File(dbTitle.getFullPath());
            if (!f.exists()) {
                titleRepo.delete(dbTitle);
                log.info("Deleted " + f);
            }
        });
    }

    private void scanTitle(Path path) {
        if (cancel)
            return;
        try {
            if (!titleRepo.existsByFullPath(path.toString())) {
                TitleWrapper title = fileService.getTitleWrapper(path);
                if ((!title.getChapters().isEmpty() || !title.getTitles().isEmpty())) {
                    titleRepo.save(new Title(path.toString(), path.getParent().toString(), path.getFileName().toString()));
                    log.info("Saved new Title:\t" + path.toString());
                }
            }
            TitleWrapper title = fileService.getTitleWrapper(path);
            for (Path subTitle : title.getTitles()) {
                scanTitle(subTitle);
            }
        } catch (IOException ex) {
            ex.printStackTrace();
        }
    }

    private void scanChapters() {
        for (Title dbTitle : titleRepo.findAll()) {
            if (cancel)
                return;
            try {
                TitleWrapper title = fileService.getTitleWrapper(new File(dbTitle.getFullPath()).toPath());
                for (Path chapterPath : title.getChapters()) {
                    if (!chapterRepo.existsByFullPath(chapterPath.toString())) {
                        chapterRepo.save(new Chapter(chapterPath.toString(), chapterPath.getParent().toString(),
                                chapterPath.getFileName().toString()));
                        log.info("Saved new Chapter:\t" + chapterPath.toString());
                    }
                }
            } catch (Exception ex) {
                ex.printStackTrace();
            }
        }
    }

    private void deleteRemovedChapters() {
        List<Integer> removedIds = new ArrayList<>();
        for (ChapterRef ref : chapterRepo.findAllChapterRefs()) {
            if (cancel)
                return;
            File f = new File(ref.fullPath());
            if (!f.exists() || (ref.pageCount() != null && ref.pageCount() == 0)) {
                removedIds.add(ref.id());
                log.info("Deleted " + f);
            }
        }
        if (!removedIds.isEmpty()) {
            chapterEmbeddingRepo.deleteByChapterIdIn(removedIds);
            chapterRepo.deleteAllById(removedIds);
        }
    }
    
    private void deleteEmptyTitles() {
        Map<String, Integer> chapterCountByParentPath = new HashMap<>();
        for (ChapterRef ref : chapterRepo.findAllChapterRefs()) {
            if (ref.path() != null) {
                chapterCountByParentPath.merge(ref.path(), 1, Integer::sum);
            }
        }
        List<Title> allTitles = titleRepo.findAll();
        Set<String> parentPathsWithChildTitles = new HashSet<>();
        for (Title t : allTitles) {
            if (t.getPath() != null) {
                parentPathsWithChildTitles.add(t.getPath());
            }
        }
        for (Title dbTitle : allTitles) {
            if (cancel)
                return;
            if (chapterCountByParentPath.getOrDefault(dbTitle.getFullPath(), 0) == 0
                    && !parentPathsWithChildTitles.contains(dbTitle.getFullPath())) {
                File f = new File(dbTitle.getFullPath());
                titleRepo.delete(dbTitle);
                log.info("Deleted " + f);
            }
        }
    }


    @Override
    public void destroy() throws Exception {
        cancel = true;
    }

}