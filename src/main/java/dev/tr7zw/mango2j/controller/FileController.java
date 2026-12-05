package dev.tr7zw.mango2j.controller;

import dev.tr7zw.mango2j.db.*;
import dev.tr7zw.mango2j.service.*;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.WritableByteChannel;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Controller
public class FileController {

    private static final long STREAM_CHUNK = 1024 * 1024;

    private final FileService fileService;
    private final ChapterRepository chapterRepo;

    @Autowired
    public FileController(FileService fileService, ChapterRepository chapterRepo) {
        this.fileService = fileService;
        this.chapterRepo = chapterRepo;
    }

    @GetMapping("/image/{chapter}/{id}")
    public void getImage(@PathVariable Integer chapter, @PathVariable Integer id,
                         @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch,
                         HttpServletResponse response) throws Exception {
        Chapter ch = chapterRepo.getReferenceById(chapter);
        try (ChapterWrapper chapterWrapper = fileService.getChapterWrapper(new File(ch.getFullPath()).toPath())) {
            if (!chapterWrapper.hasFile(id)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            response.setContentType(mediaTypeFor(chapterWrapper.getFileType(id)).toString());
            long length = chapterWrapper.getFileLength(id);
            String etag = imageETag(ch, chapterWrapper, id, length);
            if (etagMatches(ifNoneMatch, etag)) {
                // Content unchanged since the client's last fetch: skip the transfer entirely
                response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
                return;
            }
            response.setHeader("ETag", etag);
            if (length >= 0) {
                response.setContentLengthLong(length);
            }
            // Stream straight to the response instead of buffering the whole file in heap
            try (InputStream in = chapterWrapper.getInputStream(id)) {
                in.transferTo(response.getOutputStream());
            }
        }
    }

    private String imageETag(Chapter ch, ChapterWrapper wrapper, int id, long length) {
        Long mtime = null;
        try {
            File file = wrapper.resolveFile(id);
            if (file != null && file.isFile()) {
                mtime = file.lastModified();
            }
        } catch (IOException ignored) {
            // resolveFile may fail for archive-backed chapters; fall back to wrapper mtime
        }
        if (mtime == null && wrapper.getLastModified() != null) {
            mtime = wrapper.getLastModified().toEpochMilli();
        }
        return "\"" + ch.getId() + "-" + (mtime == null ? 0 : mtime) + "-" + length + "\"";
    }

    private static boolean etagMatches(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank()) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String value = candidate.trim();
            if (value.startsWith("W/")) {
                value = value.substring(2);
            }
            if (value.equals(etag) || value.equals("*")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Streams video files with full HTTP Range support so browsers can seek
     * without re-downloading and only buffer what they actually play.
     */
    @GetMapping("/video/{chapter}/{id}")
    public void getVideo(@PathVariable Integer chapter, @PathVariable Integer id,
                         @RequestHeader(value = "Range", required = false) String rangeHeader,
                         HttpServletResponse response) throws Exception {
        Chapter ch = chapterRepo.getReferenceById(chapter);
        try (ChapterWrapper chapterWrapper = fileService.getChapterWrapper(new File(ch.getFullPath()).toPath())) {
            if (!chapterWrapper.hasFile(id)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            MediaType mediaType = videoMediaType(chapterWrapper.getFileType(id));
            if (mediaType != null) {
                response.setContentType(mediaType.toString());
            }
            response.setHeader("Accept-Ranges", "bytes");

            File file = chapterWrapper.resolveFile(id);
            if (file != null && file.isFile() && file.length() > 0) {
                serveRange(file, rangeHeader, response);
            } else {
                // Archive entry: not randomly accessible, stream sequentially
                long length = chapterWrapper.getFileLength(id);
                if (length >= 0) {
                    response.setContentLengthLong(length);
                }
                try (InputStream in = chapterWrapper.getInputStream(id)) {
                    in.transferTo(response.getOutputStream());
                } catch (IOException e) {
                    // Client aborted playback, nothing to do
                }
            }
        }
    }

    /**
     * Serves a file honoring a single "bytes=..." Range header (206 Partial Content),
     * streaming from a RandomAccessFile without buffering the file into memory.
     */
    private void serveRange(File file, String rangeHeader, HttpServletResponse response) throws IOException {
        long length = file.length();
        long start = 0;
        long end = length - 1;
        boolean partial = false;

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            String spec = rangeHeader.substring("bytes=".length());
            // Ignore multi-range requests, only the first range matters for media playback
            int comma = spec.indexOf(',');
            if (comma >= 0) {
                spec = spec.substring(0, comma);
            }
            spec = spec.trim();
            try {
                if (spec.startsWith("-")) {
                    long suffix = Long.parseLong(spec.substring(1));
                    if (suffix > 0) {
                        start = Math.max(0, length - suffix);
                        end = length - 1;
                        partial = true;
                    }
                } else {
                    int dash = spec.indexOf('-');
                    start = Long.parseLong(dash >= 0 ? spec.substring(0, dash) : spec);
                    end = dash >= 0 && spec.length() > dash + 1 ? Long.parseLong(spec.substring(dash + 1)) : length - 1;
                    if (start < 0) {
                        start = 0;
                    }
                    if (end >= length) {
                        end = length - 1;
                    }
                    partial = true;
                }
            } catch (NumberFormatException e) {
                // Malformed Range header: fall back to the full file
                partial = false;
                start = 0;
                end = length - 1;
            }
            if (start > end || start >= length) {
                response.setStatus(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE.value());
                response.setHeader("Content-Range", "bytes */" + length);
                return;
            }
        }

        if (partial) {
            response.setStatus(HttpStatus.PARTIAL_CONTENT.value());
            response.setHeader("Content-Range", "bytes " + start + "-" + end + "/" + length);
        }
        response.setContentLengthLong(end - start + 1);

        try (RandomAccessFile raf = new RandomAccessFile(file, "r");
             WritableByteChannel out = Channels.newChannel(response.getOutputStream())) {
            long remaining = end - start + 1;
            long pos = 0;
            while (pos < remaining) {
                long want = Math.min(STREAM_CHUNK, remaining - pos);
                long transferred = raf.getChannel().transferTo(start + pos, want, out);
                if (transferred <= 0) {
                    break; // Client disconnected
                }
                pos += transferred;
            }
        } catch (IOException e) {
            // Client aborted playback / connection reset, nothing to do
        }
    }

    @GetMapping("/thumbnail/{id}")
    public ResponseEntity<byte[]> getThumbnail(@PathVariable Integer id,
                                               @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) throws IOException {
        Chapter ch = chapterRepo.getReferenceById(id);
        byte[] thumbnail = ch.getThumbnail();
        if (thumbnail == null) {
            return new ResponseEntity<>(null, new HttpHeaders(), HttpStatus.NOT_FOUND);
        }
        // Content-hash ETag: always correct, turns repeat thumbnail fetches into tiny 304s
        String etag = "\"" + HexFormat.of().formatHex(md5(thumbnail)) + "\"";
        if (etagMatches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).build();
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("image/webp"));
        headers.setETag(etag);
        headers.setContentLength(thumbnail.length);

        return new ResponseEntity<>(thumbnail, headers, HttpStatus.OK);
    }

    private static byte[] md5(byte[] data) {
        try {
            return MessageDigest.getInstance("MD5").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 unavailable", e);
        }
    }

    private MediaType mediaTypeFor(String type) {
        if (type == null) {
            return MediaType.IMAGE_PNG;
        }
        return switch (type) {
            case "gif" -> MediaType.IMAGE_GIF;
            case "png" -> MediaType.IMAGE_PNG;
            case "webp" -> MediaType.parseMediaType("image/webp");
            case "jpeg", "jpg" -> MediaType.IMAGE_JPEG;
            case "jxl" -> MediaType.parseMediaType("image/jxl");
            default -> MediaType.IMAGE_PNG;
        };
    }

    private MediaType videoMediaType(String type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case "mp4", "m4v", "mov" -> MediaType.parseMediaType("video/mp4");
            case "webm" -> MediaType.parseMediaType("video/webm");
            case "mkv" -> MediaType.parseMediaType("video/x-matroska");
            case "avi" -> MediaType.parseMediaType("video/x-msvideo");
            case "wmv" -> MediaType.parseMediaType("video/x-ms-asf");
            default -> null;
        };
    }
}