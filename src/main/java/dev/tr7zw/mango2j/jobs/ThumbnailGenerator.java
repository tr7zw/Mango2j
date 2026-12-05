package dev.tr7zw.mango2j.jobs;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import lombok.*;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import dev.tr7zw.mango2j.db.Chapter;
import dev.tr7zw.mango2j.db.ChapterRepository;
import dev.tr7zw.mango2j.service.ChapterWrapper;
import dev.tr7zw.mango2j.service.FileService;
import dev.tr7zw.mango2j.util.JxlUtil;
import dev.tr7zw.mango2j.util.VideoFrameUtil;
import dev.tr7zw.mango2j.util.WebpUtil;
import lombok.extern.java.Log;
import net.coobird.thumbnailator.Thumbnails;

@Component
@Log
public class ThumbnailGenerator implements DisposableBean {

    @Autowired
    private JobLock jobLock;
    @Autowired
    private ChapterRepository chapterRepo;
    @Autowired
    private FileService fileService;
    @Value("${mango.ffmpeg:ffmpeg}")
    private String ffmpegPath;
    private final Lock lock = new ReentrantLock();
    @Getter
    private boolean isRunning = false;
    private boolean cancel = false;
    @Setter
    private boolean refreshImages = false;

    public void executeLongRunningTask() {
        executeLongRunningTask(null);
    }

    public int getPlannedCount() {
        if (refreshImages) {
            return chapterRepo.findAll().size();
        }
        return chapterRepo.findByThumbnailIsNull().size();
    }

    public void executeLongRunningTask(JobProgressListener listener) {
        if (lock.tryLock()) {
            jobLock.getLock().lock();
            try {
                if (!isRunning) {
                    isRunning = true;
                    log.info("Thumbnail task started.");
                    processChapters(listener);
                    log.info("Thumbnail task completed.");
                } else {
                    log.info("Thumbnail task is already in progress.");
                }
            } finally {
                jobLock.getLock().unlock();
                lock.unlock();
                isRunning = false;
                refreshImages = false;
            }
        } else {
            log.info("Thumbnail task is already locked.");
        }
    }

    private void processChapters(JobProgressListener listener) {
        List<Chapter> chapterList;
        if (refreshImages) {
            chapterList = chapterRepo.findAll();
        } else {
            chapterList = chapterRepo.findByThumbnailIsNull();
        }
        int total = chapterList.size();
        int current = 0;
        if (listener != null) {
            listener.onProgress(0, total, "Generating thumbnails");
        }
        for (Chapter chapter : chapterList) {
            if (cancel)
                return;
            try (ChapterWrapper chapterWrapper = fileService.getChapterWrapper(new File(chapter.getFullPath()).toPath())) {
                int imageId = -1;
                int videoId = -1;
                List<ChapterWrapper.Entry> entries = chapterWrapper.getFilesTyped();
                for(int i = 0; i < entries.size() && i < 10; i++) {
                    String type = entries.get(i).type();
                    if (type == null || "TXT".equals(type) || "IGNORE".equals(type)) {
                        continue;
                    }
                    if ("VIDEO".equals(type)) {
                        if (videoId < 0) {
                            videoId = i;
                        }
                        continue;
                    }
                    imageId = i;
                    break;
                }
                BufferedImage image = null;
                if (imageId >= 0) {
                    if ("jxl".equals(chapterWrapper.getFileType(imageId))) {
                        image = ImageIO.read(JxlUtil.jxlToPng(chapterWrapper.getInputStream(imageId)));
                    } else {
                        image = ImageIO.read(chapterWrapper.getInputStream(imageId));
                    }
                } else if (videoId >= 0) {
                    // Chapter only contains videos: extract the first frame as thumbnail
                    image = extractVideoFrame(chapterWrapper, videoId, chapter.getFullPath());
                }
                if (image == null) {
                    log.info("No thumbnail for " + chapter.getFullPath() + " (imageId=" + imageId + ", videoId="
                            + videoId + ")");
                    continue;
                }
                BufferedImage thumbnail = Thumbnails.of(image).height(600).asBufferedImage();
                ByteArrayOutputStream outBuffer = new ByteArrayOutputStream();
                WebpUtil.writeAsWebp(new MemoryCacheImageOutputStream(outBuffer), thumbnail);
                chapter.setThumbnail(outBuffer.toByteArray());
                chapterRepo.save(chapter);
                log.info("Generated thumbnail for " + chapter.getFullPath() + ". Size: " + outBuffer.size() + "bytes");
            } catch (Exception ex) {
                log.log(Level.WARNING, "Error while processing chapter " + chapter.getFullPath(), ex);
            } finally {
                current++;
                if (listener != null) {
                    listener.onProgress(current, total, "Generating thumbnails");
                }
            }
        }
    }

    /**
     * Extracts the first frame of a video entry as a thumbnail source.
     * Archive chapters are extracted to a temp file first, because ffmpeg
     * needs a seekable input.
     */
    private BufferedImage extractVideoFrame(ChapterWrapper chapterWrapper, int id, String chapterPath) {
        File tmp = null;
        try {
            File file = chapterWrapper.resolveFile(id);
            if (file == null) {
                tmp = File.createTempFile("mango-video", "." + chapterWrapper.getFileType(id));
                try (InputStream in = chapterWrapper.getInputStream(id)) {
                    in.transferTo(new FileOutputStream(tmp));
                }
                file = tmp;
            }
            BufferedImage frame = VideoFrameUtil.firstFrame(file, ffmpegPath);
            if (frame == null) {
                log.info("Could not extract video frame for " + id + " in file " + chapterPath);
            }
            return frame;
        } catch (Exception ex) {
            log.log(Level.WARNING, "Error extracting video frame from " + chapterPath, ex);
            return null;
        } finally {
            if (tmp != null) {
                tmp.delete();
            }
        }
    }

    @Override
    public void destroy() throws Exception {
        cancel = true;
    }

}