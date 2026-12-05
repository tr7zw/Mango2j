package dev.tr7zw.mango2j.service;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.springframework.stereotype.Service;

import dev.tr7zw.mango2j.util.ImageNameSorterUtil;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

@Service
public class FileService {

    private final Map<String, String> fileTypeMap = new HashMap<>() {
         {
            put("jpg", "IMG");
            put("jpeg", "IMG");
            put("png", "IMG");
            put("gif", "IMG");
            put("bmp", "IMG");
            put("jxl", "IMG");
            put("webp", "IMG");
            put("mp4", "VIDEO");
            put("m4v", "VIDEO");
            put("mov", "VIDEO");
            put("wmv", "VIDEO");
            put("avi", "VIDEO");
            put("mkv", "VIDEO");
            put("webm", "VIDEO");
            put("txt", "TXT");
            put("pdf", "PDF");
            put("db", "IGNORE");
        }
    };
    
    public ChapterWrapper getChapterWrapper(Path location) throws IOException {
        if (location.toFile().isDirectory()) {
            return new FlatDirChapter(location.toFile());
        } else {
            return new ZipChapter(location.toFile());
        }
    }

    public TitleWrapper getTitleWrapper(Path location) {
        return new FlatDirTitle(location.toFile());
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase();
    }

    @RequiredArgsConstructor
    private class FlatDirTitle implements TitleWrapper {

        @NonNull
        private File dir;

        public List<Path> getChapters() throws IOException {
            try (Stream<Path> pathStream = Files.list(dir.toPath())) {
                return pathStream.filter(this::isChapter).sorted(Comparator.comparingLong(this::getLastModifiedTime))
                        .collect(Collectors.toList());
            }
        }

        public List<Path> getTitles() throws IOException {
            try (Stream<Path> pathStream = Files.list(dir.toPath())) {
                return pathStream.filter(p -> p.toFile().isDirectory() && !isChapter(p) && !isEmptyDir(p))
                        .sorted(Comparator.comparingLong(this::getLastModifiedTime)).collect(Collectors.toList());
            }
        }

        private long getLastModifiedTime(Path path) {
            try {
                return Files.getLastModifiedTime(path).toMillis();
            } catch (IOException e) {
                // Handle exception, e.g., log it
                e.printStackTrace();
                return 0; // Default value
            }
        }

        private boolean hasSubDirs(Path path) {
            try (Stream<Path> subDirStream = Files.list(path)) {
                return subDirStream.anyMatch(p -> p.toFile().isDirectory());
            } catch (IOException e) {
                e.printStackTrace();
                return true; // in doubt filter
            }
        }

        private boolean isEmptyDir(Path path) {
            try (Stream<Path> subFileStream = Files.list(path)) {
                return !subFileStream.findAny().isPresent();
            } catch (IOException e) {
                e.printStackTrace();
                return true; // in doubt filter
            }
        }

        private boolean isChapter(Path p) {
            try {
                File f = p.toFile();
                if (f.isFile()
                        && (f.getName().toLowerCase().endsWith(".zip") || f.getName().toLowerCase().endsWith(".cbz"))) {
                    return true; // is a chapter file
                }
                if (f.isDirectory() && !hasSubDirs(p)) {
                    try (Stream<Path> subFileStream = Files.list(f.toPath())) {
                        return subFileStream.noneMatch(this::isChapter) && !new FlatDirChapter(f).getInternalFiles().isEmpty();
                    }
                }
                return false;
            } catch (IOException e) {
                e.printStackTrace();
                return false; // in doubt filter
            }
        }

    }

    @RequiredArgsConstructor
    private class FlatDirChapter implements ChapterWrapper {

        @NonNull
        private File dir;
        private List<String> filesListCache;

        @Override
        public List<Entry> getFilesTyped() {
            List<Entry> entries = new ArrayList<>();
            List<String> files = getInternalFiles();
            for(int i = 0; i < files.size(); i++) {
                String filetype = extensionOf(files.get(i));
                entries.add(new Entry(i, fileTypeMap.getOrDefault(filetype, "IMG"), filetype));
            }
            return entries;
        }
        
        private List<String> getInternalFiles() {
            if (filesListCache == null) {
                String[] fileList = dir.list();
                if (fileList == null) {
                    filesListCache = Collections.emptyList();
                } else {
                    List<String> files = new ArrayList<>(Arrays.asList(fileList));
                    files.remove("Thumbs.db");
                    files.remove("info.json");
                    files.removeIf(s -> s.toLowerCase().endsWith(".zip") || s.toLowerCase().endsWith(".cbz"));
                    files.sort(ImageNameSorterUtil.COMPARATOR);
                    filesListCache = Collections.unmodifiableList(files);
                }
            }
            return filesListCache;
        }
        
        @Override
        public int getFiles() {
            try {
                return getInternalFiles().size();
            } catch (SecurityException e) {
                e.printStackTrace();
                return -1;
            }
        }

