package dev.tr7zw.mango2j.service;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;

public interface ChapterWrapper extends AutoCloseable {

    List<Entry> getFilesTyped();
    int getFiles();
    InputStream getInputStream(int id) throws FileNotFoundException;
    boolean hasFile(int id);
    String getFileType(int id);
    boolean hasFile(String name);
    InputStream getFile(String name) throws FileNotFoundException;
    Instant getLastModified();
    Long getFileSize();
    /**
     * Returns the backing file for an entry if it is randomly accessible
     * (e.g. a plain file on disk), or null if the content only exists
     * sequentially inside an archive (zip).
     */
    default File resolveFile(int id) throws IOException {
        return null;
    }
    /**
     * Length in bytes of the entry with the given id, or -1 if unknown.
     */
    default long getFileLength(int id) {
        return -1;
    }
    default byte[] getBytes(int id) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try(InputStream in = getInputStream(id)){
            in.transferTo(buffer);
        }
        return buffer.toByteArray();
    }
    
    public record Entry(int id, String type, String filetype) {
    }

}
