package com.enterprise.policyqa.ingestion;

import com.enterprise.policyqa.config.PolicyQaProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.springframework.stereotype.Component;

/**
 * Local filesystem adapter for development and testing.
 * Swap with a GCS, S3, or MinIO implementation of ObjectStoragePort in production.
 */
@Component
public class LocalFilesystemStorageAdapter implements ObjectStoragePort {

    private final Path rootDir;

    public LocalFilesystemStorageAdapter(PolicyQaProperties properties) {
        this.rootDir = Path.of(properties.storage().localRoot()).toAbsolutePath().normalize();
    }

    @Override
    public String store(String policyCode, int versionNumber, String filename, InputStream content)
            throws IOException {
        String safeCode = sanitize(policyCode);
        String safeFilename = sanitize(filename);
        Path target = rootDir.resolve(safeCode)
                .resolve("v" + versionNumber)
                .resolve(safeFilename)
                .normalize();
        if (!target.startsWith(rootDir)) {
            throw new SecurityException("Resolved storage path escapes storage root");
        }
        Files.createDirectories(target.getParent());
        Files.copy(content, target, StandardCopyOption.REPLACE_EXISTING);
        return target.toUri().toString();
    }

    @Override
    public byte[] load(String storageUri) throws IOException {
        Path path = Path.of(java.net.URI.create(storageUri)).toAbsolutePath().normalize();
        if (!path.startsWith(rootDir)) {
            throw new SecurityException("Attempted read outside storage root");
        }
        return Files.readAllBytes(path);
    }

    private String sanitize(String value) {
        return value.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
