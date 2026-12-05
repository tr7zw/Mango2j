package dev.tr7zw.mango2j.util;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

/**
 * Extracts frames from video files by shelling out to ffmpeg,
 * same approach as {@link JxlUtil} with djxl.
 */
public final class VideoFrameUtil {

    private VideoFrameUtil() {
    }

    /**
     * Extracts the first frame of the given video file as a BufferedImage.
     *
     * @param videoFile  the video file on disk (ffmpeg needs seekable input,
     *                   so archive entries must be extracted to a temp file first)
     * @param ffmpegPath path to the ffmpeg binary, or just "ffmpeg" to use PATH
     * @return the first frame, or null if ffmpeg is unavailable or extraction failed
     */
    public static BufferedImage firstFrame(File videoFile, String ffmpegPath) {
        return firstFrame(videoFile, ffmpegPath, 120);
    }

    public static BufferedImage firstFrame(File videoFile, String ffmpegPath, long timeoutSeconds) {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(ffmpegPath,
                    "-hide_banner", "-loglevel", "error",
                    "-i", videoFile.getAbsolutePath(),
                    "-vframes", "1",
                    "-f", "image2pipe", "-vcodec", "png", "-");
            // Do NOT redirect stderr into stdout: the frame PNG travels on stdout
            // and would be corrupted by interleaved log output.
            process = builder.start();
            byte[] png;
            try (InputStream in = process.getInputStream()) {
                png = in.readAllBytes();
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            if (png.length == 0) {
                return null;
            }
            return ImageIO.read(new ByteArrayInputStream(png));
        } catch (IOException e) {
            // ffmpeg not installed / not executable / video unreadable
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }
}