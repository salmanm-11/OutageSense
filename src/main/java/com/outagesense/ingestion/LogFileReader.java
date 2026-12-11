package com.outagesense.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Reads and parses {@code .log}, {@code .csv}, and {@code .txt} files from a target directory.
 */
public class LogFileReader {

    private static final Logger log = LoggerFactory.getLogger(LogFileReader.class);

    private final LogParser parser;

    /**
     * Creates a reader using a default {@link LogParser}.
     */
    public LogFileReader() {
        this(new LogParser());
    }

    /**
     * Creates a reader with a custom {@link LogParser}.
     *
     * @param parser line parser instance
     */
    public LogFileReader(LogParser parser) {
        this.parser = Objects.requireNonNull(parser, "parser must not be null");
    }

    /**
     * Reads all supported log files in {@code directory}, parses valid entries,
     * and returns them sorted chronologically by timestamp.
     *
     * @param directory directory containing log files
     * @return chronologically ordered list of parsed {@link LogEntry} records
     */
    public List<LogEntry> readDirectory(Path directory) {
        Objects.requireNonNull(directory, "directory must not be null");

        if (!Files.exists(directory) || !Files.isDirectory(directory)) {
            log.warn("Log directory does not exist or is not a directory: {}", directory);
            return List.of();
        }

        List<Path> files;
        try (Stream<Path> stream = Files.list(directory)) {
            files = stream
                    .filter(Files::isRegularFile)
                    .filter(this::isSupportedLogFile)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        } catch (IOException ex) {
            log.error("Failed to list log files in {}", directory, ex);
            return List.of();
        }

        List<LogEntry> entries = new ArrayList<>();
        for (Path file : files) {
            entries.addAll(readFile(file));
        }

        entries.sort(Comparator.comparing(LogEntry::timestamp));
        log.info("Loaded {} valid log entries from {} file(s) in {}", entries.size(), files.size(), directory);
        return List.copyOf(entries);
    }

    /**
     * Reads and parses all valid entries from a single log file.
     *
     * @param file path to the log file
     * @return list of valid {@link LogEntry} items in file order
     */
    public List<LogEntry> readFile(Path file) {
        Objects.requireNonNull(file, "file must not be null");
        if (!Files.isRegularFile(file)) {
            log.warn("Skipping non-regular log path: {}", file);
            return List.of();
        }

        List<LogEntry> result = new ArrayList<>();
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            lines.map(parser::tryParseLine)
                    .flatMap(Optional::stream)
                    .forEach(result::add);
        } catch (IOException ex) {
            log.error("Failed to read log file {}", file, ex);
        }
        return result;
    }

    private boolean isSupportedLogFile(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        return !name.startsWith(".")
                && (name.endsWith(".log") || name.endsWith(".csv") || name.endsWith(".txt"));
    }
}