        @Override
        public InputStream getInputStream(int id) throws FileNotFoundException {
            return new FileInputStream(new File(dir, getInternalFiles().get(id)));
        }

        @Override
        public boolean hasFile(int id) {
            List<String> files = getInternalFiles();
            if(id < 0 || id >= files.size()) {
                return false;
            }
            return new File(dir, files.get(id)).exists();
        }

        @Override
        public String getFileType(int id) {
            List<String> files = getInternalFiles();
            if (id < 0 || id >= files.size()) {
                return null;
            }
            return extensionOf(files.get(id));
        }

        @Override
        public File resolveFile(int id) {
            List<String> files = getInternalFiles();
            if (id < 0 || id >= files.size()) {
                return null;
            }
            return new File(dir, files.get(id));
        }

        @Override
        public long getFileLength(int id) {
            List<String> files = getInternalFiles();
            if (id < 0 || id >= files.size()) {
                return -1;
            }
            File f = new File(dir, files.get(id));
            return f.isFile() ? f.length() : -1;
        }

        @Override
        public boolean hasFile(String name) {
            return new File(dir, name).exists();
        }

        @Override
        public InputStream getFile(String name) throws FileNotFoundException {
            return new FileInputStream(new File(dir, name));
        }

        @Override
        public void close() throws Exception {
            // Nothing to close for flat directory
        }

        @Override
        public Instant getLastModified() {
            try {
                return Instant.ofEpochMilli(Files.getLastModifiedTime(dir.toPath()).toMillis());
            } catch (IOException e) {
                e.printStackTrace();
                return null;
            }
        }

        @Override
        public Long getFileSize() {
            try {
                return Files.walk(dir.toPath())
                        .filter(Files::isRegularFile)
                        .mapToLong(p -> {
                            try {
                                return Files.size(p);
                            } catch (IOException e) {
                                return 0;
                            }
                        })
                        .sum();
            } catch (IOException e) {
                e.printStackTrace();
                return null;
            }
        }
    }

    private class ZipChapter implements ChapterWrapper {

        @NonNull
        private File file;
        private ZipFile zipFile;
        private List<String> filesListCache;

        public ZipChapter(File file) throws IOException {
            this.file = file;
            this.zipFile = new ZipFile(file);
        }

        private List<String> getInternalFiles() {
            if (filesListCache == null) {
                filesListCache = zipFile.stream().filter(z -> !z.isDirectory()).map(ZipEntry::getName).sorted(ImageNameSorterUtil.COMPARATOR).toList();
            }
            return filesListCache;
        }
        
        @Override
        public List<Entry> getFilesTyped() {
            List<Entry> entries = new ArrayList<>();
            List<String> files = getInternalFiles();
            for(int i = 0; i < files.size(); i++) {
                String filetype = extensionOf(files.get(i));
                entries.add(new Entry(i, fileTypeMap.getOrDefault(filetype, "IMG"), filetype));
            }
            return entries;
        }
        
        @Override
        public int getFiles() {
            return getInternalFiles().size();
        }
        
        @Override
        public InputStream getInputStream(int id) throws FileNotFoundException {
            List<String> list = getInternalFiles();
            if (id < 0 || id >= list.size()) {
                throw new FileNotFoundException("No entry with id " + id);
            }
            ZipEntry entry = zipFile.getEntry(list.get(id));
            if (entry == null) {
                throw new FileNotFoundException(list.get(id));
            }
            try {
                // Stream the entry lazily instead of buffering it fully into memory
                return zipFile.getInputStream(entry);
            } catch (IOException e) {
                throw new FileNotFoundException(list.get(id));
            }
        }

        @Override
        public boolean hasFile(int id) {
            List<String> files = getInternalFiles();
            return id >= 0 && id < files.size();
        }
        
        @Override
        public String getFileType(int id) {
            List<String> list = getInternalFiles();
            if (id < 0 || id >= list.size()) {
                return null;
            }
            return extensionOf(list.get(id));
        }

        @Override
        public long getFileLength(int id) {
            List<String> list = getInternalFiles();
            if (id < 0 || id >= list.size()) {
                return -1;
            }
            ZipEntry entry = zipFile.getEntry(list.get(id));
            return entry != null ? entry.getSize() : -1;
        }

        @Override
        public boolean hasFile(String name) {
            return getInternalFiles().contains(name);
        }

        @Override
        public InputStream getFile(String name) throws FileNotFoundException {
            return getInputStream(getInternalFiles().indexOf(name));
        }

        @Override
        public void close() throws Exception {
            try {
                zipFile.close();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }

        @Override
        public Instant getLastModified() {
            try {
                return Instant.ofEpochMilli(Files.getLastModifiedTime(file.toPath()).toMillis());
            } catch (IOException e) {
                e.printStackTrace();
                return null;
            }
        }

        @Override
        public Long getFileSize() {
            try {
                return Files.size(file.toPath());
            } catch (IOException e) {
                e.printStackTrace();
                return null;
            }
        }
    }

}
