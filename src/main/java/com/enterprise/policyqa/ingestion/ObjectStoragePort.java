package com.enterprise.policyqa.ingestion;

import java.io.IOException;
import java.io.InputStream;

public interface ObjectStoragePort {

    String store(String policyCode, int versionNumber, String filename, InputStream content) throws IOException;

    byte[] load(String storageUri) throws IOException;
}
